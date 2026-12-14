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
                if (n > 0) return new JSONObject(new String(b, 0, n, StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
        JSONObject root = new JSONObject();
        try {
            root.put("global", defaultGlobal());
            JSONArray robots = new JSONArray();
            robots.put(defaultRobot("Istana Immortal"));
            root.put("robots", robots);
        } catch (Exception ignored) {}
        return root;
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
        r.put("host", "tt5.angelsclan.net");
        r.put("tcpport", 60638);
        r.put("udpport", 60638);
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
                    .format(new java.util.Date()) + " " + s + "\n";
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
