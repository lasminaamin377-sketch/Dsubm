#include <cstdio>
#include "../../app/src/main/cpp/compressor.h"
// v4.1: tabel kombinasi Compressor / Multiband -> level keluar & GR
float run(bool comp, bool mb, bool autoOn, float compRatio) {
    const float SR = 48000.f; StereoChain ch; ch.reset();
    ProcParams p; p.limOn = false; p.compOn = comp; p.mb.on = mb; p.mb.autoOn = autoOn;
    p.comp.thresholdDb = -30; p.comp.ratio = compRatio;
    p.mb.c.thresholdDb = -30; p.mb.c.ratio = 4;
    double acc = 0; int n = 0; float redSum = 0;
    for (int i = 0; i < (int)(SR * 4); ++i) {
        if (i % 256 == 0) ch.prepare(SR, p);
        float t = i / SR, x = 0.3f * std::sin(6.2831853f * 300.f * t);
        float yl, yr, red; ch.process(x, x, false, p, yl, yr, red);
        if (i > SR * 2) { acc += yl * yl; n++; redSum += red; }
    }
    printf("  comp %-3s mb %-3s auto %-3s compRatio %4.1f -> keluar %6.1f dB RMS, GR rata %5.1f dB\n",
        comp ? "ON" : "OFF", mb ? "ON" : "OFF", autoOn ? "ON" : "OFF", compRatio, 10 * log10(acc / n), redSum / n);
    return 0;
}
int main() {
    run(false, false, false, 4); run(true, false, false, 4); run(false, true, false, 4); run(true, true, false, 4);
    printf(" ganti Ratio Compressor saat Compressor OFF + MB ON (harus TIDAK berubah):\n");
    run(false, true, false, 1); run(false, true, false, 20);
}
