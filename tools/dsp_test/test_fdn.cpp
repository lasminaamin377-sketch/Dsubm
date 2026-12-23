// Tes reverb FDN v4.4 (fdn_reverb.h) di host:
//  [1] stabil: tanpa NaN/Inf, ekor menghilang, level wet wajar terhadap dry (kalibrasi)
//  [2] ducking: ekor menipis saat vokal, mekar lagi saat jeda; gerakan halus (tanpa lompatan)
//  [3] EQ reverb hanya membentuk gema (+12 dB di 8 kHz mengangkat treble gema, bass tidak)
//  [4] ukuran / pre-delay digeser saat jalan: tanpa lompatan besar, tanpa NaN
//  [5] OFF: gema habis sendiri lalu diam (tidur), ON lagi hidup normal
// g++ -O2 -std=c++17 -o test_fdn test_fdn.cpp && ./test_fdn
#include <cstdio>
#include <cstdlib>
#include <vector>
#include "../../app/src/main/cpp/fdn_reverb.h"

static const float SR = 48000.f;
static int fails = 0;
static void check(bool ok, const char* what) {
    std::printf("%s  %s\n", ok ? "LULUS" : "GAGAL", what);
    if (!ok) ++fails;
}
static float rnd() { return (std::rand() / (float)RAND_MAX) * 2.f - 1.f; }
static float rmsDb(double acc, int n) { return 10.f * std::log10((float)(acc / std::max(1, n)) + 1e-20f); }

static FdnSet base() {
    FdnSet s;
    s.on = true;
    s.wetDb = 0.f;
    return s;
}

int main() {
    // [1] stabil + kalibrasi: derau 0,2 detik pada -20 dBFS RMS, lalu diam 8 detik
    {
        FdnReverb r; r.init(SR); FdnSet s = base(); s.sizePct = 50; r.prepare(s);
        double dryAcc = 0, wetAcc = 0; int nd = 0, nw = 0; bool bad = false;
        float tailEarly = 0, tailLate = 0;
        for (int i = 0; i < (int)(SR * 9); ++i) {
            const float t = i / SR;
            const float x = t < 3.f ? 0.1f * rnd() * 1.7f : 0.f;  // ~ -20 dBFS RMS
            float wl, wr; r.process(x, x, wl, wr);
            if (!std::isfinite(wl) || !std::isfinite(wr) || std::fabs(wl) > 4.f) bad = true;
            if (t >= 1.f && t < 3.f) { dryAcc += x * x; ++nd; wetAcc += 0.5 * (wl * wl + wr * wr); ++nw; }
            if (t >= 3.2f && t < 3.4f) tailEarly += wl * wl;
            if (t >= 8.8f && t < 9.f) tailLate += wl * wl;
        }
        const float diff = rmsDb(wetAcc, nw) - rmsDb(dryAcc, nd);
        std::printf("    wet - dry (wet 0 dB, ukuran 50%%) = %+.1f dB\n", diff);
        check(!bad, "[1] tanpa NaN/Inf, tanpa letupan > 4");
        check(tailLate < tailEarly * 1e-3f, "[1] ekor menghilang (>30 dB dalam ~6 detik)");
        check(diff > -9.f && diff < 3.f, "[1] level wet 0 dB berkisar sama dengan dry (-9..+3 dB)");
    }
    // [2] ducking
    {
        FdnReverb r; r.init(SR); FdnSet s = base(); s.duckDepthDb = 18.f; s.duckRecoverMs = 600.f; r.prepare(s);
        // Vokal: nada 220 Hz di -10 dBFS pada 0..2 s dan 4..6 s; jeda lain.
        std::vector<float> duckTrace;
        float prevG = 1.f, maxStep = 0.f;
        for (int i = 0; i < (int)(SR * 8); ++i) {
            const float t = i / SR;
            const bool talk = (t < 2.f) || (t >= 4.f && t < 6.f);
            const float x = talk ? 0.3f * std::sin(6.2831853f * 220.f * t) : 0.f;
            float wl, wr; r.process(x, x, wl, wr);
            const float g = std::exp(-18.f * r.duckAmount() * 0.11512925f);
            maxStep = std::max(maxStep, std::fabs(g - prevG));
            prevG = g;
            if (i % 480 == 0) duckTrace.push_back(g);
        }
        const float gTalk = duckTrace[(int)(1.5f * 100)];     // t = 1,5 s
        const float gPause1 = duckTrace[(int)(2.5f * 100)];   // 0,5 s setelah vokal
        const float gPause2 = duckTrace[(int)(3.9f * 100)];   // hampir 2 s setelah vokal
        std::printf("    gain ducking: bicara %.3f | 0,5 s setelah %.3f | 1,9 s setelah %.3f | langkah maks/sampel %.2e\n",
                    gTalk, gPause1, gPause2, maxStep);
        check(gTalk < 0.2f, "[2] saat vokal, ekor menipis dalam (~-18 dB)");
        check(gPause1 < 0.9f && gPause1 > gTalk * 1.5f, "[2] 0,5 s setelah vokal ekor sedang naik pelan (belum penuh, sudah mulai)");
        check(gPause2 > 0.9f, "[2] di jeda panjang ekor mekar lagi");
        check(maxStep < 4e-3f, "[2] gerakan halus: tanpa lompatan (langkah < 0,004 per sampel, ~20 ms serang)");
    }
    // [3] EQ reverb: bandingkan energi treble/bass gema dengan EQ datar vs EQ +12 dB di 8 kHz (pita 6,3k-10k)
    {
        auto run = [&](bool eq, float& lo, float& hi) {
            FdnReverb r; r.init(SR); FdnSet s = base(); s.eqOn = eq;
            if (eq) { s.eqDb[11] = 12.f; s.eqDb[12] = 12.f; }
            r.prepare(s);
            std::srand(7);
            HighPass dummy; (void)dummy;
            // pemisah sederhana: low = one-pole 300 Hz, high = x - one-pole 4 kHz
            float lpA = 0.f, lpB = 0.f; double aLo = 0, aHi = 0;
            const float cA = 1.f - std::exp(-6.2831853f * 300.f / SR), cB = 1.f - std::exp(-6.2831853f * 4000.f / SR);
            for (int i = 0; i < (int)(SR * 4); ++i) {
                const float x = i < (int)(SR * 1.5f) ? 0.1f * rnd() : 0.f;
                float wl, wr; r.process(x, x, wl, wr);
                lpA += cA * (wl - lpA); lpB += cB * (wl - lpB);
                if (i > (int)(SR * 0.5f)) { aLo += lpA * lpA; aHi += (wl - lpB) * (wl - lpB); }
            }
            lo = 10.f * std::log10((float)aLo + 1e-20f); hi = 10.f * std::log10((float)aHi + 1e-20f);
        };
        float lo0, hi0, lo1, hi1; run(false, lo0, hi0); run(true, lo1, hi1);
        std::printf("    treble gema %+.1f dB, bass gema %+.1f dB (EQ +12 dB @ 6,3k-10k)\n", hi1 - hi0, lo1 - lo0);
        check(hi1 - hi0 > 6.f, "[3] EQ reverb mengangkat treble gema");
        check(std::fabs(lo1 - lo0) < 1.5f, "[3] bass gema tidak ikut berubah");
    }
    // [4] ukuran dan pre-delay digeser saat jalan
    {
        FdnReverb r; r.init(SR); FdnSet s = base(); r.prepare(s);
        bool bad = false; float maxJump = 0.f, prev = 0.f; float peak = 0.f;
        for (int i = 0; i < (int)(SR * 10); ++i) {
            const float t = i / SR;
            if (i % 256 == 0) {
                s.sizePct = 50.f + 50.f * std::sin(t * 1.7f);
                s.preMs = 100.f + 100.f * std::sin(t * 2.3f);
                s.dampPct = 50.f + 40.f * std::sin(t * 0.9f);
                r.prepare(s);
            }
            const float x = 0.3f * std::sin(6.2831853f * 180.f * t) * (0.5f + 0.5f * std::sin(t * 3.f));
            float wl, wr; r.process(x, x, wl, wr);
            if (!std::isfinite(wl) || !std::isfinite(wr)) bad = true;
            maxJump = std::max(maxJump, std::fabs(wl - prev)); prev = wl; peak = std::max(peak, std::fabs(wl));
        }
        std::printf("    puncak %.3f | lompatan maks antar sampel %.3f\n", peak, maxJump);
        check(!bad, "[4] tanpa NaN/Inf saat fader digerakkan terus");
        check(maxJump < 0.2f * std::max(peak, 0.05f) + 0.02f, "[4] tanpa lompatan besar antar sampel");
    }
    // [5] OFF -> habis sendiri -> diam; ON lagi hidup
    {
        FdnReverb r; r.init(SR); FdnSet s = base(); r.prepare(s);
        for (int i = 0; i < (int)(SR * 1.f); ++i) { float a, b; r.process(0.2f * rnd(), 0.2f * rnd(), a, b); }
        s.on = false; r.prepare(s);
        float maxLate = 0.f; bool allZeroEnd = true;
        for (int i = 0; i < (int)(SR * 25.f); ++i) {
            float a, b; r.process(0.2f * rnd(), 0.2f * rnd(), a, b);  // dry tetap masuk, tapi send tertutup
            if (i > (int)(SR * 20.f)) { maxLate = std::max(maxLate, std::fabs(a) + std::fabs(b)); if (a != 0.f || b != 0.f) allZeroEnd = false; }
        }
        check(maxLate < 1e-6f && allZeroEnd, "[5] OFF: gema habis lalu benar-benar diam (mesin tidur)");
        s.on = true; r.prepare(s);
        double acc = 0;
        for (int i = 0; i < (int)(SR * 2.f); ++i) { float a, b; r.process(0.2f * rnd(), 0.2f * rnd(), a, b); acc += a * a; }
        check(acc > 1e-4, "[5] ON lagi: gema hidup");
    }
    std::printf(fails ? "\n%d TES GAGAL\n" : "\nSEMUA TES LULUS\n", fails);
    return fails ? 1 : 0;
}
