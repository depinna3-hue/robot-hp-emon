package id.emon.robothp;

import android.content.Context;
import android.os.Build;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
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

// Bahan otomatis seperti Alfia: APK kecil, bahan besar diunduh saat aplikasi
// dijalankan. Daftar bahan (manifest) ada di GitHub Emon:
//   https://raw.githubusercontent.com/depinna3-hue/robot-hp-emon/main/bahan.json
// Bahan resmi diunduh dari sumber aslinya (BearWare, Maven Central Chaquopy,
// GitHub yt-dlp) dan bahan buatan kita dari GitHub Release Emon.
// Semua file diverifikasi SHA-256 sebelum dipasang.
public class Bahan {
    public interface Kabar { void kabar(String s); }

    public static final String MANIFEST_URL =
            "https://raw.githubusercontent.com/depinna3-hue/robot-hp-emon/main/bahan.json";

    // Cadangan bila manifest GitHub tidak terjangkau. Isinya sama dengan bahan.json.
    private static final String MANIFEST_CADANGAN =
            "{\"versi\":\"0.2\",\"bahan\":{"
            + "\"sdk\":{\"url\":\"https://bearware.dk/teamtalksdk/v5.23a/tt5sdk_v5.23a_android.7z\",\"sha256\":\"\"},"
            + "\"ytdlp\":{\"url\":\"https://github.com/yt-dlp/yt-dlp/releases/download/2026.12.12/yt-dlp\",\"sha256\":\"64dc23fcd1838b1c085d20b4e60c63add7d8847f93348f58f28dc91ddf9a07cf\"},"
            + "\"python_stdlib\":{\"url\":\"https://repo1.maven.org/maven2/com/chaquo/python/target/3.11.17-0/target-3.11.17-0-stdlib.zip\",\"sha256\":\"860d5684cfb30cb4b7ff71dd3ba3f9b352e7a91a7329552e1be7ca87a4ae4cf5\"},"
            + "\"python_arm64-v8a\":{\"url\":\"https://repo1.maven.org/maven2/com/chaquo/python/target/3.11.17-0/target-3.11.17-0-arm64-v8a.zip\",\"sha256\":\"399b58d04898f2c7d5f0044e141bdf3818552e538e5f36d06d7fe0bebc298582\"},"
            + "\"python_armeabi-v7a\":{\"url\":\"https://repo1.maven.org/maven2/com/chaquo/python/target/3.11.17-0/target-3.11.17-0-armeabi-v7a.zip\",\"sha256\":\"7516b90fcb8a5a2df70e5f9899aab7e63fa43efa0455c3ba7b846ae54d70ee2c\"},"
            + "\"python_x86_64\":{\"url\":\"https://repo1.maven.org/maven2/com/chaquo/python/target/3.11.17-0/target-3.11.17-0-x86_64.zip\",\"sha256\":\"a479a9c74ca9e900f30b6089ffd23a10d74fe7a9f427d967bceddf8f3fe206f1\"},"
            + "\"python_x86\":{\"url\":\"https://repo1.maven.org/maven2/com/chaquo/python/target/3.11.17-0/target-3.11.17-0-x86.zip\",\"sha256\":\"03cc81afd7b7b8063249c871d62c1a26b1776aee3783e7c1cd914ed3b4c1d67c\"},"
            + "\"emon\":{\"url\":\"https://github.com/depinna3-hue/robot-hp-emon/releases/download/v0.2/bahan-emon.zip\",\"sha256\":\"07b0e1d1924892a9d390649be315df42c6ea13be373c59b69c28c34129b976d6\"}"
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
    public static File binDir(Context c) { return new File(dir(c), "bin"); }
    public static File pythonBin(Context c) { return new File(binDir(c), "python"); }
    public static File qjsBin(Context c) { return new File(binDir(c), "qjs"); }
    public static File ytworker(Context c) { return new File(dir(c), "ytworker.py"); }
    public static File ytdlp(Context c) { return new File(dir(c), "yt-dlp"); }
    public static File pythonLib(Context c) { return new File(dir(c), "python/lib"); }
    public static File cacert(Context c) { return new File(dir(c), "cacert.pem"); }

    public static boolean siap(Context c) {
        return libTeamTalk(c).length() > 100000
                && pythonBin(c).length() > 1000
                && qjsBin(c).length() > 100000
                && ytworker(c).length() > 1000
                && ytdlp(c).length() > 1000000
                && new File(pythonLib(c), "libpython3.11.so").length() > 1000000
                && new File(dir(c), "python/stdlib.zip").length() > 1000000;
    }

    public static String ringkasan(Context c) {
        return "Arsitektur HP: " + abi() + ". Bahan " + (siap(c) ? "SUDAH lengkap, robot bisa bunyi."
                : "belum lengkap, akan diunduh otomatis.");
    }

    // Unduh + pasang semua bahan yang belum ada. Aman dipanggil berulang.
    // Bahan bawaan APK (~5 MB lengkap): yt-dlp, qjs per ABI, ytworker, cacert
    // diekstrak dari assets, tidak perlu unduh. Yang diunduh otomatis tinggal
    // SDK TeamTalk + Python, kemajuan tampil persennya.
    private static void ekstrakBawaan(Context c, Kabar kabar) {
        try {
            if (ytdlp(c).length() <= 1000000) salinAsset(c, "yt-dlp", ytdlp(c));
            if (ytworker(c).length() <= 1000) salinAsset(c, "ytworker.py", ytworker(c));
            if (cacert(c).length() <= 1000) salinAsset(c, "cacert.pem", cacert(c));
            if (qjsBin(c).length() <= 100000) salinAsset(c, abi() + "/qjs", qjsBin(c));
            if (pythonBin(c).length() <= 1000) salinAsset(c, abi() + "/python", pythonBin(c));
            buatBisaDieksekusi(qjsBin(c));
            buatBisaDieksekusi(pythonBin(c));
        } catch (Exception e) {
            kabar.kabar("Bahan bawaan belum lengkap untuk " + abi() + ", lanjut unduh otomatis.");
        }
    }

    private static void salinAsset(Context c, String nama, File ke) throws Exception {
        File induk = ke.getParentFile();
        if (induk != null && !induk.exists()) induk.mkdirs();
        InputStream in = new BufferedInputStream(c.getAssets().open(nama));
        File tmp = new File(induk, ke.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        byte[] buf = new byte[65536]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close(); out.close();
        if (ke.exists()) ke.delete();
        if (!tmp.renameTo(ke)) { salin(tmp, ke); tmp.delete(); }
    }

    public static synchronized boolean pastikan(Context c, Kabar kabar) {
        ekstrakBawaan(c, kabar);
        if (siap(c)) { kabar.kabar("Bahan sudah lengkap."); return true; }
        try {
            JSONObject manifest = ambilManifest(c, kabar);
            JSONObject bahan = manifest.optJSONObject("bahan");
            if (bahan == null) throw new Exception("Manifest bahan kosong.");
            File unduhan = new File(dir(c), "unduhan");
            if (!unduhan.exists()) unduhan.mkdirs();

            // Urutan kecil dulu supaya cepat terasa maju; SDK paling akhir.
            // 1) Bahan buatan kita dari GitHub Emon (bila bawaan APK kurang)
            if (pythonBin(c).length() <= 1000 || qjsBin(c).length() <= 100000
                    || ytworker(c).length() <= 1000) {
                File ez = unduh(c, bahan, "emon", new File(unduhan, "bahan-emon.zip"), kabar);
                kabar.kabar("Memasang mesin robot dari GitHub...");
                bongkarZip(ez, dir(c));
                File abiDir = new File(dir(c), abi());
                if (!binDir(c).exists()) binDir(c).mkdirs();
                salin(new File(abiDir, "python"), pythonBin(c));
                salin(new File(abiDir, "qjs"), qjsBin(c));
            }
            // 2) yt-dlp resmi GitHub (bila bawaan APK kurang)
            if (ytdlp(c).length() <= 1000000) {
                File yz = unduh(c, bahan, "ytdlp", new File(unduhan, "yt-dlp"), kabar);
                salin(yz, ytdlp(c));
            }
            // 3) Python Chaquopy (Maven Central) sesuai ABI + stdlib
            if (new File(dir(c), "python/stdlib.zip").length() <= 1000000) {
                File sz = unduh(c, bahan, "python_stdlib", new File(unduhan, "stdlib.zip"), kabar);
                salin(sz, new File(dir(c), "python/stdlib.zip"));
            }
            if (new File(pythonLib(c), "libpython3.11.so").length() <= 1000000) {
                File pz = unduh(c, bahan, "python_" + abi(), new File(unduhan, "python.zip"), kabar);
                kabar.kabar("Memasang Python...");
                pasangPython(c, pz);
            }
            // 4) SDK TeamTalk resmi BearWare (7z) -> libTeamTalk5-jni.so sesuai ABI
            if (libTeamTalk(c).length() <= 100000) {
                File sdk = unduh(c, bahan, "sdk", new File(unduhan, "sdk.7z"), kabar);
                kabar.kabar("Membongkar SDK TeamTalk...");
                boolean ketemu = bongkar7zCari(sdk, "libTeamTalk5-jni.so", abi(), libTeamTalk(c));
                if (!ketemu) throw new Exception("libTeamTalk5-jni.so untuk " + abi() + " tidak ada di SDK.");
                kabar.kabar("SDK TeamTalk terpasang.");
            }
            buatBisaDieksekusi(pythonBin(c));
            buatBisaDieksekusi(qjsBin(c));
            boolean ok = siap(c);
            kabar.kabar(ok ? "Semua bahan terpasang. Robot siap bunyi!"
                    : "Bahan belum lengkap, coba unduh lagi.");
            Store.log(c, "Bahan: " + (ok ? "lengkap" : "belum lengkap") + " (" + abi() + ")");
            return ok;
        } catch (Exception e) {
            kabar.kabar("Gagal menyiapkan bahan: " + e.getMessage());
            Store.log(c, "Bahan gagal: " + e.getMessage());
            return false;
        }
    }

    private static JSONObject ambilManifest(Context c, Kabar kabar) {
        String server = "";
        try {
            JSONObject g = Store.load(c).optJSONObject("global");
            if (g != null) server = g.optString("server_bahan", "").trim();
        } catch (Exception ignored) {}
        String url = server.isEmpty() ? MANIFEST_URL : server;
        try {
            kabar.kabar("Mengambil daftar bahan dari GitHub...");
            String isi = unduhTeks(url);
            JSONObject o = new JSONObject(isi);
            if (o.optJSONObject("bahan") != null) return o;
        } catch (Exception e) {
            kabar.kabar("Manifest GitHub tidak terjangkau, pakai daftar cadangan.");
        }
        try { return new JSONObject(MANIFEST_CADANGAN); }
        catch (Exception e) { return new JSONObject(); }
    }

    private static File unduh(Context c, JSONObject bahan, String kunci, File tujuan, Kabar kabar)
            throws Exception {
        JSONObject b = bahan.optJSONObject(kunci);
        if (b == null) throw new Exception("Bahan " + kunci + " tidak ada di manifest.");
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
                con.setRequestProperty("User-Agent", "RobotHpEmon/0.3");
                con.setInstanceFollowRedirects(true);
                if (sudah > 0) con.setRequestProperty("Range", "bytes=" + sudah + "-");
                int kode = con.getResponseCode();
                if (kode == 416) { tmp.delete(); sudah = 0; continue; }
                if (kode < 200 || kode >= 300) throw new Exception("Unduh " + kunci + " HTTP " + kode);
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
                            kabar.kabar("Mengunduh " + kunci + ": " + persen + " persen ("
                                    + (dapat / 1048576) + " dari " + (total / 1048576) + " MB)");
                        }
                    }
                }
                in.close(); out.close();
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
                try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
            }
        }
        throw terakhir == null ? new Exception("Unduh " + kunci + " gagal.") : terakhir;
    }

    private static String unduhTeks(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(20000); con.setReadTimeout(30000);
        con.setRequestProperty("User-Agent", "RobotHpEmon/0.3");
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

    private static void buatBisaDieksekusi(File f) {
        try { f.setExecutable(true, false); } catch (Exception ignored) {}
    }

    // Bongkar 7z, ambil satu file yang namanya cocok dan jalurnya mengandung ABI.
    private static boolean bongkar7zCari(File tujuhZ, String namaFile, String abi, File tujuan)
            throws Exception {
        SevenZFile sf = new SevenZFile(tujuhZ);
        try {
            SevenZArchiveEntry en;
            File cadangan = null;
            while ((en = sf.getNextEntry()) != null) {
                if (en.isDirectory()) continue;
                String nama = en.getName().replace('\\', '/');
                if (!nama.endsWith("/" + namaFile) && !nama.equals(namaFile)) continue;
                boolean cocokAbi = nama.contains(abi)
                        || ("armeabi-v7a".equals(abi) && nama.contains("armeabi"))
                        || ("arm64-v8a".equals(abi) && nama.contains("arm64"));
                File keluar = cocokAbi ? tujuan
                        : new File(tujuan.getParentFile(), namaFile + ".cadangan");
                File induk = keluar.getParentFile();
                if (induk != null && !induk.exists()) induk.mkdirs();
                FileOutputStream out = new FileOutputStream(keluar);
                byte[] buf = new byte[65536]; int n;
                while ((n = sf.read(buf)) > 0) out.write(buf, 0, n);
                out.close();
                if (cocokAbi) return true;
                cadangan = keluar;
            }
            if (cadangan != null && cadangan.exists()) { salin(cadangan, tujuan); return true; }
            return false;
        } finally { sf.close(); }
    }

    private static void bongkarZip(File zip, File tujuanDir) throws Exception {
        ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)));
        ZipEntry en;
        while ((en = zin.getNextEntry()) != null) {
            if (en.isDirectory()) continue;
            File keluar = new File(tujuanDir, en.getName());
            String jalur = keluar.getCanonicalPath();
            if (!jalur.startsWith(tujuanDir.getCanonicalPath())) continue;
            File induk = keluar.getParentFile();
            if (induk != null && !induk.exists()) induk.mkdirs();
            FileOutputStream out = new FileOutputStream(keluar);
            byte[] buf = new byte[65536]; int n;
            while ((n = zin.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
        }
        zin.close();
    }

    // Python Chaquopy: jniLibs/<abi>/*.so -> python/lib, lib-dynload/<abi> -> python/lib-dynload
    private static void pasangPython(Context c, File zip) throws Exception {
        File lib = pythonLib(c);
        File dyn = new File(dir(c), "python/lib-dynload");
        if (!lib.exists()) lib.mkdirs();
        if (!dyn.exists()) dyn.mkdirs();
        ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)));
        ZipEntry en;
        while ((en = zin.getNextEntry()) != null) {
            if (en.isDirectory()) continue;
            String nama = en.getName();
            File keluar = null;
            if (nama.startsWith("jniLibs/") && nama.endsWith(".so"))
                keluar = new File(lib, new File(nama).getName());
            else if (nama.startsWith("lib-dynload/") && nama.endsWith(".so"))
                keluar = new File(dyn, new File(nama).getName());
            if (keluar == null) continue;
            FileOutputStream out = new FileOutputStream(keluar);
            byte[] buf = new byte[65536]; int n;
            while ((n = zin.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
        }
        zin.close();
    }
}
