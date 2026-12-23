#pragma once
// v4.4: Reverb FDN (feedback delay network) ringan untuk HP, dengan tiga bagian di jalur gema:
//   masukan -> pre-delay -> 2 allpass difusi -> FDN 8 garis (matriks Householder, peredam
//   one-pole di dalam loop) -> EQ 15 pita (hanya jalur gema) -> DUCKING "bernapas" -> level wet.
// Suara asli (dry) tidak lewat sini sama sekali: process() hanya MENGHASILKAN gema (wetL, wetR);
// penjumlahan dengan dry dilakukan engine. Jadi EQ reverb tidak pernah menyentuh dry.
//
// Ducking: pendeteksi level dari dry masukan (puncak, serang cepat, lepas 120 ms) dipetakan
// lewat smoothstep di jendela -50..-30 dBFS (bukan ambang saklar), lalu dihaluskan lagi:
// naik (menipis) 20 ms, turun (mekar) sesuai fader Pulih. Gain gema = -Kedalaman dB x gerak.
// Semua perubahan parameter dihaluskan (tidak ada lompatan nilai); panjang delay dan pre-delay
// digeser pelan (slew) dengan interpolasi linear, jadi fader Ukuran / Pre-delay tidak membuat klik.
// Kelas ini tidak memakai efek lama (Reverb Freeverb di effects.h tetap apa adanya).

#include <algorithm>
#include <cmath>
#include <vector>

#include "dsp_base.h"
#include "effects.h"

struct FdnSet {
    bool on = false;          // reverb aktif (OFF = masukan ditutup halus; ekor habis sendiri)
    float sizePct = 50.f;     // 0..100: ukuran ruang (panjang delay + lama gema)
    float preMs = 20.f;       // 0..200 ms
    float wetDb = -14.f;      // <= -89 = senyap
    float dampPct = 50.f;     // 0..100: peredam treble di dalam loop
    float duckDepthDb = 0.f;  // 0..30 dB seberapa menipis
    float duckRecoverMs = 600.f;  // 50..3000 ms waktu mekar lagi
    bool eqOn = false;
    float eqDb[VocalEq::kBands] = {0.f};
};

class FdnReverb {
public:
    static constexpr int N = 8;

    void init(float sampleRate) {
        sr = sampleRate;
        srK = sr / 48000.f;
        maxLen = static_cast<int>(std::ceil(kBase[N - 1] * srK * kMaxScale)) + 4;
        int sz = 1;
        while (sz < maxLen + 2) sz <<= 1;
        for (int i = 0; i < N; ++i) line[i].assign(static_cast<size_t>(sz), 0.f);
        mask = sz - 1;
        pre.assign(static_cast<size_t>(sr * 0.2f) + 8, 0.f);
        for (int i = 0; i < 2; ++i) ap[i].assign(static_cast<size_t>(kApLen[i] * srK) + 2, 0.f);
        weq.reset();
        reset();
        const float t5 = 1.f - std::exp(-1.f / (0.005f * sr));
        cSmooth = t5;
        cDetAtk = 1.f - std::exp(-1.f / (0.003f * sr));
        cDetRel = 1.f - std::exp(-1.f / (0.120f * sr));
        cDuckAtk = 1.f - std::exp(-1.f / (0.020f * sr));
        cDepth = 1.f - std::exp(-1.f / (0.020f * sr));
        ready = true;
    }

    void reset() {
        for (int i = 0; i < N; ++i) {
            std::fill(line[i].begin(), line[i].end(), 0.f);
            lp[i] = 0.f;
        }
        std::fill(pre.begin(), pre.end(), 0.f);
        for (int i = 0; i < 2; ++i) {
            std::fill(ap[i].begin(), ap[i].end(), 0.f);
            apIdx[i] = 0;
        }
        w = 0;
        preW = 0;
        sendS = 0.f;
        det = 0.f;
        duck = 0.f;
        quiet = 0;
        sleeping = true;
        weq.reset();
        scaleCur = scaleTgt;
        preCur = preTgt;
        gainCountdown = 0;
    }

    // Sekali per blok: hitung target dari parameter.
    void prepare(const FdnSet& p) {
        if (!ready) return;
        active = p.on;
        const float size = std::min(std::max(p.sizePct, 0.f), 100.f) * 0.01f;
        const float damp = std::min(std::max(p.dampPct, 0.f), 100.f) * 0.01f;
        scaleTgt = 0.6f + 0.9f * size;                     // 0,6 .. 1,5 x panjang delay dasar
        rt60 = 0.4f * std::pow(15.f, size);                // 0,4 .. 6 detik
        const float fc = std::min(16000.f * std::pow(0.1f, damp), sr * 0.45f);  // 16 kHz .. 1,6 kHz
        cLp = 1.f - std::exp(-6.2831853f * fc / sr);
        const float maxPre = static_cast<float>(pre.size() - 4);
        preTgt = std::min(std::max(p.preMs * 0.001f * sr, 0.f), maxPre);
        wetTgt = dbToLinSilent(std::min(p.wetDb, 12.f)) * kOutScale;
        depthTgt = std::min(std::max(p.duckDepthDb, 0.f), 30.f);
        const float rec = std::min(std::max(p.duckRecoverMs, 50.f), 3000.f);
        cDuckRel = 1.f - std::exp(-3.f / (rec * 0.001f * sr));  // ~95% pulih dalam waktu Pulih
        float g[VocalEq::kBands];
        for (int i = 0; i < VocalEq::kBands; ++i) g[i] = p.eqOn ? p.eqDb[i] : 0.f;  // OFF = 0 dB (lurus)
        weq.setup(sr, g);
    }

    // dryL/dryR: suara asli strip (hanya dibaca). Hasil gema ditulis ke wetL/wetR.
    inline void process(float dryL, float dryR, float& wetL, float& wetR) {
        wetL = wetR = 0.f;
        if (!ready) return;
        if (sleeping) {
            if (!active) return;
            sleeping = false;
            quiet = 0;
        }
        // --- send: dibuka/ditutup halus ---
        sendS += ((active ? 1.f : 0.f) - sendS) * cSmooth;
        float in = 0.5f * (dryL + dryR) * sendS;

        // --- pendeteksi level untuk ducking (dari dry, bukan dari send) ---
        const float a = std::max(std::fabs(dryL), std::fabs(dryR));
        det += (a - det) * (a > det ? cDetAtk : cDetRel);
        const float db = 20.f * std::log10(det + 1e-9f);
        float x = (db + 50.f) * (1.f / 20.f);
        x = std::min(std::max(x, 0.f), 1.f);
        const float drive = x * x * (3.f - 2.f * x);  // smoothstep: tanpa tepi tajam
        duck += (drive - duck) * (drive > duck ? cDuckAtk : cDuckRel);
        depthS += (depthTgt - depthS) * cDepth;
        wetS += (wetTgt - wetS) * cSmooth;

        // --- slew panjang delay dan pre-delay (geser pelan, bukan lompat) ---
        scaleCur += std::min(std::max(scaleTgt - scaleCur, -kScaleSlew), kScaleSlew);
        preCur += std::min(std::max(preTgt - preCur, -kPreSlew), kPreSlew);

        // --- pre-delay (interpolasi linear) ---
        pre[preW] = in;
        float rp = static_cast<float>(preW) - preCur;
        if (rp < 0.f) rp += static_cast<float>(pre.size());
        if (rp >= static_cast<float>(pre.size())) rp -= static_cast<float>(pre.size());  // pembulatan float
        {
            const size_t i0 = std::min(static_cast<size_t>(rp), pre.size() - 1);
            const float fr = rp - static_cast<float>(i0);
            const size_t i1 = (i0 + 1 >= pre.size()) ? 0 : i0 + 1;
            in = pre[i0] * (1.f - fr) + pre[i1] * fr;
        }
        if (++preW >= pre.size()) preW = 0;

        // --- difusi masukan: 2 allpass (g = 0,6) ---
        for (int k = 0; k < 2; ++k) {
            std::vector<float>& b = ap[k];
            const float d = b[apIdx[k]];
            const float v = in + 0.6f * d;
            b[apIdx[k]] = flushDenormal(v);
            in = d - 0.6f * v;
            if (++apIdx[k] >= b.size()) apIdx[k] = 0;
        }

        // --- gain umpan balik per garis (lama gema), dihitung tiap 32 sampel ---
        if (gainCountdown-- <= 0) {
            gainCountdown = 31;
            for (int i = 0; i < N; ++i) {
                const float len = kBase[i] * srK * scaleCur;
                fb[i] = std::pow(10.f, -3.f * len / (rt60 * sr));
            }
        }

        // --- baca garis delay (interpolasi linear), peredam, gain ---
        float d[N], v[N];
        float sum = 0.f;
        for (int i = 0; i < N; ++i) {
            float rpos = static_cast<float>(w) - kBase[i] * srK * scaleCur;
            if (rpos < 0.f) rpos += static_cast<float>(mask + 1);
            const int i0 = static_cast<int>(rpos);
            const float fr = rpos - static_cast<float>(i0);
            const std::vector<float>& b = line[i];
            d[i] = b[static_cast<size_t>(i0 & mask)] * (1.f - fr) + b[static_cast<size_t>((i0 + 1) & mask)] * fr;
            lp[i] = flushDenormal(lp[i] + cLp * (d[i] - lp[i]));
            v[i] = lp[i] * fb[i];
            sum += v[i];
        }
        // Householder: y = v - (2/N) * sum(v)  (ortogonal, jadi stabil selama gain < 1)
        const float m = sum * (2.f / static_cast<float>(N));
        for (int i = 0; i < N; ++i) {
            line[i][static_cast<size_t>(w)] = flushDenormal(v[i] - m + in * kInSign[i] * kInGain);
        }
        w = (w + 1) & mask;

        // --- keluaran stereo: garis genap ke kiri, ganjil ke kanan (tiap sisi beda) ---
        float oL = (d[0] - d[2] + d[4] - d[6]);
        float oR = (d[1] - d[3] + d[5] - d[7]);
        // --- EQ 15 pita HANYA di jalur gema ---
        weq.process(oL, oR);
        // --- ducking (mulus) lalu level wet ---
        const float duckG = std::exp(-depthS * duck * 0.11512925f);
        const float g = duckG * wetS;
        wetL = oL * g;
        wetR = oR * g;

        // --- tidur kalau sudah habis dan reverb OFF (hemat CPU) ---
        if (!active && sendS < 1e-4f) {
            if (std::fabs(oL) + std::fabs(oR) < 1e-7f) {
                if (++quiet > static_cast<int>(sr)) {
                    for (int i = 0; i < N; ++i) {
                        std::fill(line[i].begin(), line[i].end(), 0.f);
                        lp[i] = 0.f;
                    }
                    std::fill(pre.begin(), pre.end(), 0.f);
                    for (int i = 0; i < 2; ++i) std::fill(ap[i].begin(), ap[i].end(), 0.f);
                    weq.reset();
                    sleeping = true;
                }
            } else {
                quiet = 0;
            }
        } else {
            quiet = 0;
        }
    }

    float duckAmount() const { return duck; }  // 0..1, untuk uji / tampilan

private:
    static constexpr float kMaxScale = 1.5f;
    static constexpr float kScaleSlew = 1e-5f;  // per sampel
    static constexpr float kPreSlew = 0.05f;    // sampel per sampel
    static constexpr float kInGain = 0.35f;
    static constexpr float kOutScale = 1.4f;    // dikalibrasi lewat tools/dsp_test/test_fdn.cpp
    // Panjang dasar (sampel pada 48 kHz), saling prima, 21 - 64 ms.
    static constexpr float kBase[N] = {1031.f, 1327.f, 1523.f, 1789.f, 2053.f, 2381.f, 2713.f, 3079.f};
    static constexpr float kInSign[N] = {1.f, 1.f, -1.f, 1.f, -1.f, -1.f, 1.f, -1.f};
    static constexpr float kApLen[2] = {142.f, 107.f};

    float sr = 48000.f, srK = 1.f;
    bool ready = false, active = false, sleeping = true;
    int maxLen = 0, mask = 0, quiet = 0, gainCountdown = 0;
    int w = 0;
    size_t preW = 0;
    size_t apIdx[2] = {0, 0};
    std::vector<float> line[N], pre, ap[2];
    float lp[N] = {0.f}, fb[N] = {0.f};
    float cLp = 0.5f, rt60 = 1.f;
    float scaleTgt = 1.f, scaleCur = 1.f, preTgt = 0.f, preCur = 0.f;
    float wetTgt = 0.f, wetS = 0.f, depthTgt = 0.f, depthS = 0.f;
    float sendS = 0.f, det = 0.f, duck = 0.f;
    float cSmooth = 0.01f, cDetAtk = 0.01f, cDetRel = 0.001f, cDuckAtk = 0.001f, cDuckRel = 0.0001f,
          cDepth = 0.001f;
    VocalEq weq;
};
