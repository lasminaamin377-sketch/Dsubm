# DbxComp

<img src="docs/logo.png" alt="Logo DbxComp" width="128">

Compressor + limiter real-time untuk Android, terinspirasi perangkat dbx.
Mic / line-in -> compressor (RMS, soft knee) -> limiter -> output, dengan Oboe
(audio latensi rendah) dan meter gain reduction.

## Baru di v4.5 (Sub master: master -> mic virtual)

Tab **Master** punya kelompok baru **Sub master (mic virtual)** di paling bawah. Tujuannya: aplikasi lain (TikTok Live, perekam suara) yang memakai mic menerima **hasil olahan DbxComp**, bukan mic asli HP. Fitur lama tidak diubah.

- **Saklar Sub master ON** dan **fader Volume Sub master** (-60..+6 dB, ujung bawah = senyap). ON/OFF tidak disimpan (selalu OFF saat dibuka) dan berhenti sendiri saat STOP. Volume ikut tersimpan seperti fader lain, tetapi tidak masuk preset.
- **Titik ambil**: master di titik rekam (sesudah limiter, sebelum EQ keluaran dan volume luar). Jalur biasa, dua-master, dan jalur mic terpisah semua dicakup, dan isinya persis sama dengan yang direkam (diuji di host).
- **Jalur kirim**: mesin native menyalin master ke cincin sendiri -> thread di aplikasi (`SubMasterClient`) membaca, mengubah ke 48000 Hz / 16-bit / stereo selang-seling, lalu mengirim lewat Binder ke `SubMasterService`, yaitu **Shizuku UserService ber-UID 0** (backend Root Magisk). Di sana `SubMaster` (dari DBX PoC, panggilan routing tidak diubah) mengalihkan rekaman mic ke AudioTrack mic virtual (AudioPolicy LOOP_BACK).
- **Syarat**: Shizuku berjalan dengan backend **Root Magisk** dan DbxComp sudah diberi izin di Shizuku. UID service harus 0; bila bukan, Sub master menolak dan menulis alasannya di baris Status.
- **Anti-feedback**: UID aplikasi DbxComp (mic aslinya ada di proses ini) dan UID 0 dikecualikan dari pengalihan mic.
- **Pengaman**: service tidak dijalankan sebagai daemon (mati bersama aplikasi); bila tidak ada kiriman 5 detik, service mencabut routing sendiri. Bila mesin DbxComp berhenti, aplikasi mengirim hening supaya mic virtual tetap berdetak.
- Mesin: satu parameter baru `G_SUB_VOL` paling akhir (indeks lama tidak bergeser), cincin `subRing`, dan dua fungsi JNI (`nativeSetSubMaster`, `nativeReadSubMaster`). Tes host: `tools/dsp_test/test_submaster_tap.cpp`.

## Baru di v4.4 (reverb FDN A Mic)

Tab **Reverb** punya empat kelompok baru di bawah reverb lama (reverb lama Freeverb tidak diubah). Semuanya khusus **A Mic** dulu; B dan C menyusul setelah A lolos uji.

- **Reverb FDN** (8 garis, matriks Householder, peredam di dalam loop; ringan untuk HP). Fader: Ukuran ruang, Pre-delay, Jumlah gema (wet), Peredam. Ada tombol ON (bawaan OFF, jadi bunyi lama tidak berubah). Gema dihitung dari suara A Mic sesudah rantai strip lalu dijumlahkan ke suara asli yang tidak diubah. Saat BYP aktif, send reverb ditutup halus.
- **Ducking reverb ("bernapas")**: ekor menipis saat vokal A bunyi, mekar lagi di jeda. Fader Kedalaman (0-30 dB) dan Pulih (50-3000 ms). Pendeteksi: di bawah sekitar -50 dBFS = jeda, di atas sekitar -30 dBFS = vokal penuh, di antaranya bertahap (smoothstep); menipis ~20 ms, mekar sesuai Pulih. Tanpa saklar mendadak.
- **EQ reverb 15 pita** (titik tengah 1 kHz, sama dengan EQ v4.3) hanya di jalur gema: sesudah reverb, sebelum dijumlahkan ke suara asli. OFF = lurus (0 dB).
- **Solo reverb**: ON = dry A, B, C dibisukan (turun halus ~5 ms) di keluaran strip, hanya gema yang terdengar. Masukan reverb tetap mengalir (dry diambil sebelum gain solo). Tanda merah di atas layar selama ON (ketuk untuk mematikan). Solo tidak disimpan di preset dan selalu OFF saat aplikasi dibuka. Catatan: Solo dibisukan sebelum Master, jadi rekaman yang sedang berjalan ikut hanya berisi gema.
- **Preset**: objek baru `reverb_fdn_a` dan `eq_reverb_a`. Preset lama (tanpa objek itu) dimuat dengan reverb FDN OFF; Netral juga mematikannya.
- Mesin: 24 parameter baru di paling akhir (`G_RVB_BASE` / `AudioEngine.P_RVB_BASE`), indeks lama tidak bergeser. Modul baru `fdn_reverb.h`. Tes host: `tools/dsp_test/test_fdn.cpp` dan `test_engine_rvb.cpp`.

## Baru di v4.3 (EQ 15 pita + Komp A/B/C)

- **EQ 15 pita, titik tengah 1 kHz**: 20(shelf) 40 80 160 250 400 630 1k 1.6k 2.5k 4k 6.3k 10k 14k 20k(shelf). Berlaku di semua EQ per strip (A/B/C), peta, dan preset. Setelan lama dipindah ke pita terdekat; pita baru (400, 1.6k, 6.3k) mulai 0 dB. File .peta/.eq dan preset lama tetap terbaca.
- **Tab Komp: B dan C punya Skala dan Multiband+Auto sendiri**, sama seperti A. Preset lama dimuat dengan Skala/Multiband B dan C OFF.
- **Fader sibilance selalu tampil** (Auto ON maupun OFF). Ini kekuatan (%), bukan digeser Auto; yang diikuti Auto adalah fader Threshold Multiband. Ada bacaan Auto langsung dari mesin.
- **Sentuh ambil alih**: fader yang sedang diikuti Auto, bila disentuh, jadi manual.
- Catatan: Multiband B/C berjalan L/R tidak terhubung; Skala menambah sekitar 6 ms latensi di semua strip.

## Baru di v4.2 (sentuh)

- **Tombol menyala saat disentuh**: semua tombol di baris tab (Tone, Komp, Reverb, Master, Preset) dan baris A / B / C (termasuk tombol Strip dan tombol M) tampil lebih terang selama jari menekan.
- **Baris A / B / C lebih mudah disentuh**: tinggi tombol 38 -> 46 dp, tombol mute **M** 26 -> 40 x 38 dp.
- **Tab Sumber: perangkat jadi sakelar ON/OFF** (bukan satu pilihan) untuk Default, headset, speaker, mic, dan perangkat lain yang terdeteksi. Pilihan diingat.
  - **Output boleh lebih dari satu**: yang pertama menyala = jalur utama; lainnya menerima salinan hasil akhir lewat stream tersendiri (maks. 3 tambahan). Jam tiap perangkat berbeda, jadi salinan bisa terlambat sedikit (Bluetooth paling telat). Dengan Rekam terpisah / jalur mic sendiri, salinan hanya membawa jalur utama. Bila ada yang gagal dibuka, muncul pemberitahuan dan yang lain tetap jalan.
  - **Input tetap satu**: Android tidak memberi aplikasi beberapa mic aktif sekaligus, jadi menyalakan input baru mematikan yang lama (tertulis di layar). Minimal satu input dan satu output selalu menyala.
- **Fader Volume fisik (tombol HP)** di bagian paling bawah tab Master: menggeser fungsi tombol volume fisik saja (bukan Volume luar di dalam mesin). Saat START dengan Isolasi ON yang digerakkan volume panggilan, selain itu volume media. Tertulis "Langkah n dari N" dan dB dari penuh; ikut berubah bila tombol fisik ditekan. Langkahnya bulat sesuai Android.
- Tulisan tombol A / B / C dibuat dua baris (huruf di atas, nama di bawah) supaya tidak berdesakan.
- Perubahan mesin: `nativeStart` menerima daftar output tambahan; `nativeGetMirrorCount`.

## Baru di v4.1 (jujur)

Membereskan kerancuan Compressor / Multiband / Auto di tab A Mic - Komp:
- **Berurutan**: suara strip A = Skala -> Compressor -> Multiband -> Limiter. Compressor ON + Multiband ON = keduanya benar-benar bekerja (dulu Multiband diam-diam menggantikan Compressor walau tombolnya ON).
- **Multiband punya 6 fader sendiri**: Threshold (dipakai saat Auto OFF), Ratio, Attack, Release, Knee, Makeup. Fader kotak Compressor tidak lagi ikut menyetir Multiband.
- **Tanda jujur**: tulisan kuning di kotak Multiband menyebut fader yang sedang bekerja; fader yang tidak dipakai diredupkan (Auto ON: Threshold redup; Auto OFF: Target, Kekuatan, Sibilance, Noise floor redup; Multiband OFF: semua redup). Tombol Auto ditulis "hanya bekerja bila Multiband aktif".
- **Bunyi lama dijaga**: setelan tersimpan dan preset dari versi sebelumnya disalin otomatis (angka Compressor A -> fader Multiband); bila dulu Multiband ON dan Compressor A ON, Compressor A dimatikan (karena dulu memang tidak bekerja). Muncul pemberitahuan sekali saat itu terjadi.
- Preset baru menyimpan fader Multiband di objek `compressor_vokal` (`mb_threshold_db`, `mb_ratio`, ...).
- Perbaikan kecil: deteksi setelan versi lama saat aplikasi dibuka kini benar (sebelumnya pemeriksaan ukuran data tidak pernah terpicu).

## Baru di v4.0 (peta)

- Tab Grafik (sentuh area meter), kotak baru **Peta suara**: karakter nada suara (tebal di mana, tipis di mana), bukan keras-pelannya. Bekerja selama Monitor grafik ON.
  - **Titik intip**: A Mic / B Internal / C ROOT (asli, sebelum semua olahan) atau Master (hasil akhir di titik rekam).
  - **Sidik** (toska): rata-rata sekitar 3 detik, hening tidak dihitung. Sumbu dB relatif (0 = rata-rata pita 40 Hz - 14 kHz); pink noise tampil datar.
  - **Tampilan luas** = 12 batang persis pembagian 12 fader EQ; **Tampilan detail** = kurva halus.
  - **Garis kemiringan** + angka dB/oktaf dan kata (gelap / hangat / seimbang / terang).
  - **Bentuk fader EQ** (kuning): 12 fader strip itu digambar di sumbu yang sama.
  - **Tangkap**: tekan mulai, tekan selesai, beri nama dan catatan. Tersimpan sebagai `nama.peta.json`.
- Kotak **Perpustakaan peta**: Hubungkan folder Peta (Documents/DbxComp/Peta, dibuat otomatis), Tumpuk (bandingkan sampai 2 peta di atas sidik), Info, Bagikan, Hapus.
- Kotak **Jadikan EQ**: fader EQ strip titik intip digeser supaya karakter sumber mendekati peta acuan (selisih per pita, level total tetap, dengan Kekuatan dan Batas per pita). Daftar perubahan ditampilkan dulu; ada tombol Urungkan.
- Tab Tone, kotak **Sub preset EQ (strip terpilih)**: simpan / muat EQ 12 pita saja untuk A, B, atau C (`nama.eq.json` di folder Peta), plus Nolkan.
- Mesin: titik intip baru per sumber (A/B/C sebelum olahan), dan analisa mode jumlah daya per pita (`nativeGetSpectrumTap`). Hanya menyalin sampel saat Monitor grafik ON, seperti sebelumnya.

## Baru di v3.9 (tata-letak)

- Bilah atas: meter level, START, REK, lalu kolom BYP yang dibelah dua: **BYP** di atas, tombol tab **Sumber** di bawah.
- Sentuh **area meter** untuk membuka tab Grafik (area meter berbingkai biru saat Grafik terbuka).
- Baris tab: Tone, Komp, Reverb, **Master**, Preset. Sumber (hijau toska) dan Master (emas) diberi warna khusus.
- Baris ketiga: tombol tab **Strip**, lalu A / B / C. Tiap A / B / C punya tombol mute mini **M**. Strip yang sumbernya tidak dinyalakan di tab Sumber redup dan tidak bisa disentuh; bila strip terpilih dimatikan sumbernya, pilihan pindah ke strip aktif pertama.
- Tab Komp: tombol baru **Compressor aktif** (per strip, bawaan ON). Skala, Compressor, dan Multiband sekarang berdiri sendiri: masing-masing bisa ON/OFF walau Skala ON (urutan suara tetap Skala -> Compressor/Multiband -> Limiter). Compressor dan Multiband tetap saling menggantikan seperti sebelumnya (Mode multiband ON = multiband yang bekerja).
- Setelan dan preset lama yang Skala-nya ON dimuat dengan Compressor A OFF dan Mode multiband OFF, supaya bunyinya sama dengan sebelum v3.9. Preset baru menyimpan "compressor_on" di tiap strip.

## Baru di v3.8 (shizuku)

- Tab Sumber: sakelar **C lewat Shizuku (tanpa root)**. ON = perekam sumber C (REMOTE_SUBMIX) dijalankan lewat Shizuku dengan hak shell, bukan lewat su. OFF = cara root seperti sebelumnya.
- Syarat: aplikasi Shizuku terpasang dan sudah dinyalakan (Start lewat Wireless debugging, perlu Wi-Fi; ulangi setiap HP restart), lalu DbxComp diizinkan di dialog Shizuku (muncul saat sakelar dinyalakan atau saat START).
- Di Android 12+ perekam dijalankan dengan identitas paket com.android.shell (cara yang juga dipakai scrcpy); sebagai root tetap cara lama.
- Belum tentu diizinkan di semua HP/pabrikan. Bila ditolak, pesan "Helper Shizuku gagal: ..." ditampilkan.
- Teknis: dependensi dev.rikka.shizuku:api dan :provider 13.1.5, ShizukuProvider di manifest, android.useAndroidX=true.

## Baru di v3.7.2 (folder-preset)

- Tab Preset: tombol **Hubungkan folder** dan **Lepas folder**, plus baris status (hijau = terhubung, oranye = belum).
- Kenapa perlu: Android hanya mengizinkan aplikasi melihat file yang ditulis oleh instalasi aplikasi itu sendiri. Setelah aplikasi dihapus lalu dipasang lagi (misalnya dari repo baru), preset lama tidak terlihat, dan Simpan/Impor dengan nama yang sama membuat file "nama (1)".
- Setelah folder Preset dihubungkan lewat pemilih folder Android, semua file di folder itu terlihat, Muat membacanya, Simpan menimpa file yang sama, dan Hapus menghapusnya.
- Izin folder hilang bila aplikasi dihapus; hubungkan lagi sekali setelah pasang ulang. Aplikasi menawarkan ini otomatis saat tab Preset pertama kali dibuka.
- File "nama (1)" yang sudah terlanjur ada tidak dihapus otomatis; hapus sendiri lewat tombol Hapus bila tidak perlu.

## Baru di v3.7 (rekam-terpisah)

- **Rekam terpisah (vokal + musik):** sakelar di tab Sumber, kotak Rekam. Saat ON, satu tekan
  REK membuat dua file WAV berpasangan, mulai dan berhenti di sampel yang sama:
  `DbxComp_<waktu>_vokal.wav` (mic setelah strip A + master jalur mic) dan
  `DbxComp_<waktu>_musik.wav` (suara internal setelah master utama). Dijajarkan di editor =
  sama dengan rekaman campuran. Berlaku saat Mic + suara internal (B atau C) ON; selain itu
  tetap satu file.
- **v3.7.1:** A + C root (dan jalur mic = gabung) juga bisa direkam terpisah. Saat sakelar ON,
  jalur utama memakai dua master (vokal dan musik, setelan sama) yang dijumlah di keluaran,
  sama seperti jalur mic sendiri. Sakelar terkunci selama merekam.

## Baru di v3.6 (fader-grafik)

- **Fader baru:** sentuh di mana saja pada fader lalu geser ke samping; kenop ikut dari posisinya
  (tidak perlu tepat di kenop, tidak meloncat). Geser atas/bawah tetap menggulung halaman.
  Angka nilai tertulis di kenop, skala angka di bawah rel. Tombol **−/+** di kiri-kanan:
  ketuk = langkah terkecil (0,1 dB / 0,01 / 1 Hz), tahan = berulang dan makin cepat.
- **EQ 12 pita** (20, 40, 80, 160, 315, 630 Hz, 1,25k, 2,5k, 5k, 10k, 14k, 20 kHz): 20 Hz dan
  20 kHz sekarang pita sendiri (shelf). 40 Hz dan 14 kHz menjadi peaking. Strip **B** dan **C**
  juga punya EQ 12 pita sendiri (tab Tone, pilih strip di bilah A/B/C), di posisi yang sama:
  tepat sebelum limiter strip.
- **Tab Grafik:** monitor frekuensi, abu-biru = sebelum diolah (setelah input gain), hijau =
  sesudah master (titik rekam). Hanya bekerja saat tombol ON + START + tab Grafik terbuka.

## Cara build di GitHub (tanpa Android Studio)

1. Buat repository baru di github.com.
2. Unggah isi proyek ini ke repo:
   - **Dari komputer:** ekstrak zip, lalu seret semua isinya (termasuk folder
     `.github`) ke halaman repo -> *Add file -> Upload files*.
   - **Dari HP:** unggah `DbxComp.zip` apa adanya (*Add file -> Upload files*),
     lalu *Add file -> Create new file*, namai `.github/workflows/build.yml`,
     tempel isi file `build.yml`, dan commit. Workflow akan mengekstrak zip sendiri.
3. Buka tab **Actions**. Build jalan otomatis setiap ada commit
   (atau klik *Run workflow*). Butuh sekitar 5-10 menit.
4. Setelah hijau, buka run-nya -> bagian **Artifacts** -> unduh `DbxComp-debug-apk`
   -> ekstrak -> pasang `app-debug.apk` di HP (izinkan "install dari sumber tidak dikenal").

## Catatan pemakaian

- Pakai **headphone** atau **audio interface USB**. Mic HP + speaker HP = feedback.
- Pilih perangkat input/output di dalam aplikasi. Untuk latensi terendah: interface USB
  atau headphone berkabel. Bluetooth biasanya 100 ms lebih.
- Aplikasi harus tetap di layar depan; Android membatasi mic di latar belakang,
  jadi audio berhenti otomatis saat aplikasi ditinggal.
- Mode input mic memakai `Unprocessed` supaya AGC/noise suppression bawaan HP mati.
- Limiter tanpa lookahead: puncak sangat cepat dipotong keras di ceiling sebagai
  pengaman, jadi bukan brickwall transparan setara hardware.

## Tata letak

- **Bilah atas tetap** (tidak ikut tergulung): meter IN / GR / OUT, START, REKAM, dan BYP
  (bypass semua efek). Di bawahnya tab: **Sumber**, **Mic**, **Kompresor**, **Reverb**, **Preset**.
- Kontrol dikelompokkan dalam kotak berbingkai. Tombol **i** membuka/menutup teks panduan
  untuk kelompok atau kontrol itu.
- Tombol ON/OFF: ON menyala hijau, OFF redup. BYP memakai oranye karena artinya efek dimatikan.

## Preset dan rekam

- **Preset** disimpan sebagai file JSON di `Documents/DbxComp/Preset` (Android 10+). Isinya
  memakai nama parameter (bukan urutan angka), plus catatan, versi aplikasi, dan model HP.
  Tombol: *Muat*, *Simpan*, *Hapus*, *Bagikan* (kirim file lewat aplikasi lain), *Impor*.
  **Netral (bawaan)** = semua efek mati dan semua gain 0 dB, dipakai sebagai pembanding.
  Preset lama dari versi sebelumnya dipindahkan otomatis ke file saat pertama dibuka.
- Android hanya mengizinkan aplikasi melihat file yang dibuatnya sendiri. Kalau aplikasi dipasang
  ulang, file lama tetap ada di folder tetapi tidak muncul di daftar; pakai *Impor* untuk
  memasukkannya lagi.
- **Rekam:** tekan START, lalu *● REK*. Yang direkam adalah hasil akhir setelah compressor +
  limiter, format WAV 16-bit, di **Music/DbxComp** (Android 10+). Android 9 ke bawah: folder
  milik aplikasi (`Android/data/com.example.dbxcomp.v3/files/...`).
- Setiap rekaman otomatis dibuatkan **file info** dengan nama sama di
  `Documents/DbxComp/Rekaman/<nama>.json`: setelan saat merekam, perangkat input/output,
  mono/stereo, sample rate, dan statistik tiap kanal (puncak, RMS, RMS 100 ms terendah dan
  persentil ke-10 sebagai perkiraan desis). Untuk menakar mic/preamp, rekam **mono dengan
  Rekam A/B**: kanal kiri = suara asli (setelah input gain), kanan = hasil olahan.
  Input stereo memakai mode Camcorder yang pada sebagian HP bisa menambah pengolahan bawaan.

## Logo

Logo: kurva transfer compressor (garis redup = 1:1, garis terang = setelah ditekan)
dengan titik LED hijau di lutut kurva. Ikon adaptif + versi monokrom (tema ikon Android 13+)
ada di `app/src/main/res`; PNG untuk Android 7.0-7.1 ada di folder `mipmap-*`.
Ikon notifikasi layanan tangkap suara internal: `drawable/ic_stat_dbxcomp.xml`.

## Compressor multiband + Auto (vokal nyanyi, A Mic)

Tab **Kompresor** -> kotak *Multiband + Auto*. Hanya untuk strip A (mic vokal, 1 channel);
strip B/C tetap memakai compressor dBFS biasa.

- **Mode multiband OFF** = compressor dBFS lama (tidak berubah). **ON** = 3 pita: rendah (< crossover
  rendah, 200 Hz), tengah, tinggi (> crossover tinggi, 4,5 kHz; bertindak seperti de-esser).
  Pindah mode dihaluskan 15 ms (tanpa klik), jadi enak untuk A/B langsung sambil bernyanyi.
- Slider **Ratio / Attack / Release / Knee** di atas dipakai sebagai dasar. Pita rendah dibuat
  lebih lembut dan lambat, pita tinggi lebih tegas dan cepat.
- **Auto ON**: threshold tiap pita mengikuti level rata-rata suara (hanya dihitung saat ada suara di
  atas *Noise floor*), dan makeup otomatis menarik hasil ke *Target level* (bawaan -18 dBFS RMS,
  maksimum +18 dB / -6 dB). Saat diam, adaptasi dibekukan: desis tidak ikut naik terus. Slider
  *Makeup gain* tetap berlaku sebagai trim tambahan. **Auto OFF**: threshold manual dari slider Threshold.
- Catatan: saat jeda panjang di antara frasa, gain makeup terakhir dipertahankan. Aktifkan
  *Mode dinamis (gate)* di tab Mic bila desis di sela frasa terdengar.
- Parameter baru ada di preset (`compressor_vokal`); preset lama tetap terbaca.

Tes DSP di komputer (tanpa Android): lihat `tools/dsp_test/README.txt`.

## v3.4-skala: sambungan tab A Mic - Komp (harmonis, solid, jujur)

Isi tiap sub (Skala, Compressor, Multiband+Auto, Limiter) tidak diubah; yang dirapikan
sambungannya.

- **Urutan layar = urutan mesin:** Skala -> Compressor/Multiband -> (Reverb) -> EQ vokal -> Limiter.
  Kotak Skala sekarang paling atas di tab Komp.
- **Multiband tidak lupa:** saat Skala ON, multiband dijeda (bukan dimatikan); hasil belajar
  Auto disimpan. Dulu setelah Skala OFF level multiband ~16 dB lebih pelan sampai selesai
  belajar ulang; sekarang langsung kembali (uji: selisih 0.3 dB).
- **Limiter = penjaga terakhir:** EQ vokal 10 pita dipindah tepat sebelum Limiter strip
  (dulu sesudahnya). Warna suara sama; angkatan EQ kini dijaga ceiling strip.
- **Meter jujur:** IN membaca suara yang masuk ke Skala (patokan Titik poros); GR = redaman
  Skala + compressor/multiband + limiter; tulisan "Kerja skala" menampilkan berapa dB
  suara sedang diangkat/diredam.

Uji sambungan: `tools/dsp_test/test_link.cpp`.

### v3.4.1-skala
- Saat Skala ON, kotak Compressor dan Multiband+Auto diberi tanda kuning "⏸ Istirahat/Dijeda:
  digantikan Skala vokal" dan diredupkan, supaya jelas kenapa slider-nya tidak berpengaruh.
  Slider tetap bisa digeser dan tersimpan.

## v3.5-skala: jalur selalu hidup (satpam ROOT berakal, mic berbantalan)

- **Satpam ROOT berakal** (`RootCaptureMain.kt`): dulu penangkap suara internal dicabut-colok
  setiap hening 0,4 detik (termasuk jeda dialog YouTube). Sekarang aplikasi mengirim tanda
  kejadian pemutar dari Android (`AudioPlaybackCallback`) ke helper lewat stdin. Selama pemutar
  berjalan, hening apa pun sah: tidak ada cabut-colok. Hanya sesaat setelah kejadian (play,
  pause, ganti video) satpam waspada; kalau hening terus 300 ms, ia sambung ulang (maks 2 kali).
  Jaring pengaman: hening 15 detik. Tanpa tanda dari aplikasi -> aturan lama.
- **Kabel tidak pernah putus:** saat ganti perekam atau perekam kosong, helper tetap mengirim
  hening sesuai waktu nyata.
- **Pengawas adil:** hanya bertindak bila helper tertahan saat membaca, bukan saat aplikasi
  lambat menerima di latar belakang.
- **Tidak pernah menyerah:** gagal -> coba lagi makin pelan (maks 2 detik), sambil kirim hening.
- **Mic berbantalan** (`audio_engine.cpp`, `pullMic`): semua sampel mic yang siap ditampung lalu
  diambil dengan bantalan 1 burst yang tumbuh sendiri (maks ~20 ms) bila masih kekurangan.

### v3.5.1-skala
- Perbaikan: A Mic tidak berbunyi di v3.5. Bantalan mic kini mengambil suara per potongan
  seukuran blok (seperti cara lama yang terbukti jalan), bukan sekaligus dalam jumlah besar;
  batas pembuangan latensi dilonggarkan (min ~100 ms).

## 3.5.2-isolation (non-root)

This build adds an experimental non-root playback-isolation mode for Android 10+ internal capture.
`AudioPlaybackCapture` copies playback audio; it does not mute the original playback. The new mode
therefore opens the DbxComp output with `USAGE_VOICE_COMMUNICATION` and temporarily sets
`STREAM_MUSIC` to zero while internal capture is active. The previous media volume is restored on STOP.
This is intended for devices such as Samsung Android 12 where the original YouTube playback and the
processed copy were both audible. It is optional and can be disabled in the Sources tab.
