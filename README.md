# Robot HP Emon

Satu aplikasi Android bisa menjalankan beberapa robot musik TeamTalk langsung
dari HP, tanpa server. Tampilannya ramah TalkBack, pengaturan lengkap per
robot, impor dokumen `.tt` / `.json`, tambah robot baru, semua Android
(arm64-v8a, armeabi-v7a, x86_64, x86, Android 6.0 ke atas).

## Cara kerja v0.4 (pola dari contoh aplikasi Alfia yang dibongkar)

- Layar utama daftar server seperti Alfia/Parekoy: ketuk dua kali nama
  server (misalnya Istana Immortal, alamatnya sudah terisi) untuk
  menghubungkan robotnya, ketuk dua kali lagi untuk memutus sambungan.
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
  kegagalan terakhir di layar utama. Laporan tidak berisi kata sandi.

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
