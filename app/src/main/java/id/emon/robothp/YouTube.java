package id.emon.robothp;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Mesin YouTube Java murni di dalam aplikasi, TANPA Python/yt-dlp besar.
// Streaming langsung pola Alfia/Parekoy: resolve URL audio, CEK dulu
// URL-nya benar-benar bisa diputar (Range bytes=0-1023 dan potongan di
// tengah file, pola netfix Alfia _plays), lalu decoder HP memutarnya
// langsung dari internet tanpa menunggu unduhan selesai.
// Akar 403 v0.7 (laporan Emon 15 Des 2026): unduh polos tanpa header
// Range ke googlevideo ditolak HTTP 403; dengan Range dijawab 206.
// Klien dicoba berurutan ANDROID -> IOS -> ANDROID_VR, cadangan terakhir
// front-end Piped/Invidious (netfix Alfia), semua diprobe sebelum dipakai.
public class YouTube {
    private static final String KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";
    private static final String UA_IOS =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
    private static final String UA_ANDROID =
            "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip";
    private static final String UA_VR =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";

    public static class Stream {
        public String judul, url, ua, sumber;
        public long panjang;
        Stream(String j, String u, String ua, String s, long p) {
            judul = j; url = u; this.ua = ua; sumber = s; panjang = p;
        }
    }

    public static class Hasil {
        public String videoId, judul;
        Hasil(String v, String j) { videoId = v; judul = j; }
    }

    private static JSONObject post(String path, JSONObject body, String ua) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(
                "https://www.youtube.com/youtubei/v1/" + path + "?key=" + KEY).openConnection();
        con.setRequestMethod("POST");
        con.setConnectTimeout(30000); con.setReadTimeout(60000);
        con.setRequestProperty("Content-Type", "application/json");
        con.setRequestProperty("User-Agent", ua);
        con.setDoOutput(true);
        OutputStream out = con.getOutputStream();
        out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        out.close();
        int kode = con.getResponseCode();
        InputStream in = kode >= 200 && kode < 300 ? con.getInputStream() : con.getErrorStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
        }
        String isi = new String(bos.toByteArray(), StandardCharsets.UTF_8);
        if (kode < 200 || kode >= 300)
            throw new Exception("YouTube " + path + " HTTP " + kode + ": "
                    + isi.substring(0, Math.min(300, isi.length())));
        return new JSONObject(isi);
    }

    private static JSONObject konteksWeb() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB");
        client.put("clientVersion", "2.20241201.01.00");
        client.put("hl", "id"); client.put("gl", "ID");
        JSONObject ctx = new JSONObject(); ctx.put("client", client);
        return ctx;
    }

    private static void kumpulkanVideo(Object o, List<Hasil> hasil) {
        if (o instanceof JSONObject) {
            JSONObject jo = (JSONObject) o;
            JSONObject vr = jo.optJSONObject("videoRenderer");
            if (vr != null && !vr.optString("videoId").isEmpty()) {
                String judul = "";
                JSONObject t = vr.optJSONObject("title");
                if (t != null) {
                    JSONArray runs = t.optJSONArray("runs");
                    if (runs != null && runs.length() > 0)
                        judul = runs.optJSONObject(0).optString("text", "");
                    if (judul.isEmpty()) judul = t.optString("simpleText", "");
                }
                boolean ada = false;
                for (Hasil h : hasil) if (h.videoId.equals(vr.optString("videoId"))) ada = true;
                if (!ada) hasil.add(new Hasil(vr.optString("videoId"), judul));
            }
            JSONArray nama = jo.names();
            if (nama != null) for (int i = 0; i < nama.length(); i++)
                kumpulkanVideo(jo.opt(nama.optString(i)), hasil);
        } else if (o instanceof JSONArray) {
            JSONArray ja = (JSONArray) o;
            for (int i = 0; i < ja.length(); i++) kumpulkanVideo(ja.opt(i), hasil);
        }
    }

    public static List<Hasil> cari(String query) throws Exception {
        JSONObject body = new JSONObject();
        body.put("context", konteksWeb());
        body.put("query", query);
        JSONObject resp = post("search", body, "Mozilla/5.0");
        List<Hasil> hasil = new ArrayList<Hasil>();
        kumpulkanVideo(resp, hasil);
        return hasil;
    }

    public static String videoIdDariLink(String teks) {
        Matcher m = Pattern.compile(
                "(?:youtube\\.com/(?:watch\\?v=|shorts/|embed/|live/)|youtu\\.be/)([A-Za-z0-9_-]{11})")
                .matcher(teks);
        return m.find() ? m.group(1) : null;
    }

    // Cek URL benar-benar bisa diputar (pola netfix Alfia _plays):
    // potongan awal DAN potongan tengah harus dijawab, bukan cuma awal.
    // v0.11: probe memakai potongan 256 KB (ukuran potongan streaming/
    // unduh sebenarnya), bukan 1 KB — probe 1 KB lolos padahal potongan
    // 1 MB ditolak 403 (laporan Emon 15 Des 2026). Kembalikan ukuran
    // total file dari Content-Range (0 kalau tidak diketahui), -1 gagal.
    private static long bisaDiputar(String url, String ua, long panjang) {
        long total = panjang;
        long[] awal = {0L, 2097152L};
        for (long a : awal) {
            if (a > 0 && panjang > 0 && panjang <= a + 1024) continue;
            try {
                HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                con.setConnectTimeout(15000); con.setReadTimeout(20000);
                con.setRequestProperty("User-Agent", ua);
                con.setRequestProperty("Range", "bytes=" + a + "-" + (a + 262143));
                int kode = con.getResponseCode();
                String cr = con.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try {
                        long t = Long.parseLong(
                                cr.substring(cr.indexOf('/') + 1).trim());
                        if (t > 0) total = t;
                    } catch (Exception ignored) {}
                }
                InputStream in = kode >= 200 && kode < 300
                        ? con.getInputStream() : con.getErrorStream();
                int baca = 0;
                if (in != null) {
                    byte[] buf = new byte[4096]; int n;
                    while ((n = in.read(buf)) > 0) { baca += n; if (baca >= 1024) break; }
                    in.close();
                }
                con.disconnect();
                if (kode < 200 || kode >= 300 || baca == 0) return -1;
            } catch (Exception e) {
                return -1;
            }
        }
        return total;
    }

    private static JSONObject klien(String nama) throws Exception {
        JSONObject client = new JSONObject();
        if ("ANDROID".equals(nama)) {
            client.put("clientName", "ANDROID");
            client.put("clientVersion", "20.10.38");
            client.put("osName", "Android"); client.put("osVersion", "14");
            client.put("androidSdkVersion", 34);
        } else if ("ANDROID_VR".equals(nama)) {
            client.put("clientName", "ANDROID_VR");
            client.put("clientVersion", "1.65.10");
            client.put("deviceMake", "Oculus"); client.put("deviceModel", "Quest 3");
            client.put("osName", "Android"); client.put("osVersion", "12L");
            client.put("androidSdkVersion", 32);
        } else {
            client.put("clientName", "IOS");
            client.put("clientVersion", "20.10.4");
            client.put("deviceMake", "Apple"); client.put("deviceModel", "iPhone16,2");
            client.put("osName", "iPhone"); client.put("osVersion", "18.3.2.22D82");
        }
        client.put("hl", "en"); client.put("gl", "US");
        JSONObject ctx = new JSONObject(); ctx.put("client", client);
        return ctx;
    }

    private static String uaKlien(String nama) {
        if ("ANDROID".equals(nama)) return UA_ANDROID;
        if ("ANDROID_VR".equals(nama)) return UA_VR;
        return UA_IOS;
    }

    // Resolve URL audio untuk streaming langsung. Dicoba semua klien,
    // tiap URL diprobe Range dulu; yang 403 dilewati, bukan dipakai.
    public static Stream ambilStream(String videoId) throws Exception {
        StringBuilder sebab = new StringBuilder();
        String[] klien = {"ANDROID", "IOS", "ANDROID_VR"};
        for (String nama : klien) {
            try {
                JSONObject body = new JSONObject();
                body.put("context", klien(nama));
                body.put("videoId", videoId);
                JSONObject resp = post("player", body, uaKlien(nama));
                JSONObject status = resp.optJSONObject("playabilityStatus");
                String st = status == null ? "" : status.optString("status", "");
                if (!"OK".equals(st)) {
                    sebab.append(nama).append(": ").append(st).append("; ");
                    continue;
                }
                String judul = videoId;
                JSONObject detail = resp.optJSONObject("videoDetails");
                if (detail != null && !detail.optString("title").isEmpty())
                    judul = detail.optString("title");
                JSONArray formats = null;
                JSONObject streaming = resp.optJSONObject("streamingData");
                if (streaming != null) formats = streaming.optJSONArray("adaptiveFormats");
                List<JSONObject> audio = new ArrayList<JSONObject>();
                if (formats != null) for (int i = 0; i < formats.length(); i++) {
                    JSONObject f = formats.optJSONObject(i);
                    if (f == null) continue;
                    if (f.optString("mimeType", "").startsWith("audio/mp4")
                            && !f.optString("url", "").isEmpty()) audio.add(f);
                }
                // Bitrate tertinggi dulu (itag 140), lalu cadangannya.
                java.util.Collections.sort(audio, new java.util.Comparator<JSONObject>() {
                    public int compare(JSONObject a, JSONObject b) {
                        return b.optInt("bitrate", 0) - a.optInt("bitrate", 0);
                    }
                });
                for (int i = 0; i < audio.size() && i < 3; i++) {
                    JSONObject f = audio.get(i);
                    long panjang = 0;
                    try { panjang = Long.parseLong(f.optString("contentLength", "0")); }
                    catch (Exception ignored) {}
                    long total = bisaDiputar(f.optString("url"), uaKlien(nama), panjang);
                    if (total >= 0)
                        return new Stream(judul, f.optString("url"),
                                uaKlien(nama), "YouTube " + nama,
                                total > 0 ? total : panjang);
                    sebab.append(nama).append(" itag ").append(f.optInt("itag"))
                            .append(" probe 403; ");
                }
                if (audio.isEmpty()) sebab.append(nama).append(": tanpa audio; ");
            } catch (Exception e) {
                sebab.append(nama).append(": ").append(e.getMessage()).append("; ");
            }
        }
        // Cadangan terakhir pola netfix Alfia: front-end Piped/Invidious.
        Stream fe = ambilFrontEnd(videoId, sebab);
        if (fe != null) return fe;
        throw new Exception("YouTube menolak streaming video ini. " + sebab);
    }

    private static JSONObject getJson(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(5000); con.setReadTimeout(8000);
        con.setRequestProperty("User-Agent", "Mozilla/5.0");
        int kode = con.getResponseCode();
        if (kode < 200 || kode >= 300) throw new Exception("HTTP " + kode);
        InputStream in = con.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536]; int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
    }

    private static Stream ambilFrontEnd(String videoId, StringBuilder sebab) {
        // Instance mati dibuang (laporan Emon 15 Des 2026: api.piped.yt
        // dan piped-api.garudalinux.org DNS gagal, sisanya 525/410).
        String[] piped = {
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de"};
        for (String base : piped) {
            try {
                JSONObject resp = getJson(base + "/streams/" + videoId);
                JSONArray aud = resp.optJSONArray("audioStreams");
                JSONObject terbaik = null; int br = -1;
                if (aud != null) for (int i = 0; i < aud.length(); i++) {
                    JSONObject a = aud.optJSONObject(i);
                    if (a == null || a.optString("url", "").isEmpty()) continue;
                    String fmt = a.optString("format", "");
                    if (!fmt.contains("MP4") && !fmt.contains("M4A")) continue;
                    if (a.optInt("bitrate", 0) > br) { br = a.optInt("bitrate", 0); terbaik = a; }
                }
                long totalPiped = terbaik == null ? -1
                        : bisaDiputar(terbaik.optString("url"), "Mozilla/5.0", 0);
                if (terbaik != null && totalPiped >= 0)
                    return new Stream(resp.optString("title", videoId),
                            terbaik.optString("url"), "Mozilla/5.0", "Piped", totalPiped);
            } catch (Exception e) {
                sebab.append("Piped: ").append(e.getMessage()).append("; ");
            }
        }
        String[] inv = {
            "https://inv.nadeko.net", "https://invidious.nerdvpn.de",
            "https://yt.artemislena.eu"};
        for (String base : inv) {
            try {
                JSONObject resp = getJson(base + "/api/v1/videos/" + videoId);
                JSONArray fmts = resp.optJSONArray("adaptiveFormats");
                JSONObject terbaik = null; int br = -1;
                if (fmts != null) for (int i = 0; i < fmts.length(); i++) {
                    JSONObject f = fmts.optJSONObject(i);
                    if (f == null || f.optString("url", "").isEmpty()) continue;
                    if (!f.optString("type", "").startsWith("audio/mp4")) continue;
                    int b = 0;
                    try { b = Integer.parseInt(f.optString("bitrate", "0")); }
                    catch (Exception ignored) {}
                    if (b > br) { br = b; terbaik = f; }
                }
                long totalInv = terbaik == null ? -1
                        : bisaDiputar(terbaik.optString("url"), "Mozilla/5.0", 0);
                if (terbaik != null && totalInv >= 0)
                    return new Stream(resp.optString("title", videoId),
                            terbaik.optString("url"), "Mozilla/5.0", "Invidious", totalInv);
            } catch (Exception e) {
                sebab.append("Invidious: ").append(e.getMessage()).append("; ");
            }
        }
        return null;
    }

    // Unduh audio satu video ke folder (cadangan kalau streaming langsung
    // gagal): potongan Range 256 KB berurutan (v0.11; potongan 1 MB
    // ditolak 403), kalau kena 403 potongannya dikecilkan separuh
    // (128 -> 64 KB) dulu sebelum URL disegarkan. Kembalikan [judul, file].
    public static String[] unduh(String videoId, File folder) throws Exception {
        Stream stream = ambilStream(videoId);
        if (!folder.exists()) folder.mkdirs();
        File tujuan = new File(folder, videoId + ".m4a");
        long posisi = 0;
        long potongan = 262144L;
        int segarkan = 0;
        FileOutputStream out = new FileOutputStream(tujuan);
        try {
            while (stream.panjang <= 0 || posisi < stream.panjang) {
                int coba = 0;
                boolean beres = false;
                while (!beres) {
                    coba++;
                    long akhir = posisi + potongan - 1;
                    if (stream.panjang > 0) akhir = Math.min(akhir, stream.panjang - 1);
                    try {
                        HttpURLConnection con = (HttpURLConnection)
                                new URL(stream.url).openConnection();
                        con.setConnectTimeout(30000); con.setReadTimeout(120000);
                        con.setRequestProperty("User-Agent", stream.ua);
                        con.setRequestProperty("Range", "bytes=" + posisi + "-" + akhir);
                        int kode = con.getResponseCode();
                        if (kode == 403 && potongan > 65536L) {
                            con.disconnect();
                            potongan /= 2;
                            continue;
                        }
                        if (kode == 403 && segarkan < 2) {
                            segarkan++;
                            stream = ambilStream(videoId);
                            potongan = 262144L;
                            continue;
                        }
                        if (kode < 200 || kode >= 300)
                            throw new Exception("Unduh audio YouTube HTTP " + kode);
                        InputStream in = new BufferedInputStream(con.getInputStream());
                        byte[] buf = new byte[65536]; int n; long potong = 0;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n); potong += n;
                        }
                        in.close();
                        if (potong == 0) throw new Exception("Potongan audio kosong.");
                        posisi += potong;
                        beres = true;
                        if (kode == 200) posisi = stream.panjang > 0
                                ? stream.panjang : posisi; // server kirim utuh
                    } catch (Exception e) {
                        if (coba >= 3) throw e;
                        Thread.sleep(1000L * coba);
                    }
                }
                if (stream.panjang <= 0) break;
            }
        } finally {
            out.close();
        }
        if (posisi < 10000) {
            tujuan.delete();
            throw new Exception("Audio terunduh terlalu kecil (" + posisi + " byte).");
        }
        return new String[]{stream.judul, tujuan.getAbsolutePath()};
    }
}
