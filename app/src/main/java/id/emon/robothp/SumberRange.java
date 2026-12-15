package id.emon.robothp;

import android.media.MediaDataSource;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import java.util.TreeMap;

// Sumber streaming pola Alfia (ytworker.py di base.apk): lagu diunduh
// DI DEPAN di utas latar, bunyi mulai sesudah byte pertama ada, unduhan
// lanjut terus dengan coba ulang, jadi gangguan jaringan sesaat terserap
// buffer dan bunyi tidak berhenti di tengah lagu.
//
// Sejarah akar masalah:
// - v0.8-v0.10: MediaExtractor mengambil URL googlevideo sendiri dengan
//   GET polos tanpa header Range, ditolak HTTP 403.
// - v0.11-v0.16: readAt() sinkron di utas decode, cache cuma SATU
//   potongan 256 KB, tanpa unduh-di-depan. Sekali ambil potongan lambat,
//   utas decode berhenti, bunyi tersendat/berhenti di tengah lagu
//   walau jaringan stabil (keluhan Emon 15 Des 2026 07.37, Alfia lancar
//   karena unduh-ke-file progresif di latar).
// Sekarang: utas latar mengunduh berurutan potongan Range kecil
// (terbukti dijawab 206) ke cache memori, readAt() melayani dari cache
// dan hanya menunggu bila unduhan belum sampai posisi itu. 403 ->
// potongan dikecilkan separuh sampai 32 KB. Galat jaringan dicoba ulang
// sampai 5x per potongan dengan jeda naik, seperti Alfia (3x + sleep 1).
// MediaDataSource ada sejak Android 6 (API 23), aman di Vivo Android 8.1.
public class SumberRange extends MediaDataSource {
    private final String url;
    private final String ua;
    private volatile long panjang;
    private int potongan = 262144; // 256 KB
    private volatile boolean tutup = false;

    // Cache potongan: posisi awal -> isi. Diakses dengan kunci.
    private final Object kunci = new Object();
    private final TreeMap<Long, byte[]> cache = new TreeMap<Long, byte[]>();
    private volatile long byteTerunduh = 0;   // unduhan berurutan sampai sini
    private volatile boolean unduhSelesai = false;
    private volatile String galatUnduh = "";
    private volatile HttpURLConnection koneksiAktif = null;
    private Thread utasUnduh;

    public SumberRange(String url, String ua, long panjang) {
        this(url, ua, panjang, 262144);
    }

    // potonganAwal dari probe bertingkat YouTube.bisaDiputar, ukuran yang
    // terbukti lolos di HP ini, bukan selalu 256 KB.
    public SumberRange(String url, String ua, long panjang, int potonganAwal) {
        this.url = url;
        this.ua = ua;
        this.panjang = panjang;
        if (potonganAwal >= 32768 && potonganAwal <= 262144)
            this.potongan = potonganAwal;
        // Unduh-di-depan mulai sekarang, sebelum extractor membaca,
        // supaya buffer sudah jauh di depan saat bunyi mulai.
        utasUnduh = new Thread(new Runnable() { public void run() { unduhDiDepan(); } });
        utasUnduh.setDaemon(true);
        utasUnduh.start();
    }

    public long byteTerunduh() { return byteTerunduh; }
    public boolean unduhSelesai() { return unduhSelesai; }
    public String galatUnduh() { return galatUnduh; }
    public long panjangTotal() { return panjang; }

    // Unduh berurutan dari awal sampai habis. Lagu biasa cuma beberapa MB,
    // jadi buffer cepat penuh dan sisa lagu murni dari memori.
    private void unduhDiDepan() {
        long posisi = 0;
        try {
            while (!tutup && (panjang <= 0 || posisi < panjang)) {
                byte[] isi = ambilPotonganDenganUlang(posisi);
                if (isi == null || isi.length == 0) break; // EOF
                synchronized (kunci) {
                    cache.put(posisi, isi);
                    posisi += isi.length;
                    byteTerunduh = posisi;
                    buangCacheLama(posisi);
                    kunci.notifyAll();
                }
                if (isi.length < potongan && panjang > 0 && posisi >= panjang) break;
            }
        } catch (Throwable e) {
            galatUnduh = String.valueOf(e.getMessage());
        } finally {
            unduhSelesai = true;
            synchronized (kunci) { kunci.notifyAll(); }
        }
    }

    // Lagu panjang: buang potongan jauh di belakang posisi unduhan supaya
    // memori HP 2 GB tidak penuh. Potongan pertama (ftyp/moov) disimpan,
    // extractor bisa melompat balik ke sana.
    private void buangCacheLama(long posisiUnduh) {
        if (panjang > 0 && panjang <= 64L * 1024 * 1024) return; // lagu biasa: simpan semua
        long batas = posisiUnduh - 4L * 1024 * 1024;
        if (batas <= 0) return;
        java.util.Iterator<Map.Entry<Long, byte[]>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, byte[]> en = it.next();
            if (en.getKey() > 0 && en.getKey() + en.getValue().length < batas)
                it.remove();
        }
    }

    @Override
    public int readAt(long posisi, byte[] buffer, int offset, int ukuran)
            throws IOException {
        if (tutup) throw new IOException("Sumber streaming sudah ditutup.");
        if (ukuran == 0) return 0;
        if (panjang > 0 && posisi >= panjang) return -1;
        long batasTunggu = System.currentTimeMillis() + 30000;
        synchronized (kunci) {
            while (!tutup) {
                Map.Entry<Long, byte[]> en = cache.floorEntry(posisi);
                if (en != null && posisi < en.getKey() + en.getValue().length) {
                    int dari = (int) (posisi - en.getKey());
                    int n = Math.min(ukuran, en.getValue().length - dari);
                    System.arraycopy(en.getValue(), dari, buffer, offset, n);
                    return n;
                }
                if (unduhSelesai) {
                    if (posisi >= byteTerunduh) {
                        if (!galatUnduh.isEmpty())
                            throw new IOException("Unduhan lagu berhenti di "
                                    + (byteTerunduh / 1024) + " KB: " + galatUnduh);
                        return -1;
                    }
                    // Posisi di celah cache yang sudah dibuang (lagu sangat
                    // panjang): ambil langsung di bawah, di luar kunci.
                    break;
                }
                long sisa = batasTunggu - System.currentTimeMillis();
                if (sisa <= 0) break;
                try { kunci.wait(Math.min(sisa, 1000)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
        if (tutup) throw new IOException("Sumber streaming sudah ditutup.");
        // Cadangan: unduhan latar belum sampai / sudah selesai tapi posisi
        // ini belum ada. Ambil potongan ini langsung (tetap Range kecil).
        byte[] isi = ambilPotonganDenganUlang(posisi);
        if (isi == null || isi.length == 0) return -1;
        synchronized (kunci) {
            cache.put(posisi, isi);
            kunci.notifyAll();
        }
        int n = Math.min(ukuran, isi.length);
        System.arraycopy(isi, 0, buffer, offset, n);
        return n;
    }

    // Ambil satu potongan mulai di posisi, pakai Range. 403 -> kecilkan
    // potongan separuh lalu coba lagi, sampai 32 KB. Galat jaringan/5xx
    // dicoba ulang sampai 5x jeda naik (Alfia: 3x + sleep 1 detik),
    // bukan langsung mematikan lagu.
    private byte[] ambilPotonganDenganUlang(long posisi) throws IOException {
        IOException galatTerakhir = null;
        for (int coba = 0; coba < 5 && !tutup; coba++) {
            try {
                return ambilPotongan(posisi);
            } catch (IOException e) {
                galatTerakhir = e;
                String m = String.valueOf(e.getMessage());
                if (m.contains("HTTP 4") && !m.contains("HTTP 403")
                        && !m.contains("HTTP 408") && !m.contains("HTTP 429"))
                    throw e; // 4xx lain: percuma diulang
                try { Thread.sleep(500L * (coba + 1)); }
                catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            }
        }
        if (galatTerakhir != null) throw galatTerakhir;
        throw new IOException("Sumber streaming sudah ditutup.");
    }

    private byte[] ambilPotongan(long posisi) throws IOException {
        while (true) {
            long akhir = posisi + potongan - 1;
            if (panjang > 0) akhir = Math.min(akhir, panjang - 1);
            HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
            koneksiAktif = con;
            try {
                con.setConnectTimeout(10000);
                con.setReadTimeout(20000);
                con.setRequestProperty("User-Agent", ua);
                con.setRequestProperty("Range", "bytes=" + posisi + "-" + akhir);
                int kode = con.getResponseCode();
                if (kode == 403 && potongan > 32768) {
                    potongan /= 2;
                    continue;
                }
                if (kode == 416) return new byte[0]; // posisi lewat akhir file
                if (kode < 200 || kode >= 300)
                    throw new IOException("Streaming audio HTTP " + kode
                            + " (potongan " + (potongan / 1024) + " KB di posisi "
                            + posisi + ")");
                // Ukuran total dari Content-Range: bytes awal-akhir/total.
                String cr = con.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try {
                        long total = Long.parseLong(
                                cr.substring(cr.indexOf('/') + 1).trim());
                        if (total > 0) panjang = total;
                    } catch (Exception ignored) {}
                }
                InputStream in = con.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                int n;
                // Kalau server menjawab 200 (kirim utuh dari awal padahal
                // kita minta potongan di tengah), buang byte sebelum posisi.
                long lewati = (kode == 200 && posisi > 0) ? posisi : 0;
                while ((n = in.read(buf)) > 0) {
                    if (lewati > 0) {
                        if (n <= lewati) { lewati -= n; continue; }
                        bos.write(buf, (int) lewati, n - (int) lewati);
                        lewati = 0;
                    } else {
                        bos.write(buf, 0, n);
                    }
                    if (bos.size() >= potongan) break;
                }
                in.close();
                byte[] isi = bos.toByteArray();
                if (isi.length == 0 && panjang <= 0) panjang = posisi;
                return isi;
            } finally {
                koneksiAktif = null;
                con.disconnect();
            }
        }
    }

    @Override
    public long getSize() {
        return panjang > 0 ? panjang : -1;
    }

    @Override
    public void close() {
        tutup = true;
        synchronized (kunci) { kunci.notifyAll(); }
        HttpURLConnection con = koneksiAktif;
        if (con != null) try { con.disconnect(); } catch (Throwable ignored) {}
        if (utasUnduh != null) utasUnduh.interrupt();
    }
}
