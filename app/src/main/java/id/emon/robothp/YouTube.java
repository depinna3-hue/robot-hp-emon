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
// Cara yang sama polanya dengan bahan Alfia (ambil dari contoh aplikasi):
// cari lewat InnerTube WEB, ambil URL audio langsung lewat klien iOS
// (terbukti 14 Des 2026: format m4a itag 140 memberi URL langsung tanpa
// cipher dan unduhannya masuk, ftypdash). Decoder HP yang memutarnya.
public class YouTube {
    private static final String KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";
    private static final String UA_IOS =
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";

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

    // Unduh audio satu video ke folder, kembalikan [judul, jalur file].
    public static String[] unduh(String videoId, File folder) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "IOS");
        client.put("clientVersion", "20.10.4");
        client.put("deviceMake", "Apple");
        client.put("deviceModel", "iPhone16,2");
        client.put("osName", "iPhone");
        client.put("osVersion", "18.3.2.22D82");
        client.put("hl", "en"); client.put("gl", "US");
        JSONObject ctx = new JSONObject(); ctx.put("client", client);
        JSONObject body = new JSONObject();
        body.put("context", ctx);
        body.put("videoId", videoId);
        JSONObject resp = post("player", body, UA_IOS);
        JSONObject status = resp.optJSONObject("playabilityStatus");
        String st = status == null ? "" : status.optString("status", "");
        if (!"OK".equals(st)) {
            String alasan = status == null ? "" : status.optString("reason", "");
            throw new Exception("YouTube menolak video ini (" + st + ") " + alasan);
        }
        String judul = videoId;
        JSONObject detail = resp.optJSONObject("videoDetails");
        if (detail != null && !detail.optString("title").isEmpty())
            judul = detail.optString("title");
        JSONArray formats = null;
        JSONObject streaming = resp.optJSONObject("streamingData");
        if (streaming != null) formats = streaming.optJSONArray("adaptiveFormats");
        JSONObject terbaik = null; int bitrateTerbaik = -1;
        if (formats != null) for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String mime = f.optString("mimeType", "");
            String url = f.optString("url", "");
            if (!mime.startsWith("audio/mp4") || url.isEmpty()) continue;
            int br = f.optInt("bitrate", 0);
            if (br > bitrateTerbaik) { bitrateTerbaik = br; terbaik = f; }
        }
        if (terbaik == null)
            throw new Exception("Tidak ada format audio langsung untuk video ini.");
        if (!folder.exists()) folder.mkdirs();
        File tujuan = new File(folder, videoId + ".m4a");
        HttpURLConnection con = (HttpURLConnection) new URL(terbaik.optString("url")).openConnection();
        con.setConnectTimeout(30000); con.setReadTimeout(120000);
        con.setRequestProperty("User-Agent", UA_IOS);
        int kode = con.getResponseCode();
        if (kode < 200 || kode >= 300)
            throw new Exception("Unduh audio YouTube HTTP " + kode);
        InputStream in = new BufferedInputStream(con.getInputStream());
        FileOutputStream out = new FileOutputStream(tujuan);
        byte[] buf = new byte[65536]; int n; long total = 0;
        while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); total += n; }
        in.close(); out.close();
        if (total < 10000) { tujuan.delete(); throw new Exception("Audio terunduh terlalu kecil (" + total + " byte)."); }
        return new String[]{judul, tujuan.getAbsolutePath()};
    }
}
