package id.emon.robothp;

import android.media.MediaDataSource;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

// Sumber streaming kustom pola Alfia/Parekoy (v0.11).
// Akar gagal v0.8-v0.10 (laporan Emon 15 Des 2026): MediaExtractor
// mengambil URL googlevideo sendiri dengan GET polos tanpa header Range,
// ditolak HTTP 403, "Failed to instantiate extractor" sebelum bunyi.
// Di sini extractor membaca lewat readAt() buatan kita yang SELALU
// memakai header Range potongan kecil (terbukti dijawab 206), dengan
// cache satu potongan 256 KB supaya bacaan kecil-kecil extractor tidak
// jadi ribuan request. Kalau potongan 256 KB ditolak 403, potongannya
// dikecilkan separuh (128 -> 64 -> 32 KB) sebelum menyerah.
// MediaDataSource ada sejak Android 6 (API 23), aman di Vivo Android 8.1.
public class SumberRange extends MediaDataSource {
    private final String url;
    private final String ua;
    private volatile long panjang;
    private byte[] cache = null;
    private long cacheAwal = -1;
    private int potongan = 262144; // 256 KB
    private volatile boolean tutup = false;

    public SumberRange(String url, String ua, long panjang) {
        this(url, ua, panjang, 262144);
    }

    // v0.15: potongan awal dari probe bertingkat YouTube.bisaDiputar,
    // ukuran yang terbukti lolos di HP ini, bukan selalu 256 KB.
    public SumberRange(String url, String ua, long panjang, int potonganAwal) {
        this.url = url;
        this.ua = ua;
        this.panjang = panjang;
        if (potonganAwal >= 32768 && potonganAwal <= 262144)
            this.potongan = potonganAwal;
    }

    @Override
    public synchronized int readAt(long posisi, byte[] buffer, int offset, int ukuran)
            throws IOException {
        if (tutup) throw new IOException("Sumber streaming sudah ditutup.");
        if (ukuran == 0) return 0;
        if (panjang > 0 && posisi >= panjang) return -1;
        if (cache == null || posisi < cacheAwal
                || posisi >= cacheAwal + cache.length) {
            ambilPotongan(posisi);
            if (cache == null || cache.length == 0) return -1;
        }
        int dari = (int) (posisi - cacheAwal);
        int n = Math.min(ukuran, cache.length - dari);
        System.arraycopy(cache, dari, buffer, offset, n);
        return n;
    }

    // Ambil satu potongan mulai di posisi, pakai Range. 403 -> kecilkan
    // potongan separuh lalu coba lagi, sampai 32 KB.
    private void ambilPotongan(long posisi) throws IOException {
        while (true) {
            long akhir = posisi + potongan - 1;
            if (panjang > 0) akhir = Math.min(akhir, panjang - 1);
            HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(10000);
            con.setReadTimeout(20000);
            con.setRequestProperty("User-Agent", ua);
            con.setRequestProperty("Range", "bytes=" + posisi + "-" + akhir);
            int kode = con.getResponseCode();
            if (kode == 403 && potongan > 32768) {
                con.disconnect();
                potongan /= 2;
                continue;
            }
            if (kode < 200 || kode >= 300) {
                con.disconnect();
                throw new IOException("Streaming audio HTTP " + kode
                        + " (potongan " + (potongan / 1024) + " KB di posisi "
                        + posisi + ")");
            }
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
            // Kalau server menjawab 200 (kirim utuh dari awal padahal kita
            // minta potongan di tengah), buang byte sebelum posisi.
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
            con.disconnect();
            cache = bos.toByteArray();
            cacheAwal = posisi;
            if (cache.length == 0 && panjang <= 0) panjang = posisi;
            return;
        }
    }

    @Override
    public long getSize() {
        return panjang > 0 ? panjang : -1;
    }

    @Override
    public void close() {
        tutup = true;
        cache = null;
    }
}
