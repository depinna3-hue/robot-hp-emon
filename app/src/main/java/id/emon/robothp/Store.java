package id.emon.robothp;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public class Store {
    public static File file(Context c) { return new File(c.getFilesDir(), "robot-hp.json"); }
    public static File logFile(Context c) { return new File(c.getFilesDir(), "log.txt"); }

    public static JSONObject load(Context c) {
        try {
            File f = file(c);
            if (f.exists()) {
                byte[] b = new byte[(int) f.length()];
                FileInputStream in = new FileInputStream(f);
                int n = in.read(b); in.close();
                if (n > 0) {
                    JSONObject root = new JSONObject(new String(b, 0, n, StandardCharsets.UTF_8));
                    boolean berubah = perbaikiProfilRusak(root);
                    berubah = hapusServerBawaanKosong(root) || berubah;
                    if (berubah) save(c, root);
                    return root;
                }
            }
        } catch (Exception ignored) {}
        JSONObject root = new JSONObject();
        try {
            root.put("global", defaultGlobal());
            // Tidak ada server bawaan: daftar server mulai kosong. Robot
            // ditambah lewat impor dokumen .tt/.json atau tombol Tambah
            // robot baru, jadi tidak ada profil kosong tanpa akun yang
            // gagal login (keluhan Emon 15 Des 2026).
            root.put("robots", new JSONArray());
        } catch (Exception ignored) {}
        return root;
    }

    // Buang profil server bawaan lama ("Istana Immortal" alamat terisi tapi
    // username + kata sandi kosong) dari pemasangan yang sudah ada, sekali
    // jalan saat aplikasi dibuka. Hanya profil yang persis bawaan kosong
    // yang dihapus; robot hasil impor atau yang akunnya sudah diisi aman.
    public static boolean hapusServerBawaanKosong(JSONObject root) {
        boolean berubah = false;
        try {
            JSONArray robots = root.optJSONArray("robots");
            if (robots == null) return false;
            for (int i = robots.length() - 1; i >= 0; i--) {
                JSONObject r = robots.optJSONObject(i);
                if (r == null) continue;
                boolean bawaanKosong =
                        "Istana Immortal".equals(r.optString("nama", "").trim())
                        && "tt5.angelsclan.net".equals(r.optString("host", "").trim())
                        && r.optInt("tcpport", 0) == 60638
                        && r.optInt("udpport", 0) == 60638
                        && r.optString("username", "").trim().isEmpty()
                        && r.optString("password", "").trim().isEmpty()
                        && "Robot HP".equals(r.optString("nickname", "").trim())
                        && "/gudang bot/".equals(r.optString("channel", "").trim());
                if (bawaanKosong) { robots.remove(i); berubah = true; }
            }
        } catch (Exception ignored) {}
        return berubah;
    }

    // Profil hasil impor .tt versi lama (v0.5 ke bawah) host-nya berisi XML
    // mentah <name>..</name><address>host.asli</address>... karena <host> di
    // file .tt itu wadah. Perbaiki otomatis di tempat: ambil <address>,
    // port, username, kata sandi dari XML itu, bersihkan nama robotnya.
    public static boolean perbaikiProfilRusak(JSONObject root) {
        boolean berubah = false;
        try {
            JSONArray robots = root.optJSONArray("robots");
            if (robots == null) return false;
            for (int i = 0; i < robots.length(); i++) {
                JSONObject r = robots.optJSONObject(i);
                if (r == null) continue;
                String host = r.optString("host", "");
                if (!host.contains("<")) continue;
                String alamat = tagXml(host, "address");
                if (alamat.isEmpty()) alamat = tagXml(host, "hostname");
                if (alamat.isEmpty()) continue;
                r.put("host", alamat);
                String tcp = tagXml(host, "tcpport");
                if (!tcp.isEmpty()) try { r.put("tcpport", Integer.parseInt(tcp)); } catch (Exception ignored) {}
                String udp = tagXml(host, "udpport");
                if (!udp.isEmpty()) try { r.put("udpport", Integer.parseInt(udp)); } catch (Exception ignored) {}
                if (r.optString("username", "").isEmpty()) r.put("username", tagXml(host, "username"));
                if (r.optString("password", "").isEmpty()) r.put("password", tagXml(host, "password"));
                String nama = r.optString("nama", "").replaceAll("(?i)#teamtalkpublish#$", "").trim();
                if (!nama.isEmpty()) r.put("nama", nama);
                berubah = true;
            }
        } catch (Exception ignored) {}
        return berubah;
    }

    private static String tagXml(String xml, String tag) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<" + tag + "(?:\\s[^>]*)?>(.*?)</" + tag + ">",
                        java.util.regex.Pattern.DOTALL | java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(xml);
        if (!m.find()) return "";
        String v = m.group(1).trim();
        if (v.startsWith("<![CDATA[") && v.endsWith("]]>")) v = v.substring(9, v.length() - 3).trim();
        return v.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&").trim();
    }

    public static void save(Context c, JSONObject root) {
        try {
            FileOutputStream out = new FileOutputStream(file(c));
            out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Exception ignored) {}
    }

    public static JSONObject defaultGlobal() throws Exception {
        JSONObject g = new JSONObject();
        g.put("bahasa", "id");
        g.put("mode_gelap", false);
        g.put("update_beta", false);
        g.put("cek_update_otomatis", true);
        g.put("server_bahan", "");
        g.put("autostart", false);
        g.put("abaikan_baterai", false);
        g.put("notifikasi", true);
        return g;
    }

    public static JSONObject defaultRobot(String nama) throws Exception {
        JSONObject r = new JSONObject();
        r.put("aktif", true);
        r.put("nama", nama);
        // Templat robot baru tidak menanam alamat server apa pun: host
        // diisi dari impor dokumen atau diketik sendiri di pengaturan.
        r.put("host", "");
        r.put("tcpport", 10333);
        r.put("udpport", 10333);
        r.put("username", "");
        r.put("password", "");
        r.put("nickname", "Robot HP");
        r.put("status", "Robot musik HP");
        r.put("channel", "/gudang bot/");
        r.put("chanpasswd", "");
        r.put("admins", "maca");
        r.put("volume", 100);
        r.put("autoplay", false);
        r.put("autoplay_mode", "mix");
        r.put("sumber", "yt");
        r.put("hasil_pencarian", true);
        r.put("kunci_admin_saja", false);
        r.put("welcome", "Halo {name}, kirim h untuk daftar perintah.");
        r.put("filter_kata", "");
        r.put("cookies_file", "");
        r.put("proxy", "");
        r.put("server_restart_url", "");
        r.put("auto_join", false);
        r.put("follow", false);
        r.put("crossfade_detik", 2);
        r.put("ducking", true);
        r.put("tts_bahasa", "id-ID");
        r.put("tts_suara", "");
        return r;
    }

    public static synchronized void log(Context c, String s) {
        try {
            String line = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date()) + " " + Gagal.sensor(s) + "\n";
            FileOutputStream out = new FileOutputStream(logFile(c), true);
            out.write(line.getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Exception ignored) {}
    }

    public static String readLog(Context c) {
        try {
            File f = logFile(c);
            if (!f.exists()) return "Log kosong.";
            byte[] b = new byte[(int) Math.min(f.length(), 20000)];
            FileInputStream in = new FileInputStream(f);
            if (f.length() > b.length) in.skip(f.length() - b.length);
            int n = in.read(b); in.close();
            return n > 0 ? new String(b, 0, n, StandardCharsets.UTF_8) : "Log kosong.";
        } catch (Exception e) { return "Log tidak bisa dibaca: " + e.getMessage(); }
    }
}
