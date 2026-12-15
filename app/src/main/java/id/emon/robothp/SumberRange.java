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
// Akar berhenti di tengah yang terbukti dari log Emon 15 Des 2026
// 07.33-07.47: tiga lagu berturut-turut berhenti di isi lagu detik
// ke-70,6 persis (frame sama 3.389.760 di 48 kHz) padahal durasinya
// 229-264 detik, buffer unduhan mandek di 448 KB, dan log menulis
// "Lagu selesai". Artinya unduhan latar mati diam-diam di sekitar
// 448 KB, lagu main dari buffer sampai habis, lalu extractor mengira
// file habis (readAt mengembalikan -1 / melempar galat yang ditelan
// MediaExtractor jadi akhir file), tanpa keterangan kesalahan sama
// sekali. Bukan lock/timer: tidak ada timer pemotong di kode, robot
// tetap terhubung dan aplikasi tetap jalan sesudah lagu berhenti.
//
// Perbaikan kode 19:
// - Unduhan yang mati TIDAK diam: sebabnya dicatat ke log, URL lagu
//   disegarkan (ambilStream lagi, pola yt-dlp Alfia yang mengekstrak
//   ulang saat URL ditolak) dan unduhan dilanjut dari posisi terakhir,
//   sampai 10x pulih. Potongan dikecilkan maksimal 64 KB.
// - readAt tidak mengira file habis selama unduhan belum lengkap:
//   menunggu pemulihan sampai 90 detik, dan galat terakhir disimpan
//   untuk keterangan berhenti di tengah di RobotEngine.
// - Kemajuan unduhan dicatat tiap 512 KB dan saat lengkap/mati,
//   supaya laporan berikutnya membuktikan sendiri di mana matinya.
public class SumberRange extends MediaDataSource {
    public interface Kabar { void log(String s); }

    private volatile String url;
    private volatile String ua;
    private final String videoId;
    private final Kabar kabar;
    private volatile long panjang;
    private int potongan = 65536; // 64 KB, jangan besar-besar (403 googlevideo)
    private volatile boolean tutup = false;

    // Cache potongan: posisi awal -> isi. Diakses dengan kunci.
    private final Object kunci = new Object();
    private final TreeMap<Long, byte[]> cache = new TreeMap<Long, byte[]>();
    private volatile long byteTerunduh = 0;   // unduhan berurutan sampai sini
    private volatile boolean unduhSelesai = false;
    private volatile String galatUnduh = "";
    private volatile int segarUrl = 0;
    private volatile HttpURLConnection koneksiAktif = null;
    private Thread utasUnduh;
    // Mode HLS: segmen audio berurutan, ditempel jadi satu aliran byte.
    // Ini jalur utama sejak kode 20: URL adaptive IOS/ANDROID hanya
    // melayani ~70 detik pertama lalu 403 (448 KB itag 139, laporan
    // Emon 15 Des 2026 07.57, terbukti reproduksi), segmen HLS
    // VISIONOS dijawab sampai segmen terakhir.
    private volatile java.util.List<String> segmen;
    private volatile int segmenSelesai = 0;

    public SumberRange(YouTube.Stream stream, Kabar kabar) {
        this.url = stream.url;
        this.ua = stream.ua;
        this.videoId = stream.videoId;
        this.kabar = kabar;
        this.panjang = stream.panjang;
        this.segmen = stream.segmen;
        if (stream.potongan >= 32768 && stream.potongan < this.potongan)
            this.potongan = stream.potongan;
        // Unduh-di-depan mulai sekarang, sebelum extractor membaca,
        // supaya buffer sudah jauh di depan saat bunyi mulai.
        utasUnduh = new Thread(new Runnable() { public void run() {
            if (segmen != null) unduhSegmen(); else unduhDiDepan();
        } });
        utasUnduh.setDaemon(true);
        utasUnduh.start();
    }

    private void kabari(String s) { if (kabar != null) kabar.log(s); }

    public long byteTerunduh() { return byteTerunduh; }
    public boolean unduhSelesai() { return unduhSelesai; }
    public String galatUnduh() { return galatUnduh; }
    public long panjangTotal() { return panjang; }
    public int segarUrl() { return segarUrl; }

    // Ringkasan untuk keterangan kesalahan berhenti di tengah.
    public String ringkasan() {
        if (segmen != null)
            return "buffer unduhan HLS " + (byteTerunduh / 1024)
                    + " KB, segmen " + segmenSelesai + " dari "
                    + segmen.size() + ", unduhan "
                    + (unduhSelesai ? (segmenSelesai >= segmen.size()
                            ? "lengkap" : "MATI sebelum lengkap")
                            : "masih jalan")
                    + ", URL disegarkan " + segarUrl + "x"
                    + (galatUnduh.isEmpty() ? ", tanpa galat unduh tercatat"
                            : ", galat unduh terakhir: " + galatUnduh);
        return "buffer unduhan " + (byteTerunduh / 1024) + " KB dari "
                + (panjang / 1024) + " KB, unduhan "
                + (unduhSelesai ? (byteTerunduh >= panjang && panjang > 0
                        ? "lengkap" : "MATI sebelum lengkap") : "masih jalan")
                + ", URL disegarkan " + segarUrl + "x"
                + (galatUnduh.isEmpty() ? ", tanpa galat unduh tercatat"
                        : ", galat unduh terakhir: " + galatUnduh);
    }


    // Unduh segmen HLS berurutan di latar, tempel ke cache pada offset
    // berurutan. Segmen gagal dicoba ulang; kalau tetap gagal, daftar
    // segmen disegarkan (ambilStream lagi) dan dilanjut dari segmen
    // yang sama, sampai 10x pulih. Sebabnya selalu dicatat.
    private void unduhSegmen() {
        long posisi = 0;
        int gagalBerturut = 0;
        try {
            while (!tutup && segmenSelesai < segmen.size()) {
                try {
                    byte[] isi = ambilSegmen(segmen.get(segmenSelesai));
                    if (isi.length == 0)
                        throw new IOException("Segmen HLS kosong nomor "
                                + (segmenSelesai + 1) + " dari "
                                + segmen.size());
                    synchronized (kunci) {
                        cache.put(posisi, isi);
                        posisi += isi.length;
                        byteTerunduh = posisi;
                        segmenSelesai++;
                        kunci.notifyAll();
                    }
                    gagalBerturut = 0;
                    if (segmenSelesai % 20 == 0 || segmenSelesai == segmen.size())
                        kabari("Unduhan HLS maju: segmen " + segmenSelesai
                                + " dari " + segmen.size() + ", buffer "
                                + (posisi / 1024) + " KB.");
                } catch (Throwable e) {
                    if (tutup) break;
                    gagalBerturut++;
                    galatUnduh = String.valueOf(e.getMessage());
                    kabari("KESALAHAN unduhan HLS berhenti di segmen "
                            + (segmenSelesai + 1) + " dari " + segmen.size()
                            + ", buffer " + (posisi / 1024)
                            + " KB, sebab: " + galatUnduh
                            + ". Percobaan pulih " + gagalBerturut + "/10.");
                    if (gagalBerturut > 10) break;
                    try { Thread.sleep(Math.min(2000L * gagalBerturut, 10000L)); }
                    catch (InterruptedException ie) { if (tutup) break; }
                    if (videoId != null && !videoId.isEmpty()) {
                        try {
                            YouTube.Stream segar = YouTube.ambilStream(videoId);
                            if (segar.segmen != null
                                    && segar.segmen.size() >= segmen.size()) {
                                segmen = segar.segmen;
                                ua = segar.ua;
                                segarUrl++;
                                kabari("Daftar segmen HLS disegarkan dari "
                                        + segar.sumber + " (ke-" + segarUrl
                                        + "), lanjut segmen "
                                        + (segmenSelesai + 1) + " dari "
                                        + segmen.size() + ".");
                            }
                        } catch (Throwable e2) {
                            kabari("Segarkan segmen HLS gagal: "
                                    + e2.getMessage()
                                    + ", coba lagi daftar lama.");
                        }
                    }
                }
            }
        } finally {
            unduhSelesai = true;
            if (segmenSelesai >= segmen.size() && panjang <= 0)
                panjang = byteTerunduh;
            synchronized (kunci) { kunci.notifyAll(); }
            if (!tutup) {
                if (segmenSelesai >= segmen.size())
                    kabari("Unduhan HLS lengkap: " + segmen.size()
                            + " segmen, " + (byteTerunduh / 1024)
                            + " KB, sisa lagu murni dari buffer.");
                else
                    kabari("KESALAHAN unduhan HLS MATI di segmen "
                            + (segmenSelesai + 1) + " dari " + segmen.size()
                            + ", buffer " + (byteTerunduh / 1024)
                            + " KB, sebab terakhir: "
                            + (galatUnduh.isEmpty() ? "tidak tercatat"
                                    : galatUnduh) + ".");
            }
        }
    }

    private byte[] ambilSegmen(String urlSeg) throws IOException {
        IOException galatTerakhir = null;
        for (int coba = 0; coba < 5 && !tutup; coba++) {
            HttpURLConnection con = (HttpURLConnection)
                    new URL(urlSeg).openConnection();
            koneksiAktif = con;
            try {
                con.setConnectTimeout(10000);
                con.setReadTimeout(30000);
                con.setRequestProperty("User-Agent", ua);
                int kode = con.getResponseCode();
                if (kode < 200 || kode >= 300)
                    throw new IOException("Segmen HLS HTTP " + kode
                            + " di segmen " + (segmenSelesai + 1)
                            + " dari " + segmen.size());
                InputStream in = con.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                return bos.toByteArray();
            } catch (IOException e) {
                galatTerakhir = e;
                try { Thread.sleep(500L * (coba + 1)); }
                catch (InterruptedException ie) {
                    Thread.currentThread().interrupt(); break;
                }
            } finally {
                koneksiAktif = null;
                con.disconnect();
            }
        }
        if (galatTerakhir != null) throw galatTerakhir;
        throw new IOException("Sumber streaming sudah ditutup.");
    }

    // Unduh berurutan dari awal sampai habis, pulih sendiri kalau mati:
    // catat sebabnya, segarkan URL, lanjut dari posisi terakhir.
    private void unduhDiDepan() {
        long posisi = 0;
        int gagalBerturut = 0;
        long laporTerakhir = 0;
        try {
            while (!tutup && (panjang <= 0 || posisi < panjang)) {
                try {
                    byte[] isi = ambilPotonganDenganUlang(posisi);
                    if (isi == null || isi.length == 0)
                        throw new IOException("Potongan kosong di posisi "
                                + (posisi / 1024) + " KB dari "
                                + (panjang / 1024)
                                + " KB, server mengira file habis padahal belum");
                    synchronized (kunci) {
                        cache.put(posisi, isi);
                        posisi += isi.length;
                        byteTerunduh = posisi;
                        buangCacheLama(posisi);
                        kunci.notifyAll();
                    }
                    gagalBerturut = 0;
                    if (posisi - laporTerakhir >= 512L * 1024) {
                        laporTerakhir = posisi;
                        kabari("Unduhan lagu maju: " + (posisi / 1024)
                                + " KB dari " + (panjang / 1024) + " KB.");
                    }
                } catch (Throwable e) {
                    if (tutup) break;
                    gagalBerturut++;
                    galatUnduh = String.valueOf(e.getMessage());
                    kabari("KESALAHAN unduhan lagu berhenti di "
                            + (posisi / 1024) + " KB dari "
                            + (panjang / 1024) + " KB, sebab: "
                            + galatUnduh + ". Percobaan pulih "
                            + gagalBerturut + "/10.");
                    if (gagalBerturut > 10) break;
                    try { Thread.sleep(Math.min(2000L * gagalBerturut, 10000L)); }
                    catch (InterruptedException ie) { if (tutup) break; }
                    // Segarkan URL: URL googlevideo lama bisa ditolak
                    // 403 sesudah sekian byte, URL baru lanjut dari
                    // posisi yang sama (pola yt-dlp di Alfia).
                    if (videoId != null && !videoId.isEmpty()) {
                        try {
                            YouTube.Stream segar = YouTube.ambilStream(videoId);
                            url = segar.url;
                            ua = segar.ua;
                            if (segar.panjang > 0) panjang = segar.panjang;
                            if (segar.potongan >= 32768
                                    && segar.potongan < potongan)
                                potongan = segar.potongan;
                            segarUrl++;
                            kabari("URL lagu disegarkan dari "
                                    + segar.sumber + " (ke-" + segarUrl
                                    + "), unduhan lanjut dari "
                                    + (posisi / 1024) + " KB, potongan "
                                    + (potongan / 1024) + " KB.");
                        } catch (Throwable e2) {
                            kabari("Segarkan URL lagu gagal: "
                                    + e2.getMessage()
                                    + ", coba lagi dengan URL lama.");
                        }
                    }
                }
            }
        } finally {
            unduhSelesai = true;
            synchronized (kunci) { kunci.notifyAll(); }
            if (!tutup) {
                if (panjang > 0 && byteTerunduh >= panjang)
                    kabari("Unduhan lagu lengkap " + (byteTerunduh / 1024)
                            + " KB, sisa lagu murni dari buffer.");
                else
                    kabari("KESALAHAN unduhan lagu MATI di "
                            + (byteTerunduh / 1024) + " KB dari "
                            + (panjang / 1024) + " KB sesudah "
                            + segarUrl + "x segar URL, sebab terakhir: "
                            + (galatUnduh.isEmpty() ? "tidak tercatat"
                                    : galatUnduh) + ".");
            }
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
        // Tunggu pemulihan unduhan sampai 90 detik. JANGAN mengira file
        // habis selama unduhan belum lengkap: itu sebab lagu berhenti
        // di tengah tanpa keterangan (log Emon 15 Des 2026 07.47).
        long batasTunggu = System.currentTimeMillis() + 90000;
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
                        if (panjang > 0 && byteTerunduh < panjang)
                            throw new IOException("Unduhan lagu mati di "
                                    + (byteTerunduh / 1024) + " KB dari "
                                    + (panjang / 1024) + " KB, URL sudah "
                                    + "disegarkan " + segarUrl + "x, sebab: "
                                    + (galatUnduh.isEmpty() ? "tidak tercatat"
                                            : galatUnduh));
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
        if (segmen != null)
            throw new IOException("Unduhan HLS belum sampai posisi "
                    + (posisi / 1024) + " KB, segmen " + segmenSelesai
                    + " dari " + segmen.size() + ", galat terakhir: "
                    + (galatUnduh.isEmpty() ? "tidak tercatat" : galatUnduh));
        // Cadangan: unduhan latar belum sampai / sudah selesai tapi posisi
        // ini belum ada. Ambil potongan ini langsung (tetap Range kecil).
        byte[] isi = ambilPotonganDenganUlang(posisi);
        if (isi == null || isi.length == 0)
            throw new IOException("Potongan kosong di posisi "
                    + (posisi / 1024) + " KB dari " + (panjang / 1024)
                    + " KB, galat unduh terakhir: "
                    + (galatUnduh.isEmpty() ? "tidak tercatat" : galatUnduh));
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
                if (kode == 416)
                    throw new IOException("Streaming audio HTTP 416 di posisi "
                            + (posisi / 1024) + " KB dari "
                            + (panjang / 1024)
                            + " KB, server mengira posisi lewat akhir file");
                if (kode < 200 || kode >= 300)
                    throw new IOException("Streaming audio HTTP " + kode
                            + " (potongan " + (potongan / 1024) + " KB di posisi "
                            + (posisi / 1024) + " KB dari "
                            + (panjang / 1024) + " KB)");
                // Ukuran total + awal potongan dari Content-Range:
                // bytes awal-akhir/total. Awal yang tidak cocok berarti
                // isi potongan bukan yang diminta, jangan dipakai.
                String cr = con.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try {
                        long total = Long.parseLong(
                                cr.substring(cr.indexOf('/') + 1).trim());
                        if (total > 0) panjang = total;
                        String rentang = cr.substring(
                                cr.indexOf(' ') + 1, cr.indexOf('/'));
                        long awal = Long.parseLong(
                                rentang.substring(0, rentang.indexOf('-')).trim());
                        if (kode == 206 && awal != posisi)
                            throw new IOException("Content-Range tidak cocok: "
                                    + "diminta posisi " + (posisi / 1024)
                                    + " KB, server kirim dari "
                                    + (awal / 1024) + " KB");
                    } catch (NumberFormatException ignored) {}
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
