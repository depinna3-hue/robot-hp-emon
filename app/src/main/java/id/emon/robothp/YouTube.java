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
// v0.15 (laporan Emon 15 Des 2026 06.56): klien dicoba berurutan
// VISIONOS -> ANDROID_VR -> ANDROID -> IOS. VisionOS/AndroidVR jalur
// tanpa PO token, URL langsung tanpa cipher; ANDROID/IOS di HP Emon
// kena probe 403 / LOGIN_REQUIRED. Front-end Piped/Invidious dibuang
// dari jalur tiap calon: instance-nya mati (525/410/403/DNS gagal di
// laporan), cuma membuang waktu dan memenuhi log. Semua URL diprobe
// Range bertingkat 256 -> 128 -> 64 -> 32 KB sebelum dipakai, ukuran
// potongan yang lolos diteruskan ke streaming/unduhan.
public class YouTube {
    private static final String KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";
    private static final String UA_IOS =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
    private static final String UA_ANDROID =
            "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip";
    private static final String UA_VISIONOS =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/18.0 Safari/605.1.15";
    private static final String UA_VR =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";

    public static class Stream {
        public String judul, url, ua, sumber, videoId;
        public java.util.List<String> segmen; // HLS: daftar URL segmen audio
        public long panjang;
        public int potongan; // ukuran potongan Range yang lolos probe
        Stream(String j, String u, String ua, String s, long p, int pot) {
            judul = j; url = u; this.ua = ua; sumber = s; panjang = p;
            potongan = pot > 0 ? pot : 262144;
        }
    }

    // Pencatat kemajuan: log robot yang sedang mencari, supaya laporan
    // menunjukkan tahap mana yang lama (cari/player/HLS), bukan cuma
    // "Mencari:" lalu diam ber-menit-menit (laporan Emon 15 Des 2026
    // 08.17: masih mencari tidak selesai-selesai, tanpa keterangan).
    public interface Pencatat { void log(String pesan); }
    public static volatile Pencatat pencatat;
    private static void catat(String pesan) {
        Pencatat pc = pencatat;
        if (pc != null) pc.log(pesan);
    }
    private static String detik(long mulai) {
        return String.format(java.util.Locale.US, "%.1f",
                (System.currentTimeMillis() - mulai) / 1000.0);
    }

    public static class Hasil {
        public String videoId, judul;
        Hasil(String v, String j) { videoId = v; judul = j; }
    }

    private static volatile int ukuranResponsTerakhir = 0;

    private static JSONObject post(String path, JSONObject body, String ua) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(
                "https://www.youtube.com/youtubei/v1/" + path + "?key=" + KEY).openConnection();
        con.setRequestMethod("POST");
        con.setConnectTimeout(8000); con.setReadTimeout(15000);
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
        ukuranResponsTerakhir = bos.size();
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

    private static JSONObject konteksMweb() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "MWEB");
        client.put("clientVersion", "2.20241201.01.00");
        client.put("hl", "id"); client.put("gl", "ID");
        JSONObject ctx = new JSONObject(); ctx.put("client", client);
        return ctx;
    }

    private static void kumpulkanVideo(Object o, List<Hasil> hasil) {
        if (o instanceof JSONObject) {
            JSONObject jo = (JSONObject) o;
            JSONObject vr = jo.optJSONObject("videoRenderer");
            if (vr == null) vr = jo.optJSONObject("compactVideoRenderer");
            if (vr != null && !vr.optString("videoId").isEmpty()) {
                String judul = "";
                JSONObject t = vr.optJSONObject("title");
                if (t == null) t = vr.optJSONObject("headline");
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

    // Pencarian ringan (laporan Emon 15 Des 2026 08.17: mencari lama
    // tidak selesai-selesai). Terbukti reproduksi query yang sama dari
    // komputer Luna: search WEB jawabannya 1380 KB, MWEB cuma 396 KB
    // dengan urutan hasil yang sama (judul di headline
    // compactVideoRenderer), jadi di jaringan HP yang lambat WEB bisa
    // semenit lebih cuma untuk mengunduh daftar hasil. visitorData
    // dari jawaban search disimpan sekalian: player VISIONOS langsung
    // OK dengannya (terbukti), tidak perlu request player dua kali.
    public static List<Hasil> cari(String query) throws Exception {
        long mulai = System.currentTimeMillis();
        try {
            JSONObject body = new JSONObject();
            body.put("context", konteksMweb());
            body.put("query", query);
            JSONObject resp = post("search", body,
                    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)");
            simpanVisitorData(resp);
            List<Hasil> hasil = new ArrayList<Hasil>();
            kumpulkanVideo(resp, hasil);
            catat("Cari selesai dalam " + detik(mulai) + " detik: "
                    + hasil.size() + " hasil, jawaban "
                    + (ukuranResponsTerakhir / 1024) + " KB (MWEB ringan).");
            if (!hasil.isEmpty()) return hasil;
            catat("Cari MWEB kosong, coba WEB...");
        } catch (Exception e) {
            catat("Cari MWEB gagal sesudah " + detik(mulai) + " detik ("
                    + e.getMessage() + "), coba WEB...");
        }
        JSONObject body = new JSONObject();
        body.put("context", konteksWeb());
        body.put("query", query);
        JSONObject resp = post("search", body, "Mozilla/5.0");
        simpanVisitorData(resp);
        List<Hasil> hasil = new ArrayList<Hasil>();
        kumpulkanVideo(resp, hasil);
        catat("Cari selesai dalam " + detik(mulai) + " detik: "
                + hasil.size() + " hasil, jawaban "
                + (ukuranResponsTerakhir / 1024) + " KB (WEB).");
        return hasil;
    }

    private static void simpanVisitorData(JSONObject resp) {
        JSONObject rc = resp == null ? null : resp.optJSONObject("responseContext");
        String vd = rc == null ? "" : rc.optString("visitorData", "");
        if (!vd.isEmpty()) visitorData = vd;
    }

    public static String videoIdDariLink(String teks) {
        Matcher m = Pattern.compile(
                "(?:youtube\\.com/(?:watch\\?v=|shorts/|embed/|live/)|youtu\\.be/)([A-Za-z0-9_-]{11})")
                .matcher(teks);
        return m.find() ? m.group(1) : null;
    }

    // Cek URL benar-benar bisa diputar (pola netfix Alfia _plays):
    // potongan awal DAN potongan tengah harus dijawab, bukan cuma awal.
    // v0.15: probe Range BERTINGKAT 256 -> 128 -> 64 -> 32 KB. Dulu
    // probe cuma 256 KB dan URL langsung ditolak kalau kena 403,
    // padahal SumberRange sanggup potongan sampai 32 KB (laporan Emon
    // 15 Des 2026: ANDROID itag 140/139/599 semua probe 403).
    // Kembalikan {ukuran total file, potongan yang lolos}, null gagal.
    private static long[] bisaDiputar(String url, String ua, long panjang) {
        int[] ukuran = {262144, 131072, 65536, 32768};
        for (int potongan : ukuran) {
            long total = panjang;
            boolean lolos = true;
            // WAJIB probe lewat 448 KB dan ekor file: URL IOS/ANDROID
            // tanpa token hanya melayani ~70 detik pertama (itag 139
            // berhenti persis 448 KB, laporan Emon 15 Des 2026 07.57),
            // probe awal saja lolos padahal tengahnya 403.
            long ekor = panjang > 65536 ? panjang - 65536 : 0;
            long[] awal = {0L, 524288L, ekor};
            for (long a : awal) {
                if (a > 0 && panjang > 0 && panjang <= a + 1024) continue;
                try {
                    HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                    con.setConnectTimeout(8000); con.setReadTimeout(10000);
                    con.setRequestProperty("User-Agent", ua);
                    con.setRequestProperty("Range",
                            "bytes=" + a + "-" + (a + potongan - 1));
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
                    if (kode < 200 || kode >= 300 || baca == 0) { lolos = false; break; }
                } catch (Exception e) {
                    lolos = false; break;
                }
            }
            if (lolos) return new long[]{total, potongan};
        }
        return null;
    }

    private static JSONObject klien(String nama) throws Exception {
        JSONObject client = new JSONObject();
        if ("VISIONOS".equals(nama)) {
            client.put("clientName", "VISIONOS");
            client.put("clientVersion", "1.02");
            client.put("deviceMake", "Apple");
            client.put("deviceModel", "RealityDevice17,1");
            client.put("osName", "visionOS");
            client.put("osVersion", "26.5.23O471");
        } else if ("ANDROID".equals(nama)) {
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
        if ("VISIONOS".equals(nama)) return UA_VISIONOS;
        if ("ANDROID".equals(nama)) return UA_ANDROID;
        if ("ANDROID_VR".equals(nama)) return UA_VR;
        return UA_IOS;
    }


    // visitorData sesi anonim. Terbukti 15 Des 2026 (reproduksi dari
    // komputer Luna, video yang sama dengan laporan Emon): VISIONOS
    // dan ANDROID_VR menjawab LOGIN_REQUIRED tanpa visitorData, dan
    // OK + HLS sesudah request diulang dengan visitorData dari
    // responseContext jawaban pertama. Tanpa ini aplikasi jatuh ke
    // IOS/ANDROID yang URL-nya hanya melayani ~70 detik pertama lagu
    // lalu HTTP 403 di posisi yang sama walau URL disegarkan (itag 139
    // berhenti persis 448 KB, itag 140 persis 1024 KB, terbukti
    // berurutan maupun lompat langsung ke posisi itu).
    private static volatile String visitorData = "";

    private static JSONObject player(String videoId, String nama) throws Exception {
        for (int coba = 0; coba < 3; coba++) {
            JSONObject body = new JSONObject();
            JSONObject ctx = klien(nama);
            if (!visitorData.isEmpty())
                ctx.getJSONObject("client").put("visitorData", visitorData);
            body.put("context", ctx);
            body.put("videoId", videoId);
            JSONObject resp = post("player", body, uaKlien(nama));
            String vd = resp.optJSONObject("responseContext") == null ? ""
                    : resp.optJSONObject("responseContext")
                            .optString("visitorData", "");
            JSONObject status = resp.optJSONObject("playabilityStatus");
            String st = status == null ? "" : status.optString("status", "");
            if ("LOGIN_REQUIRED".equals(st) && !vd.isEmpty()
                    && !vd.equals(visitorData)) {
                visitorData = vd;
                continue; // ulangi dengan visitorData baru
            }
            if (!vd.isEmpty()) visitorData = vd;
            return resp;
        }
        throw new Exception(nama + ": LOGIN_REQUIRED berulang");
    }

    private static String ambilTeks(String url, String ua) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(8000); con.setReadTimeout(15000);
        con.setRequestProperty("User-Agent", ua);
        int kode = con.getResponseCode();
        if (kode < 200 || kode >= 300)
            throw new Exception("HTTP " + kode);
        InputStream in = con.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536]; int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close(); con.disconnect();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    // HLS audio dari manifest: itag 233 (AAC ~50 kbps, segmen ~31 KB
    // per 5 detik, ringan untuk jaringan Emon) lebih dulu, lalu 234.
    // Terbukti segmen pertama, tengah, dan terakhir dijawab 200,
    // tidak kena batas 448 KB seperti URL adaptive IOS/ANDROID.
    // Probe segmen tengah sebelum dipakai, bukan cuma awal.
    private static Stream streamHls(String videoId, String judul,
            String manifest, String ua, String nama) throws Exception {
        String master = ambilTeks(manifest, ua);
        String[] itagCoba = {"233", "234"};
        for (String itag : itagCoba) {
            String uri = null;
            for (String baris : master.split("\n")) {
                if (baris.contains("URI=\"") && baris.contains("/itag/" + itag + "/")) {
                    int a = baris.indexOf("URI=\"") + 5;
                    int b = baris.indexOf('"', a);
                    if (b > a) uri = baris.substring(a, b);
                }
            }
            if (uri == null) continue;
            String playlist = ambilTeks(uri, ua);
            List<String> segmen = new ArrayList<String>();
            for (String baris : playlist.split("\n")) {
                baris = baris.trim();
                if (baris.startsWith("http")) segmen.add(baris);
            }
            if (segmen.size() < 2) continue;
            // Probe segmen tengah: bukti lewat batas 448 KB. Cukup
            // Range 1 KB pertama segmen dan timeout pendek: probe utuh
            // terbukti makan 1,4-6,5 detik bahkan dari jaringan cepat,
            // ikut bikin "mencari" terasa lama. Timeout probe bukan
            // bukti segmen ditolak (HLS sudah terbukti jalan), jadi
            // tetap dipakai dan unduhan latar yang membuktikan; hanya
            // jawaban HTTP gagal yang menolak itag ini.
            try {
                HttpURLConnection con = (HttpURLConnection)
                        new URL(segmen.get(segmen.size() / 2)).openConnection();
                con.setConnectTimeout(8000); con.setReadTimeout(8000);
                con.setRequestProperty("User-Agent", ua);
                con.setRequestProperty("Range", "bytes=0-1023");
                int kode = con.getResponseCode();
                con.disconnect();
                if (kode < 200 || kode >= 300) continue;
            } catch (Exception eProbe) {
                catat("Probe segmen HLS itag " + itag + " lambat/gagal ("
                        + eProbe.getMessage() + "), tetap pakai HLS.");
            }
            Stream hasil = new Stream(judul, uri, ua,
                    "YouTube " + nama + " HLS itag " + itag, 0, 32768);
            hasil.videoId = videoId;
            hasil.segmen = segmen;
            return hasil;
        }
        return null;
    }

    // Resolve URL audio untuk streaming langsung. Dicoba semua klien,
    // tiap URL diprobe Range dulu; yang 403 dilewati, bukan dipakai.
    public static Stream ambilStream(String videoId) throws Exception {
        StringBuilder sebab = new StringBuilder();
        String[] klien = {"VISIONOS", "ANDROID_VR", "ANDROID", "IOS"};
        for (String nama : klien) {
            long mulaiKlien = System.currentTimeMillis();
            try {
                JSONObject resp = player(videoId, nama);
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
                JSONObject streaming = resp.optJSONObject("streamingData");
                // HLS lebih dulu: segmennya tidak kena batas 448 KB.
                if (streaming != null
                        && !streaming.optString("hlsManifestUrl", "").isEmpty()) {
                    try {
                        Stream hls = streamHls(videoId, judul,
                                streaming.optString("hlsManifestUrl"),
                                uaKlien(nama), nama);
                        if (hls != null) {
                            catat("Lagu siap dari " + nama + " HLS dalam "
                                    + detik(mulaiKlien) + " detik.");
                            return hls;
                        }
                        sebab.append(nama).append(" HLS gagal; ");
                    } catch (Exception eHls) {
                        sebab.append(nama).append(" HLS ")
                                .append(eHls.getMessage()).append("; ");
                    }
                }
                JSONArray formats = null;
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
                    long[] probe = bisaDiputar(f.optString("url"), uaKlien(nama), panjang);
                    if (probe != null) {
                        Stream hasilStream = new Stream(judul, f.optString("url"),
                                uaKlien(nama), "YouTube " + nama,
                                probe[0] > 0 ? probe[0] : panjang,
                                (int) probe[1]);
                        hasilStream.videoId = videoId;
                        catat("Lagu siap dari " + nama + " dalam "
                                + detik(mulaiKlien) + " detik.");
                        return hasilStream;
                    }
                    sebab.append(nama).append(" itag ").append(f.optInt("itag"))
                            .append(" probe 403; ");
                }
                if (audio.isEmpty()) sebab.append(nama).append(": tanpa audio; ");
            } catch (Exception e) {
                sebab.append(nama).append(": ").append(e.getMessage()).append("; ");
                catat("Klien " + nama + " gagal sesudah "
                        + detik(mulaiKlien) + " detik: " + e.getMessage());
            }
        }
        throw new Exception("YouTube menolak streaming video ini. " + sebab);
    }

    // Unduh audio satu video ke folder (cadangan kalau streaming langsung
    // gagal): potongan Range 256 KB berurutan (v0.11; potongan 1 MB
    // ditolak 403), kalau kena 403 potongannya dikecilkan separuh
    // (128 -> 64 KB) dulu sebelum URL disegarkan. Kembalikan [judul, file].
    public static String[] unduh(String videoId, File folder) throws Exception {
        Stream stream = ambilStream(videoId);
        if (!folder.exists()) folder.mkdirs();
        File tujuan = new File(folder, videoId + ".m4a");
        if (stream.segmen != null) {
            FileOutputStream outSeg = new FileOutputStream(tujuan);
            long totalSeg = 0;
            try {
                for (String urlSeg : stream.segmen) {
                    Exception galatSeg = null;
                    for (int coba = 0; coba < 5; coba++) {
                        try {
                            HttpURLConnection con = (HttpURLConnection)
                                    new URL(urlSeg).openConnection();
                            con.setConnectTimeout(10000);
                            con.setReadTimeout(30000);
                            con.setRequestProperty("User-Agent", stream.ua);
                            int kode = con.getResponseCode();
                            if (kode < 200 || kode >= 300)
                                throw new Exception("Segmen HLS HTTP " + kode);
                            InputStream in = con.getInputStream();
                            byte[] buf = new byte[65536]; int n;
                            while ((n = in.read(buf)) > 0) {
                                outSeg.write(buf, 0, n); totalSeg += n;
                            }
                            in.close(); con.disconnect();
                            galatSeg = null; break;
                        } catch (Exception e) {
                            galatSeg = e; Thread.sleep(1000L * (coba + 1));
                        }
                    }
                    if (galatSeg != null) throw galatSeg;
                }
            } finally { outSeg.close(); }
            if (totalSeg < 10000) {
                tujuan.delete();
                throw new Exception("Audio HLS terunduh terlalu kecil.");
            }
            return new String[]{stream.judul, tujuan.getAbsolutePath()};
        }
        long posisi = 0;
        long potongan = stream.potongan > 0 ? stream.potongan : 262144L;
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
                        if (kode == 403 && potongan > 32768L) {
                            con.disconnect();
                            potongan /= 2;
                            continue;
                        }
                        if (kode == 403 && segarkan < 2) {
                            segarkan++;
                            stream = ambilStream(videoId);
                            potongan = stream.potongan > 0
                                    ? stream.potongan : 262144L;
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
