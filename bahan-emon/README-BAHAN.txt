BAHAN ROBOT HP EMON - binary Android semua ABI
Dibuat: 2026-12-14 22:58 WIB
Target: Android API 23+ (Android 6.0+), 4 ABI: arm64-v8a, armeabi-v7a, x86_64, x86.
HP utama Emon: Vivo Y91C, Android 8.1 (API 27), arm64-v8a.

ISI
---
arm64-v8a/python    launcher Python (ELF aarch64, interpreter /system/bin/linker64)
arm64-v8a/qjs       QuickJS-ng 0.18.0 (ELF aarch64)
armeabi-v7a/python  launcher Python (ELF 32-bit ARM EABI5, /system/bin/linker)
armeabi-v7a/qjs     QuickJS-ng 0.18.0 (ELF 32-bit ARM EABI5)
x86_64/python       launcher Python (ELF x86-64, /system/bin/linker64)
x86_64/qjs          QuickJS-ng 0.18.0 (ELF x86-64)
x86/python          launcher Python (ELF Intel 80386, /system/bin/linker)
x86/qjs             QuickJS-ng 0.18.0 (ELF Intel 80386)
cacert.pem          bundle CA Mozilla dari curl.se (113 sertifikat)
README-BAHAN.txt    file ini

Catatan: ytworker.py (kalau ada di folder ini) bukan bagian tugas binary ini
dan tidak dicantumkan hash-nya di sini.

1) python (launcher)
--------------------
Source C kecil ditulis sendiri untuk proyek ini:

    extern int Py_BytesMain(int argc, char **argv);
    int main(int argc, char **argv) { return Py_BytesMain(argc, argv); }

Semua ABI DT_NEEDED = libpython3.11.so, untuk Python Chaquopy 3.11.17-0
(satu-satunya pilihan yang mendukung 32-bit + 64-bit sekaligus, sesuai
keputusan terakhir; BUKAN libpython3.14.so python.org dan BUKAN 3.13).
DT_NEEDED lain: libdl.so, libc.so (bawaan Android).
RPATH (DT_RPATH, bukan RUNPATH): $ORIGIN:$ORIGIN/../python/lib
Artinya aplikasi harus menaruh (atau symlink) libpython3.11.so beserta
dependensinya (mis. libssl_python.so, libcrypto_python.so, libsqlite3_python.so
dan kawan-kawannya dari Chaquopy, sesuai ABI) di folder:
    <bahan>/python/lib/
kalau launcher ditaruh di <bahan>/<abi>/python, atau di folder yang sama
dengan launcher ($ORIGIN). Stub libpython3.11.so hanya dipakai saat linking
di komputer build dan TIDAK ikut dikirim.

Runtime yang harus disiapkan aplikasi (env):
- PYTHONHOME: folder prefix Python Chaquopy yang berisi stdlib
  (lib/python3.11/ dan/atau python311.zip, sesuaikan layout Chaquopy yang
  benar-benar dipakai; launcher ini tidak menebak-nebak).
- PYTHONPATH: folder modul tambahan (yt-dlp, dll) kalau tidak di stdlib.
- LD_LIBRARY_PATH: <bahan>/python/lib (cadangan di samping RPATH, penting
  untuk dependensi turunan libpython).
- SSL_CERT_FILE: path ke cacert.pem ini.
- HOME dan TMPDIR: folder tulis milik aplikasi.
- PYTHONDONTWRITEBYTECODE=1 disarankan kalau folder bahan read-only.
- argv[0] diteruskan apa adanya ke Py_BytesMain.

2) qjs (QuickJS-ng)
-------------------
Versi: QuickJS-ng 0.18.0 (rilis stabil terbaru saat build, 2026-12-14).
Sumber resmi: https://github.com/quickjs-ng/quickjs/releases/tag/v0.18.0
Tarball: https://github.com/quickjs-ng/quickjs/archive/refs/tags/v0.18.0.tar.gz
SHA256 tarball: 28bcd89aa3683fd2a946537e5ce3f11cc46b5cbf3383c7561aaef3df5ff9f1dd
Lisensi: MIT (Copyright Fabrice Bellard, Charlie Gordon, Ben Noordhuis,
Saul Ibarra Corretge - teks lengkap di file LICENSE repo QuickJS-ng).
DT_NEEDED: libm.so, libdl.so, libc.so (semua bawaan Android, tidak ada
dependensi eksternal). PIE, stripped, --export-dynamic (sesuai build
upstream, supaya modul native bisa dimuat).
Pemakaian untuk yt-dlp: --js-runtimes quickjs:<path-ke>/qjs
Uji asap: source yang sama di-build untuk host dan lolos
  qjs --help  ("QuickJS-ng version 0.18.0")
  qjs -e 'console.log(1+2)'  -> 3
Binary Android-nya sendiri belum diuji di HP fisik; wajib tes di Vivo Y91C.

3) cacert.pem
-------------
Sumber: https://curl.se/ca/cacert.pem
Data sertifikat Mozilla per Thu Dec 3 04:12:02 2026 GMT, 113 sertifikat,
dibuat mk-ca-bundle.pl 1.35. Header file mencantumkan SHA256 internal
6d177e33ab54b338edfee24dc3868585833636716a320a725137ab4a15927292
(itu hash daftar sertifikat di header, bukan hash file; hash file ada di bawah).
Lisensi: data CA Mozilla (MPL-2.0 untuk certdata.txt Mozilla); bundle ini
didistribusikan curl project untuk dipakai bebas sebagai trust store.
Pemakaian: SSL_CERT_FILE=<path>/cacert.pem (Python ssl / yt-dlp).

TOOLCHAIN
---------
Android NDK r27c (27.2.12479018), clang 18.0.3, dari
https://dl.google.com/android/repository/android-ndk-r27c-linux.zip
SHA256 zip NDK: 59c2f6dc96743b5daf5d1626684640b20a6bd2b1d85b13156b90333741bad5cc
Target clang per ABI (API 23):
  arm64-v8a    aarch64-linux-android23-clang
  armeabi-v7a  armv7a-linux-androideabi23-clang
  x86_64       x86_64-linux-android23-clang
  x86          i686-linux-android23-clang
Flag: -O2, -fPIE -pie, -Wl,-z,relro -Wl,-z,now, lalu llvm-strip.
.note.android.ident di semua binary = API 23 (0x17), NDK r27c.
Tidak ada binary yang diambil dari APK Alfia/Parekoy atau APK lain.

UKURAN + SHA256
---------------
arm64-v8a/python    4008 byte
  69131c19b8c316e20e572227537609144f53907c9bb592f382e2f4b264bf5ec4
arm64-v8a/qjs       1204664 byte
  4f2b44156b7c39fefe6c8fe34eaea8af8b396de5319250655e62df47e8c79370
armeabi-v7a/python  2668 byte
  13221c23fcfe19f4698bb73ee5ab62890e0418f14ac2222849fbc6a3eff003b2
armeabi-v7a/qjs     1168428 byte
  417b3b4d1d027019afab7432c45d5a3f09ce58be7cc49744c8ef867e74bc1207
x86_64/python       3896 byte
  99024e763b1aef39ebdd798315423ac9ee685990dc9bc31e3299f35c5918928d
x86_64/qjs          1281936 byte
  8453615b6118635bfe8a64e38e223b92989bac408d14f502aa6aa1d704f74a61
x86/python          2972 byte
  2f19477fea35b342ab9f6de24dc4ad9a52f71906bc50dff27fc92283fa363391
x86/qjs             1284340 byte
  d9ebfcb2ef56c26a2047891a9d0ee836fb6459b72c4f5c00dd7c333524de49c8
cacert.pem          189475 byte
  e356a5219f234da64b8589947e3a6f1ed9fc0906358c8d354d804bf3c0ff2f12

CATATAN PENTING ANDROID
-----------------------
- File executable harus chmod 755 setelah unzip di HP.
- Android 10+ (targetSdk 29+): aplikasi tidak boleh mengeksekusi file dari
  folder tulis (W^X). Aplikasi harus menaruh binary ini di nativeLibraryDir
  (extractNativeLibs) atau memakai targetSdk lama, sesuai desain aplikasi.
  Di Android 8.1 Emon ini tidak jadi masalah.
- Pilih folder ABI sesuai Build.SUPPORTED_ABIS[0] di HP pengguna.
