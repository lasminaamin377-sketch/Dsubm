#pragma once
// Monitor grafik frekuensi (v3.6). Thread audio hanya MENYALIN sampel ke cincin kecil, dan itu
// pun hanya saat monitor dinyalakan. FFT dihitung di thread layar saat grafik meminta data
// (sekitar 15x per detik), jadi thread audio tidak ikut berat.

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

// Cincin satu penulis (thread audio) / satu pembaca (thread layar). Pembaca selalu mengambil
// N sampel TERAKHIR; kalau tertimpa sedikit saat menyalin, akibatnya hanya grafik bergetar
// sesaat, tidak ada bahaya.
class SpecTap {
public:
    static constexpr uint32_t kSize = 16384;  // pangkat 2
    void clear() {
        std::fill(buf, buf + kSize, 0.f);
        w.store(0, std::memory_order_release);
    }
    void write(const float* x, int n) {
        uint32_t p = w.load(std::memory_order_relaxed);
        for (int i = 0; i < n; ++i) buf[(p + static_cast<uint32_t>(i)) & (kSize - 1)] = x[i];
        w.store(p + static_cast<uint32_t>(n), std::memory_order_release);
    }
    void readLast(float* out, int n) const {
        const uint32_t p = w.load(std::memory_order_acquire);
        const uint32_t start = p - static_cast<uint32_t>(n);
        for (int i = 0; i < n; ++i) out[i] = buf[(start + static_cast<uint32_t>(i)) & (kSize - 1)];
    }

private:
    float buf[kSize] = {};
    std::atomic<uint32_t> w{0};
};

class SpectrumAnalyzer {
public:
    static constexpr int kN = 4096;  // ~85 ms di 48 kHz, resolusi ~12 Hz

    SpectrumAnalyzer() {
        win.resize(kN);
        float sum = 0.f;
        for (int i = 0; i < kN; ++i) {
            win[i] = 0.5f - 0.5f * std::cos(6.2831853f * static_cast<float>(i) / (kN - 1));
            sum += win[i];
        }
        // Skala supaya sinus penuh (amplitudo 1.0) terbaca 0 dB.
        norm = 2.f / sum;
        re.resize(kN);
        im.resize(kN);
        tmp.resize(kN);
        power.resize(kN / 2 + 1);
    }

    // Gabungan daya dari beberapa sumber (sumber yang tidak berkorelasi: daya dijumlah),
    // lalu dipetakan ke [np] titik log 20 Hz - 20 kHz, dalam dB (min -120).
    // bandSum = false: tiap titik = puncak bin di sekitarnya (tampilan monitor lama).
    // bandSum = true (v4.0, Peta suara): tiap titik = JUMLAH daya di pita selebar jarak antar
    // titik (proporsional / per oktaf). Pink noise jadi datar, dan jumlah titik dalam satu pita
    // fader = energi pita itu, jadi peta bisa dibandingkan langsung dengan fader EQ.
    void analyze(const SpecTap* const* taps, int nTaps, float sampleRate, float* out, int np,
                 bool bandSum = false) {
        std::fill(power.begin(), power.end(), 0.f);
        for (int t = 0; t < nTaps; ++t) {
            if (taps[t] == nullptr) continue;
            taps[t]->readLast(tmp.data(), kN);
            for (int i = 0; i < kN; ++i) {
                re[i] = tmp[i] * win[i];
                im[i] = 0.f;
            }
            fft(re.data(), im.data(), kN);
            for (int k = 0; k <= kN / 2; ++k) {
                const float a = norm * std::sqrt(re[k] * re[k] + im[k] * im[k]);
                power[k] += a * a;
            }
        }
        const float binHz = sampleRate / kN;
        const float nyq = sampleRate * 0.5f;
        const float ratio = std::pow(1000.f, 1.f / static_cast<float>(std::max(1, np - 1)));
        const float half = std::sqrt(ratio);
        for (int p = 0; p < np; ++p) {
            const float f = 20.f * std::pow(ratio, static_cast<float>(p));
            if (f >= nyq) {
                out[p] = -120.f;
                continue;
            }
            const int k0 = static_cast<int>(std::ceil((f / half) / binHz));
            const int k1 = std::min(kN / 2, static_cast<int>(std::floor((f * half) / binHz)));
            float pw = 0.f;
            if (k1 >= k0 && k0 >= 1) {
                if (bandSum) {
                    for (int k = k0; k <= k1; ++k) pw += power[k];
                } else {
                    for (int k = k0; k <= k1; ++k) pw = std::max(pw, power[k]);
                }
            } else {
                // Titik lebih rapat dari resolusi FFT (frekuensi rendah): interpolasi.
                const float x = f / binHz;
                const int a = std::max(1, std::min(kN / 2 - 1, static_cast<int>(x)));
                const float fr = std::min(1.f, std::max(0.f, x - static_cast<float>(a)));
                pw = power[a] * (1.f - fr) + power[a + 1] * fr;
                // Mode jumlah: kerapatan daya per bin x lebar pita titik ini (dalam bin).
                if (bandSum) pw *= (f * half - f / half) / binHz;
            }
            out[p] = std::max(-120.f, 10.f * std::log10(pw + 1e-13f));
        }
    }

private:
    static void fft(float* xr, float* xi, int n) {
        for (int i = 1, j = 0; i < n; ++i) {
            int bit = n >> 1;
            for (; j & bit; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                std::swap(xr[i], xr[j]);
                std::swap(xi[i], xi[j]);
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            const float ang = -6.2831853f / static_cast<float>(len);
            const float wr = std::cos(ang), wi = std::sin(ang);
            for (int i = 0; i < n; i += len) {
                float cr = 1.f, ci = 0.f;
                for (int j = 0; j < len / 2; ++j) {
                    const int a = i + j, b = i + j + len / 2;
                    const float tr = xr[b] * cr - xi[b] * ci;
                    const float ti = xr[b] * ci + xi[b] * cr;
                    xr[b] = xr[a] - tr;
                    xi[b] = xi[a] - ti;
                    xr[a] += tr;
                    xi[a] += ti;
                    const float ncr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = ncr;
                }
            }
        }
    }

    std::vector<float> win, re, im, tmp, power;
    float norm = 1.f;
};
