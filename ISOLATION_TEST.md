# Uji mode Isolasi Suara Asli

Build ini menambahkan mode non-root eksperimental untuk Samsung/Android 12.

## Uji pertama

1. Install APK debug hasil GitHub Actions.
2. Buka DbxComp → Sumber.
3. Aktifkan **A Mic / line-in / USB** dan **B Suara internal HP**.
4. Pastikan **Isolasi suara asli (non-root, eksperimental)** aktif.
5. Pilih output yang sama dengan headset/speaker yang biasa dipakai.
6. START → setujui izin capture.
7. Putar YouTube.

### Hasil yang diharapkan

- YouTube tidak terdengar sebagai jalur media asli.
- Suara YouTube yang masuk DbxComp tetap terdengar melalui output hasil proses.
- Mic tetap masuk ke strip A.
- Saat STOP, volume media dikembalikan ke nilai sebelum START.

### Jika hasilnya salah

- Jika hasil proses tidak terdengar tetapi YouTube masih terdengar, matikan toggle isolasi dan STOP/START ulang.
- Jika headset berubah menjadi jalur komunikasi/telepon atau routing Samsung tidak sesuai, catat apakah output yang dipakai adalah speaker internal, headset kabel, USB, atau Bluetooth.
- Jangan menilai dari volume saja; dengarkan apakah echo/dobel hilang.

Mode ini sengaja dibuat sebagai eksperimen. Android `AudioPlaybackCapture` memang menyalin playback dan tidak mematikan sumber asli, sehingga isolasi harus dilakukan di sisi output/routing.

## v3.5.3: jalur mic sendiri

Penyebab mic telat di 3.5.2: saat isolasi aktif, SELURUH keluaran aplikasi (termasuk mic)
lewat jalur telepon (VoiceCommunication + mode komunikasi) yang lambat. Saat B mati, keluaran
kembali ke jalur media yang cepat, makanya mic normal.

Perbaikan: mic diberi pintu keluar sendiri (stream Oboe kedua, latensi rendah) dan bertemu B di
mixer HP. B tetap di jalur telepon (isolasi YouTube tidak berubah).

- Pilihan "Pintu keluar mic saat isolasi" di tab Sumber: Gabung (lama) / Alarm / Notifikasi /
  Suara sistem. Bawaan: Alarm. Keras mic di telinga ikut volume jalur itu.
- Tiap jalur punya salinan master sendiri (setelan sama): EQ, gain, limiter, volume luar.
- Rekaman: mic + B dijahit di jalur mic, B ditunda sebesar latensi B + latensi mic supaya
  suara penyanyi jatuh tepat di musik yang ia dengar.
- Mode komunikasi kini dipasang SEBELUM stream dibuka.
- Pemangkas telat mic yang mengendap (berlaku untuk semua mode).
- Sekitar 2 detik setelah START muncul angka latensi tiap jalur.

Yang perlu diuji: mic cepat saat A+B ON; mic terdengar hanya di headset (bukan juga di speaker);
rekaman mic pas dengan musik; YouTube tetap bersih.
