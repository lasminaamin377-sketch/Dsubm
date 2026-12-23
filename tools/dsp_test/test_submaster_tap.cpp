// Tes tap Sub master v4.5 pada audio_engine.cpp asli (stub oboe/jni):
//  [1] OFF: cincin Sub master tidak terisi
//  [2] jalur biasa: isi tap == isi rekaman (titik yang sama: sesudah limiter, sebelum EQ keluaran)
//  [3] dua master (A + B): isi tap == isi rekaman
//  [4] volume sub master (dB) hanya mengubah hasil baca (setengah untuk -6,02 dB), bukan audio dalam
//  [5] senyap sungguhan di ujung bawah volume
//  [6] Sub master tidak mengubah keluaran telinga (out) dibanding saat OFF
// g++ -O2 -std=c++17 -Istubs -I../../app/src/main/cpp -o test_submaster_tap test_submaster_tap.cpp && ./test_submaster_tap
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
    oboe::AudioStream stream;
    Rig() {
        e->sampleRate = 48000.f;
        e->blockCap = 8192;
        e->dualOut.assign(8192 * 2, 0.f); e->dualRec.assign(8192 * 2, 0.f); e->recB.assign(8192 * 2, 0.f);
        for (int s = 0; s < NSTRIPS; ++s) {
            Strip& st = e->strips[s];
            st.srcCh = s == 0 ? 1 : 2;
            st.src.assign(8192 * st.srcCh, 0.f); st.out.assign(8192 * 2, 0.f);
            st.raw.assign(8192, 0.f); st.pre.assign(8192, 0.f);
            st.rev.init(48000.f); if (s == 0) st.fdn.init(48000.f);
            st.chain.reset(); st.scale.reset(); st.veq.reset();
            e->params[s * P_STRIP + P_IN_GAIN].store(0.f);
        }
        e->capComp.store(1.f);
    }
    // alirkan musik B (nada 440 Hz, 0,4) ke ring tangkap, lalu proses nBlok blok 256 frame
    // kembalikan keluaran telinga (out) semua blok
    std::vector<float> run(int nBlok) {
        std::vector<float> tone(48000 * 2);
        for (int i = 0; i < 48000; ++i) tone[2 * i] = tone[2 * i + 1] = 0.4f * std::sin(6.2831853f * 440.f * i / 48000.f);
        e->pushCapture(1, tone.data(), 48000);
        std::vector<float> all;
        std::vector<float> out(256 * 2);
        for (int b = 0; b < nBlok; ++b) {
            e->onAudioReady(&stream, out.data(), 256);
            all.insert(all.end(), out.begin(), out.end());
        }
        return all;
    }
};

static std::vector<float> drain(Rig& r, bool sub) {
    std::vector<float> v, buf(4096);
    for (;;) {
        int n = sub ? r.e->readSubMaster(buf.data(), 4096) : r.e->readRecorded(buf.data(), 4096);
        if (n <= 0) break;
        v.insert(v.end(), buf.begin(), buf.begin() + n);
    }
    return v;
}
static float maxDiff(const std::vector<float>& a, const std::vector<float>& b, float gain = 1.f) {
    if (a.size() != b.size()) return 1e9f;
    float m = 0.f; for (size_t i = 0; i < a.size(); ++i) m = std::max(m, std::fabs(a[i] * gain - b[i])); return m;
}

int main() {
    // [1] OFF
    { Rig r; r.e->srcMask.store(SRC_INT); r.run(50); check(drain(r, true).empty(), "[1] OFF: cincin Sub master kosong"); }

    // [2] jalur biasa (hanya B), rekam + sub bersamaan
    std::vector<float> earOff;
    { Rig r; r.e->srcMask.store(SRC_INT); earOff = r.run(80); }
    {
        Rig r; r.e->srcMask.store(SRC_INT);
        r.e->setRecording(true); r.e->setSubMaster(true);
        std::vector<float> ear = r.run(80);
        auto rec = drain(r, false), sub = drain(r, true);
        std::printf("    jalur biasa: rekam %zu float, sub %zu float\n", rec.size(), sub.size());
        check(!sub.empty() && sub.size() == rec.size(), "[2] jumlah sampel tap == rekaman");
        check(maxDiff(sub, rec) == 0.f, "[2] isi tap == isi rekaman (persis)");
        float pk = 0.f; for (float x : sub) pk = std::max(pk, std::fabs(x));
        check(pk > 0.05f, "[2] tap berisi audio (bukan senyap)");
        check(maxDiff(ear, earOff) == 0.f, "[6] keluaran telinga sama persis dengan saat Sub master OFF");
    }
    // [3] dua master: A (mic, senyap) + B
    {
        Rig r; r.e->srcMask.store(SRC_MIC | SRC_INT); r.e->dualPref.store(true);
        r.e->setRecording(true); r.e->setSubMaster(true);
        r.run(80);
        auto rec = drain(r, false), sub = drain(r, true);
        std::printf("    dua master: rekam %zu float, sub %zu float\n", rec.size(), sub.size());
        check(!sub.empty() && maxDiff(sub, rec) == 0.f, "[3] dua master: isi tap == isi rekaman (persis)");
    }
    // [4][5] volume
    {
        Rig r; r.e->srcMask.store(SRC_INT);
        r.e->setRecording(true); r.e->setSubMaster(true);
        r.e->params[G_SUB_VOL].store(-6.0206f);
        r.run(80);
        auto rec = drain(r, false), sub = drain(r, true);
        check(!sub.empty() && maxDiff(rec, sub, 0.5f) < 1e-4f, "[4] volume -6,02 dB: tap = setengah dari rekaman (rekaman tidak ikut berubah)");
        Rig q; q.e->srcMask.store(SRC_INT); q.e->setSubMaster(true); q.e->params[G_SUB_VOL].store(-90.f); q.run(80);
        auto z = drain(q, true); float pk = 0.f; for (float x : z) pk = std::max(pk, std::fabs(x));
        check(!z.empty() && pk == 0.f, "[5] volume di ujung bawah: tap senyap sungguhan");
    }
    std::printf(fails ? "\n%d TES GAGAL\n" : "\nSEMUA TES LULUS\n", fails);
    return fails ? 1 : 0;
}
