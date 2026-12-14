package id.emon.robothp;

import android.content.Context;
import android.os.Build;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

// Bahan otomatis v0.5, pola dari contoh aplikasi Alfia yang dibongkar:
// mesin YouTube Java murni bawaan aplikasi (tanpa Python/yt-dlp besar),
// yang diunduh otomatis tinggal libTeamTalk5-jni.so sesuai arsitektur HP
// (zip belasan MB dari GitHub Emon), BUKAN SDK 137 MB utuh yang dulu
// gagal dibongkar pembongkar 7z aplikasi. Kemajuan tampil tiap 1 persen
// lengkap MB-nya, unduhan bisa resume, SHA-256 dicek. Kalau gagal,
// laporan persisnya disimpan Gagal.simpan untuk pop up salin kegagalan.
public class Bahan {
    public interface Kabar {
        void kabar(String s);
        void persen(int persen, long dapat, long total);
    }

    public static final String MANIFEST_URL =
            "https://raw.githubusercontent.com/depinna3-hue/robot-hp-emon/main/bahan.json";
    // Jalur utama manifest lewat API GitHub: cache-nya cuma 60 detik.
    // raw.githubusercontent menyimpan salinan 300 detik di edge CDN dan
    // penanda ?t= tidak menembusnya (terbukti di Vivo Emon 15 Des 2026:
    // v0.8 rilis 00.13, aplikasi tetap membaca manifest 0.7 sampai 00.15,
    // baru 0.8 terlihat 00.18), jadi pembaruan terasa tidak berfungsi.
    public static final String MANIFEST_API_URL =
            "https://api.github.com/repos/depinna3-hue/robot-hp-emon/contents/bahan.json?ref=main";

    private static final String MANIFEST_CADANGAN =
            "{\"versi\":\"0.5\",\"bahan\":{"
            + "\"jni_arm64-v8a\":{\"url\":\"https://github.com/depinna3-hue/robot-hp-emon/releases/download/v0.4/jni-arm64-v8a.zip\",\"sha256\":\"dd2f43cab61361157236184747073b984a3acd9e4bec5777cb3ebd06c05b4a20\"},"
            + "\"jni_armeabi-v7a\":{\"url\":\"https://github.com/depinna3-hue/robot-hp-emon/releases/download/v0.4/jni-armeabi-v7a.zip\",\"sha256\":\"94725d58b82124e8642908f628109c7ea48e026fe6880f1b685402a8e4c98f59\"},"
            + "\"jni_x86\":{\"url\":\"https://github.com/depinna3-hue/robot-hp-emon/releases/download/v0.4/jni-x86.zip\",\"sha256\":\"f664486a2642fd1581a59fd1aa3f1d9487401ffb9ecff036116fcf303af199c6\"},"
            + "\"jni_x86_64\":{\"url\":\"https://github.com/depinna3-hue/robot-hp-emon/releases/download/v0.4/jni-x86_64.zip\",\"sha256\":\"96af1567f07aa6efeca21df78c0a1e6a7a257b8b5fdfc8f2398ed9be1ada7917\"}"
            + "}}";

    public static String abi() {
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis != null) for (String a : abis) {
            if ("arm64-v8a".equals(a) || "armeabi-v7a".equals(a)
                    || "x86_64".equals(a) || "x86".equals(a)) return a;
        }
        return "arm64-v8a";
    }

    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "bahan");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    public static File libTeamTalk(Context c) { return new File(dir(c), "libTeamTalk5-jni.so"); }

    public static boolean siap(Context c) {
        return libTeamTalk(c).length() > 1000000;
    }

    public static String ringkasan(Context c) {
        long mb = libTeamTalk(c).length() / 1048576;
        return "Arsitektur HP: " + abi() + ". Bahan mesin TeamTalk "
                + (siap(c) ? "SUDAH lengkap (" + mb + " MB), robot bisa bunyi."
                           : "belum lengkap, akan diunduh otomatis dari GitHub Emon.");
    }

    public static synchronized boolean pastikan(Context c, Kabar kabar) {
        if (siap(c)) { kabar.kabar("Bahan sudah lengkap."); return true; }
        String tahap = "mengambil daftar bahan dari GitHub";
        try {
            JSONObject manifest = ambilManifest(c, kabar);
            JSONObject bahan = manifest.optJSONObject("bahan");
            if (bahan == null) throw new Exception("Manifest bahan kosong.");
            File unduhan = new File(dir(c), "unduhan");
            if (!unduhan.exists()) unduhan.mkdirs();
            String kunci = "jni_" + abi();
            tahap = "mengunduh mesin TeamTalk (" + kunci + ") dari GitHub Emon";
            File zip = unduh(c, bahan, kunci, new File(unduhan, kunci + ".zip"), kabar);
            tahap = "memasang mesin TeamTalk dari zip";
            kabar.kabar("Memasang mesin TeamTalk...");
            boolean ketemu = bongkarZipCari(zip, "libTeamTalk5-jni.so", libTeamTalk(c));
            if (!ketemu) throw new Exception("libTeamTalk5-jni.so tidak ada di dalam " + kunci + ".zip.");
            try { libTeamTalk(c).setExecutable(true, false); } catch (Exception ignored) {}
            boolean ok = siap(c);
            if (!ok) throw new Exception("Mesin TeamTalk terpasang tapi ukurannya hanya "
                    + libTeamTalk(c).length() + " byte.");
            kabar.kabar("Semua bahan terpasang. Robot siap bunyi!");
            Store.log(c, "Bahan: lengkap (" + abi() + ")");
            return true;
        } catch (Exception e) {
            String laporan = Gagal.simpan(c, tahap, e, "");
            kabar.kabar("Gagal menyiapkan bahan: " + e.getMessage());
            RobotService.catatGagal(laporan);
            return false;
        }
    }

    private static JSONObject ambilManifest(Context c, Kabar kabar) {
        String server = "";
        try {
            JSONObject g = Store.load(c).optJSONObject("global");
            if (g != null) server = g.optString("server_bahan", "").trim();
        } catch (Exception ignored) {}
        try {
            kabar.kabar("Mengambil daftar bahan dari GitHub...");
            JSONObject o = new JSONObject(ambilManifestTeks(server));
            JSONObject b = o.optJSONObject("bahan");
            if (b != null && b.has("jni_" + abi())) return o;
            kabar.kabar("Daftar bahan GitHub belum berisi mesin untuk HP ini, pakai daftar cadangan.");
        } catch (Exception e) {
            kabar.kabar("Daftar bahan GitHub tidak terjangkau (" + e.getMessage() + "), pakai daftar cadangan.");
            Store.log(c, "Manifest GitHub gagal: " + e.getMessage());
        }
        try { return new JSONObject(MANIFEST_CADANGAN); }
        catch (Exception e) { return new JSONObject(); }
    }

    private static File unduh(Context c, JSONObject bahan, String kunci, File tujuan, Kabar kabar)
            throws Exception {
        JSONObject b = bahan.optJSONObject(kunci);
        if (b == null) throw new Exception("Bahan " + kunci + " tidak ada di daftar bahan.");
        String url = b.optString("url", "");
        String sha = b.optString("sha256", "");
        if (tujuan.exists() && tujuan.length() > 0
                && (sha.isEmpty() || sha.equals(sha256(tujuan)))) {
            kabar.kabar(kunci + " sudah terunduh.");
            return tujuan;
        }
        File tmp = new File(tujuan.getParentFile(), tujuan.getName() + ".tmp");
        Exception terakhir = null;
        for (int percobaan = 1; percobaan <= 4; percobaan++) {
            try {
                long sudah = tmp.exists() ? tmp.length() : 0;
                kabar.kabar(sudah > 0
                        ? "Melanjutkan unduhan " + kunci + " dari " + (sudah / 1048576) + " MB..."
                        : "Mengunduh " + kunci + "...");
                HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                con.setConnectTimeout(30000); con.setReadTimeout(120000);
                con.setRequestProperty("User-Agent", "RobotHpEmon/bahan");
        if (url.contains("api.github.com"))
            con.setRequestProperty("Accept", "application/vnd.github.raw+json");
                con.setInstanceFollowRedirects(true);
                if (sudah > 0) con.setRequestProperty("Range", "bytes=" + sudah + "-");
                int kode = con.getResponseCode();
                if (kode == 416) { tmp.delete(); continue; }
                if (kode < 200 || kode >= 300)
                    throw new Exception("Unduh " + kunci + " dari " + url + " dijawab HTTP " + kode);
                boolean lanjut = sudah > 0 && kode == 206;
                if (!lanjut) sudah = 0;
                long sisa = con.getContentLengthLong();
                long total = sisa > 0 ? sudah + sisa : -1;
                InputStream in = new BufferedInputStream(con.getInputStream());
                FileOutputStream out = new FileOutputStream(tmp, lanjut);
                byte[] buf = new byte[65536]; long dapat = sudah; int n; int persenLama = -1;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n); dapat += n;
                    if (total > 0) {
                        int persen = (int) (dapat * 100 / total);
                        if (persen != persenLama) {
                            persenLama = persen;
                            kabar.persen(persen, dapat, total);
                            kabar.kabar("Mengunduh mesin TeamTalk: " + persen + " persen ("
                                    + (dapat / 1048576) + " dari " + (total / 1048576) + " MB)");
                        }
                    }
                }
                in.close(); out.close();
                if (total > 0 && dapat < total)
                    throw new Exception("Unduhan putus di " + (dapat / 1048576) + " dari "
                            + (total / 1048576) + " MB.");
                if (!sha.isEmpty() && !sha.equals(sha256(tmp))) {
                    tmp.delete();
                    throw new Exception("SHA-256 " + kunci + " tidak cocok, unduhan rusak. Coba lagi.");
                }
                if (tujuan.exists()) tujuan.delete();
                if (!tmp.renameTo(tujuan)) { salin(tmp, tujuan); tmp.delete(); }
                kabar.kabar(kunci + " selesai (" + (dapat / 1048576) + " MB).");
                return tujuan;
            } catch (Exception e) {
                terakhir = e;
                kabar.kabar("Unduh " + kunci + " putus (" + e.getMessage()
                        + "), coba lagi, unduhan dilanjutkan tidak dari awal.");
                Store.log(c, "Unduh " + kunci + " percobaan " + percobaan + " gagal: " + e.getMessage());
                try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
            }
        }
        throw terakhir == null ? new Exception("Unduh " + kunci + " gagal.") : terakhir;
    }

    // Manifest segar: API GitHub dulu (cache 60 detik), raw sebagai cadangan
    // (mis. API kena batas 60 permintaan/jam per IP). Server bahan khusus
    // dari pengaturan dipakai apa adanya.
    public static String ambilManifestTeks(String serverKhusus) throws Exception {
        if (serverKhusus != null && !serverKhusus.isEmpty())
            return unduhTeks(serverKhusus);
        try { return unduhTeks(MANIFEST_API_URL); }
        catch (Exception e) { return unduhTeks(MANIFEST_URL); }
    }

    private static String unduhTeks(String url) throws Exception {
        String segar = url + (url.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis();
        HttpURLConnection con = (HttpURLConnection) new URL(segar).openConnection();
        con.setConnectTimeout(20000); con.setReadTimeout(30000);
        con.setUseCaches(false);
        con.setRequestProperty("Cache-Control", "no-cache");
        con.setRequestProperty("Pragma", "no-cache");
        con.setRequestProperty("User-Agent", "RobotHpEmon/bahan");
        if (url.contains("api.github.com"))
            con.setRequestProperty("Accept", "application/vnd.github.raw+json");
        int kode = con.getResponseCode();
        if (kode < 200 || kode >= 300) throw new Exception("HTTP " + kode + " dari " + url);
        InputStream in = con.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    public static String sha256(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            InputStream in = new BufferedInputStream(new FileInputStream(f));
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            in.close();
            StringBuilder hex = new StringBuilder();
            for (byte bb : md.digest()) hex.append(String.format("%02x", bb));
            return hex.toString();
        } catch (Exception e) { return ""; }
    }

    private static void salin(File dari, File ke) throws Exception {
        if (!dari.exists()) throw new Exception("File tidak ada: " + dari.getName());
        File induk = ke.getParentFile();
        if (induk != null && !induk.exists()) induk.mkdirs();
        InputStream in = new BufferedInputStream(new FileInputStream(dari));
        FileOutputStream out = new FileOutputStream(ke);
        byte[] buf = new byte[65536]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close(); out.close();
    }

    private static boolean bongkarZipCari(File zip, String namaFile, File tujuan) throws Exception {
        ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)));
        ZipEntry en;
        try {
            while ((en = zin.getNextEntry()) != null) {
                if (en.isDirectory()) continue;
                if (!new File(en.getName()).getName().equals(namaFile)) continue;
                File induk = tujuan.getParentFile();
                if (induk != null && !induk.exists()) induk.mkdirs();
                File tmp = new File(induk, namaFile + ".tmp");
                FileOutputStream out = new FileOutputStream(tmp);
                byte[] buf = new byte[65536]; int n; long total = 0;
                while ((n = zin.read(buf)) > 0) { out.write(buf, 0, n); total += n; }
                out.close();
                if (total < 1000000) { tmp.delete(); throw new Exception(namaFile + " di zip terlalu kecil (" + total + " byte)."); }
                if (tujuan.exists()) tujuan.delete();
                if (!tmp.renameTo(tujuan)) { salin(tmp, tujuan); tmp.delete(); }
                return true;
            }
            return false;
        } finally { zin.close(); }
    }
}
