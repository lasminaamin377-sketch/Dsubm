// Tes tingkat mesin v4.4: reverb FDN di strip A + Solo reverb (memakai audio_engine.cpp asli
// lewat stub oboe/jni; processStrip dipanggil langsung).
//  [1] reverb OFF: keluaran strip A = dry (tidak berubah dibanding sebelum v4.4)
//  [2] reverb ON: dry tidak tersentuh (keluaran = dry + gema), ekor tetap ada saat input diam
//  [3] Solo ON: A, B, C asli senyap di keluaran strip, gema A tetap sama persis (masukan tidak dicabut)
//  [4] Solo OFF lagi: kembali sama seperti sebelum Solo; perpindahan halus (tanpa klik)
//  [5] EQ reverb hanya mengubah gema (dry tetap)
// g++ -O2 -std=c++17 -Istubs -I../../app/src/main/cpp -o test_engine_rvb test_engine_rvb.cpp && ./test_engine_rvb
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>
#include <android/log.h>
#include <jni.h>
#include <oboe/Oboe.h>
#define private public
#include "../../app/src/main/cpp/audio_engine.cpp"
#undef private

static int fails = 0;
static void check(bool ok, const char* what) { std::printf("%s  %s\n", ok ? "LULUS" : "GAGAL", what); if (!ok) ++fails; }

struct Rig {
    std::shared_ptr<Engine> e = std::make_shared<Engine>();
    Rig() {
        e->sampleRate = 48000.f;
        for (int s = 0; s < NSTRIPS; ++s) {
            Strip& st = e->strips[s];
            st.srcCh = s == 0 ? 1 : 2;
            st.src.assign(256 * st.srcCh, 0.f); st.out.assign(256 * 2, 0.f);
            st.raw.assign(256, 0.f); st.pre.assign(256, 0.f);
            st.rev.init(48000.f); if (s == 0) st.fdn.init(48000.f);
            st.chain.reset(); st.scale.reset(); st.veq.reset();
            e->params[s * P_STRIP + P_IN_GAIN].store(0.f);
        }
        e->capComp.store(1.f);
    }
    void set(int rv, float v) { e->params[G_RVB_BASE + rv].store(v); }
};

static float voice(int i) {  // frasa 0,6 s bicara, 0,9 s diam, berulang
    const float t = i / 48000.f; const float ph = std::fmod(t, 1.5f);
    return ph < 0.6f ? 0.25f * std::sin(6.2831853f * 220.f * t) : 0.f;
}
static float noiseB(int i) { return 0.2f * std::sin(6.2831853f * 1000.f * i / 48000.f); }

// jalankan [secs] detik; kembalikan keluaran strip 0 (mono L), strip 1 (L), strip 2 (L)
struct Trace { std::vector<float> a, b, c; };
static Trace run(Rig& r, float secs, float soloFromS = -1.f, float soloToS = -1.f) {
    Trace t; const int total = (int)(48000 * secs);
    for (int blk = 0; blk * 256 < total; ++blk) {
        const float ts = blk * 256 / 48000.f;
        if (soloFromS >= 0.f) r.set(RV_SOLO, (ts >= soloFromS && ts < soloToS) ? 1.f : 0.f);
        for (int i = 0; i < 256; ++i) {
            const int n = blk * 256 + i;
            r.e->strips[0].src[i] = voice(n);
            r.e->strips[1].src[i * 2] = r.e->strips[1].src[i * 2 + 1] = noiseB(n);
            r.e->strips[2].src[i * 2] = r.e->strips[2].src[i * 2 + 1] = 0.5f * noiseB(n);
        }
        for (int s = 0; s < NSTRIPS; ++s) r.e->processStrip(s, 256, 256, false, false);
        for (int i = 0; i < 256; ++i) {
            t.a.push_back(r.e->strips[0].out[i * 2]);
            t.b.push_back(r.e->strips[1].out[i * 2]);
            t.c.push_back(r.e->strips[2].out[i * 2]);
        }
    }
    return t;
}
static float maxDiff(const std::vector<float>& x, const std::vector<float>& y, size_t from, size_t to) {
    float m = 0.f; for (size_t i = from; i < to && i < x.size() && i < y.size(); ++i) m = std::max(m, std::fabs(x[i] - y[i])); return m;
}
static float maxAbs(const std::vector<float>& x, size_t from, size_t to) {
    float m = 0.f; for (size_t i = from; i < to && i < x.size(); ++i) m = std::max(m, std::fabs(x[i])); return m;
}

int main() {
    const size_t SR = 48000;
    // referensi: reverb OFF (perilaku sebelum v4.4)
    Rig off; off.set(RV_ON, 0.f); Trace tOff = run(off, 6.f);
    // [1] OFF + wet -90 + ON tapi wet senyap tetap = dry
    { Rig r; r.set(RV_ON, 1.f); r.set(RV_WET, -90.f); Trace t = run(r, 6.f);
      check(maxDiff(t.a, tOff.a, 0, 6 * SR) < 1e-6f, "[1] reverb ON dengan wet senyap: keluaran A identik dengan reverb OFF (dry tidak bergeser)"); }
    // [2] ON: dry + gema
    Rig on; on.set(RV_ON, 1.f); on.set(RV_WET, -6.f); on.set(RV_DUCK_DEPTH, 0.f); Trace tOn = run(on, 6.f);
    {
        const float tailPeak = maxAbs(tOn.a, (size_t)(0.7 * SR), (size_t)(1.4 * SR));      // jeda: hanya gema
        const float offPeak = maxAbs(tOff.a, (size_t)(0.7 * SR), (size_t)(1.4 * SR));
        std::printf("    jeda 0,7-1,4 s: puncak gema %.4f (OFF: %.6f)\n", tailPeak, offPeak);
        check(tailPeak > 0.01f && offPeak < 1e-6f, "[2] ON: saat input diam gema masih terdengar; OFF: senyap");
        check(maxDiff(tOn.b, tOff.b, 0, 6 * SR) < 1e-6f && maxDiff(tOn.c, tOff.c, 0, 6 * SR) < 1e-6f, "[2] strip B dan C tidak berubah oleh reverb A");
    }
    // [3] Solo ON dari 3 s sampai 4,5 s
    Rig sl; sl.set(RV_ON, 1.f); sl.set(RV_WET, -6.f); sl.set(RV_DUCK_DEPTH, 0.f); Trace tSolo = run(sl, 6.f, 3.f, 4.5f);
    {
        const size_t f = (size_t)(3.1 * SR), to = (size_t)(4.5 * SR);
        check(maxAbs(tSolo.b, f, to) < 1e-6f && maxAbs(tSolo.c, f, to) < 1e-6f, "[3] Solo ON: B dan C asli senyap di keluaran strip");
        // A saat solo = gema saja = (ON) - (OFF)
        std::vector<float> wetRef(tOn.a.size());
        for (size_t i = 0; i < wetRef.size(); ++i) wetRef[i] = tOn.a[i] - tOff.a[i];
        const float d = maxDiff(tSolo.a, wetRef, f, to);
        std::printf("    selisih A(solo) vs gema murni: %.2e | puncak gema saat solo %.4f\n", d, maxAbs(tSolo.a, f, to));
        check(d < 1e-5f, "[3] Solo ON: A = gema murni, identik dengan gema tanpa solo (masukan reverb tidak dicabut)");
        check(maxAbs(tSolo.a, f, to) > 0.01f, "[3] Solo ON: gema tetap terdengar");
    }
    // [4] sesudah solo OFF kembali sama; peralihan halus
    {
        const size_t f = (size_t)(4.7 * SR);
        check(maxDiff(tSolo.a, tOn.a, f, 6 * SR) < 1e-5f && maxDiff(tSolo.b, tOff.b, f, 6 * SR) < 1e-6f, "[4] Solo OFF: A dan B kembali identik dengan tanpa solo");
        float jumpA = 0.f, jumpB = 0.f;
        for (size_t i = (size_t)(2.9 * SR); i < (size_t)(3.3 * SR); ++i) jumpB = std::max(jumpB, std::fabs(tSolo.b[i] - tSolo.b[i - 1]));
        for (size_t i = (size_t)(4.4 * SR); i < (size_t)(4.9 * SR); ++i) jumpA = std::max(jumpA, std::fabs(tSolo.a[i] - tSolo.a[i - 1]));
        std::printf("    lompatan maks antar sampel: B saat solo ON %.4f, A saat solo OFF %.4f (sinus 0,2 / 0,25)\n", jumpB, jumpA);
        check(jumpB < 0.03f && jumpA < 0.06f, "[4] peralihan Solo halus (tanpa klik)");
    }
    // [5] EQ reverb: dry tetap, gema berubah
    {
        Rig q; q.set(RV_ON, 1.f); q.set(RV_WET, -6.f); q.set(RV_DUCK_DEPTH, 0.f); q.set(RV_EQ_ON, 1.f);
        for (int b = 0; b < 15; ++b) q.set(RV_EQ0 + b, b >= 10 ? 12.f : -12.f);
        Trace t = run(q, 6.f);
        std::vector<float> w1(tOn.a.size()), w2(tOn.a.size());
        for (size_t i = 0; i < w1.size(); ++i) { w1[i] = tOn.a[i] - tOff.a[i]; w2[i] = t.a[i] - tOff.a[i]; }
        check(maxDiff(w1, w2, SR, 6 * SR) > 0.01f, "[5] EQ reverb mengubah gema");
        // dry: periksa dengan wet senyap + EQ ekstrem
        Rig q2; q2.set(RV_ON, 1.f); q2.set(RV_WET, -90.f); q2.set(RV_EQ_ON, 1.f);
        for (int b = 0; b < 15; ++b) q2.set(RV_EQ0 + b, 12.f);
        Trace t2 = run(q2, 3.f);
        check(maxDiff(t2.a, tOff.a, 0, 3 * SR) < 1e-6f, "[5] EQ reverb ekstrem tidak menyentuh suara asli (dry)");
    }
    std::printf(fails ? "\n%d TES GAGAL\n" : "\nSEMUA TES LULUS\n", fails);
    return fails ? 1 : 0;
}
