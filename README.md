# Robot HP Emon

Satu aplikasi Android bisa menjalankan beberapa robot musik TeamTalk langsung
dari HP, tanpa server. Tampilannya ramah TalkBack, pengaturan lengkap per
robot, impor dokumen `.tt` / `.json`, tambah robot baru, semua Android
(arm64-v8a, armeabi-v7a, x86_64, x86, Android 6.0 ke atas).

## Cara kerja (pola dari contoh aplikasi Alfia yang dibongkar)

- **v0.10**: manifest pembaruan/bahan diambil lewat API GitHub
  (cache 60 detik), bukan raw.githubusercontent (cache 300 detik di edge
  CDN; penanda `?t=` tidak menembusnya, terbukti di Vivo Emon 15 Des 2026
  pembaruan baru terlihat ~5 menit sesudah rilis). Aplikasi juga mengecek
  ulang sendiri tiap 70 detik sampai 4 kali bila belum ada pembaruan.

- **Pembaruan otomatis saat aplikasi dibuka**: aplikasi mengecek `bahan.json`
  di GitHub ini, kalau ada versi lebih baru APK-nya diunduh otomatis
  (kemajuan persen tampil dan dibacakan, SHA-256 dicek), lalu pop up
  **Pasang pembaruan** tampil. Android mewajibkan ketuk Pasang sekali.
  Bisa dimatikan di pengaturan umum, ada juga tombol
  **Cek pembaruan aplikasi sekarang** di atas.
- Tombol **Salin kegagalan terakhir** dan **Lihat kegagalan terakhir** ada
  di paling atas layar utama, tepat di bawah status. Selalu bisa menyalin
  laporan diagnostik walau belum ada kegagalan tercatat.
- Kegagalan connect/login dicatat dan pop up kegagalannya tampil
  (sekali per sesi nyala robot), tidak diam-diam mencoba lagi.

- Layar utama daftar server seperti Alfia/Parekoy: ketuk dua kali nama
  server untuk menghubungkan robotnya, ketuk dua kali lagi untuk memutus
  sambungan. Tidak ada server bawaan: daftar mulai kosong, robot ditambah
  lewat impor dokumen `.tt`/`.json` atau tombol Tambah robot baru (v0.9;
  profil bawaan kosong lama dibuang otomatis saat aplikasi dibuka).
- Izin penyimpanan/notifikasi diminta otomatis begitu aplikasi dibuka,
  lalu bahan diunduh otomatis tanpa klik manual.
- Mesin YouTube Java murni bawaan aplikasi, TANPA Python/yt-dlp besar:
  cari lewat InnerTube, ambil URL audio langsung, decoder HP memutarnya,
  suara dikirim ke channel pakai InsertAudioBlock.
- Yang diunduh otomatis cuma `libTeamTalk5-jni.so` sesuai arsitektur HP
  (zip belasan MB dari GitHub ini), BUKAN SDK 137 MB utuh yang dulu gagal
  dibongkar. Daftar bahan ada di `bahan.json`, SHA-256 dicek, unduhan bisa
  resume kalau putus, jalan di foreground service + wake lock.
- Kemajuan unduhan tampil tiap 1 persen lengkap MB-nya di status dan
  notifikasi, dibacakan TalkBack tiap 5 persen.
- **Kalau gagal, pop up kegagalan tampil** berisi sebab persisnya (tahap
  apa, HTTP berapa, HP apa, ruang kosong, log terakhir) dengan tombol
  **Salin kegagalan** dan **Coba lagi**. Ada juga tombol Salin/Lihat
  kegagalan terakhir di paling atas layar utama. Laporan tidak berisi kata sandi.

## Perintah robot (pesan pribadi ke robot)

- `h` bantuan
- `p judul lagu atau link` cari dan putar
- `pp judul` putar sekarang juga
- `q` antrean
- `s` berhenti, `x` jeda/lanjut, `n` berikutnya
- `v 120` volume 0-200
- `cari judul` hasil pencarian bernomor

## Build

`./build.sh` (JDK 17 + Android SDK build-tools 33).

## Lisensi bahan

SDK TeamTalk milik BearWare. Mesin YouTube memakai API InnerTube YouTube.

- **0.16 kode 17**: akar blok suara ditolak SDK terbukti dari
  TeamTalk.h — `enableVoiceTransmission(true)` lama menyalakan
  CLIENT_TX_VOICE sehingga `insertAudioBlock` pasti gagal. Sekarang
  dimatikan eksplisit, blok pola Alfia (nStreamID sesi 1..250,
  uSampleIndex 0, uStreamTypes 0, akhiri blok kosong), flags SDK
  dicatat, peminta dikabari "Memutar: <judul>".
