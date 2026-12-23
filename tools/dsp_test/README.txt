Tes DSP multiband di host (butuh g++). Jalankan dari folder ini:

  g++ -O2 -std=c++17 -o test_mb test_mb.cpp && ./test_mb
  g++ -O2 -std=c++17 -o test_chain test_chain.cpp && ./test_chain
  g++ -O2 -std=c++17 -o test_link test_link.cpp && ./test_link
  # cek sintaks audio_engine.cpp tanpa NDK (pakai stub oboe/jni):
  g++ -std=c++17 -fsyntax-only -Istubs -I../../app/src/main/cpp ../../app/src/main/cpp/audio_engine.cpp

Yang dicek: respons rata (crossover), auto level ke target, desis beku saat diam,
efek kontrol sibilance, stabilitas (NaN) dan crossfade antar mode.
  g++ -O2 -std=c++17 -o test_series test_series.cpp \&\& ./test_series   # v4.1: kombinasi Compressor/Multiband

v4.4 (reverb FDN):
  g++ -O2 -std=c++17 -o test_fdn test_fdn.cpp && ./test_fdn
  g++ -O2 -std=c++17 -Istubs -I../../app/src/main/cpp -o test_engine_rvb test_engine_rvb.cpp && ./test_engine_rvb
  # test_fdn: stabil/kalibrasi, ducking halus, EQ hanya di gema, fader digerakkan, OFF -> diam.
  # test_engine_rvb: audio_engine.cpp asli (stub oboe): dry tidak bergeser, Solo, B/C tak berubah.

v4.5 (Sub master):
  g++ -O2 -std=c++17 -Istubs -I../../app/src/main/cpp -o test_submaster_tap test_submaster_tap.cpp && ./test_submaster_tap
  # tap Sub master == isi rekaman (jalur biasa dan dua-master), volume hanya di sisi baca, keluaran telinga tidak berubah.
