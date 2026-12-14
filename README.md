# Robot HP Emon

Satu aplikasi Android bisa menjalankan beberapa robot musik TeamTalk langsung
dari HP, tanpa server. Tampilannya ramah TalkBack, pengaturan lengkap per
robot, impor dokumen `.tt` / `.json`, tambah robot baru, semua Android
(arm64-v8a, armeabi-v7a, x86_64, x86, Android 6.0 ke atas).

## Cara kerja bahan otomatis

APK sekitar 5 MB lengkap: mesin robot, yt-dlp, QuickJS, worker, dan
sertifikat CA bawaan aplikasi. Izin penyimpanan/notifikasi diminta otomatis
begitu aplikasi dibuka, lalu SDK TeamTalk + Python diunduh otomatis,
kemajuannya tampil tiap 1 persen (dengan MB) di layar dan notifikasi,
dan unduhan bisa dilanjutkan kalau jaringan putus.

Daftar server di layar utama seperti Alfia/Parekoy: ketuk dua kali nama
server (misalnya Istana Immortal, alamatnya sudah terisi) untuk
menghubungkan robotnya, ketuk dua kali lagi untuk memutus sambungan.
Keadaan tiap server (terputus/menyambung/terhubung) tampil di daftar.

- SDK TeamTalk Android resmi dari BearWare (bearware.dk)
- yt-dlp resmi dari GitHub yt-dlp
- Python 3.11 Chaquopy dari Maven Central (sesuai arsitektur HP)
- Bahan buatan kita dari GitHub ini: launcher Python, QuickJS (qjs),
  worker yt-dlp, sertifikat CA

Daftar bahan ada di `bahan.json`, semua file dicek SHA-256 sebelum dipasang.

## Perintah robot (pesan pribadi ke robot)

- `h` bantuan
- `p judul lagu atau link` cari dan putar
- `pp judul` putar sekarang juga
- `q` antrean
- `s` berhenti, `x` jeda/lanjut, `n` berikutnya
- `v 120` volume 0-200
- `cari judul` hasil pencarian bernomor

## Build

`./build.sh` (JDK 17 + Android SDK build-tools 33). Bahan zip:
`bahan-emon.zip` berisi launcher + qjs 4 ABI, `ytworker.py`, `cacert.pem`.

## Lisensi bahan

QuickJS-ng MIT, cacert Mozilla, Apache Commons Compress/XZ Apache-2.0,
Chaquopy Apache-2.0, yt-dlp Unlicense, Python PSF. SDK TeamTalk milik
BearWare, diunduh dari server resminya, tidak disalin ke repo ini.
