package id.emon.robothp;

import android.content.Context;
import android.content.pm.PackageInfo;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

// Pembaruan otomatis saat aplikasi dibuka: cek daftar bahan di GitHub Emon,
// kalau ada versi aplikasi lebih baru, APK-nya diunduh otomatis (kemajuan
// persen tampil dan dibacakan), SHA-256 dicek, lalu pop up Pasang tampil.
// Android mewajibkan pengguna mengetuk Pasang sekali, tidak bisa diam-diam.
public class Update {
    public interface Kabar {
        void kabar(String s);
        void persen(int persen);
        void siapPasang(File apk, String versiBaru, String catatan);
        void tidakAda(String pesan);
        void gagal(String laporan);
    }

    public static int versiKode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) { return 0; }
    }
    public static String versiNama(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (Exception e) { return "?"; }
    }

    public static File fileApk(Context c) {
        File d = new File(c.getFilesDir(), "update");
        if (!d.exists()) d.mkdirs();
        return new File(d, "RobotHpEmon.apk");
    }

    private static volatile boolean berjalan = false;

    // Jalan di utas latar. otomatis=true: unduh langsung bila ada yang baru.
    public static void cek(final Context ctx, final boolean otomatis, final Kabar kabar) {
        if (berjalan) { kabar.kabar("Pengecekan pembaruan sedang berjalan."); return; }
        berjalan = true;
        new Thread(new Runnable() { public void run() {
            try { cekDiLatar(ctx.getApplicationContext(), otomatis, kabar); }
            finally { berjalan = false; }
        }}).start();
    }

    private static void cekDiLatar(Context c, boolean otomatis, Kabar kabar) {
        String tahap = "mengecek pembaruan aplikasi dari GitHub";
        try {
            String server = "";
            try {
                JSONObject g = Store.load(c).optJSONObject("global");
                if (g != null) server = g.optString("server_bahan", "").trim();
            } catch (Exception ignored) {}
            String url = server.isEmpty() ? Bahan.MANIFEST_URL : server;
            kabar.kabar("Mengecek pembaruan aplikasi...");
            JSONObject manifest = new JSONObject(unduhTeks(url));
            JSONObject apk = manifest.optJSONObject("apk");
            if (apk == null) { kabar.tidakAda("Belum ada info pembaruan aplikasi di GitHub."); return; }
            int kodeBaru = apk.optInt("versionCode", 0);
            String versiBaru = apk.optString("versi", "");
            String catatan = apk.optString("catatan", "");
            int kodeSaya = versiKode(c);
            if (kodeBaru <= kodeSaya) {
                kabar.tidakAda("Aplikasi sudah versi terbaru " + versiNama(c) + ".");
                return;
            }
            String urlApk = apk.optString("url", "");
            String sha = apk.optString("sha256", "");
            if (urlApk.isEmpty()) throw new Exception("Alamat unduhan pembaruan kosong di daftar bahan.");
            if (!otomatis) {
                kabar.kabar("Ada pembaruan versi " + versiBaru + ", mengunduh otomatis...");
            }
            tahap = "mengunduh pembaruan aplikasi versi " + versiBaru;
            File tujuan = fileApk(c);
            if (tujuan.exists() && !sha.isEmpty() && sha.equals(Bahan.sha256(tujuan))) {
                kabar.kabar("Pembaruan versi " + versiBaru + " sudah terunduh.");
                kabar.siapPasang(tujuan, versiBaru, catatan);
                return;
            }
            unduhApk(urlApk, tujuan, kabar);
            if (!sha.isEmpty() && !sha.equals(Bahan.sha256(tujuan))) {
                tujuan.delete();
                throw new Exception("SHA-256 pembaruan tidak cocok, unduhan rusak. Coba lagi.");
            }
            Store.log(c, "Pembaruan versi " + versiBaru + " terunduh, siap dipasang.");
            kabar.siapPasang(tujuan, versiBaru, catatan);
        } catch (Exception e) {
            String laporan = Gagal.simpan(c, tahap, e, "");
            kabar.gagal(laporan);
        }
    }

    private static void unduhApk(String url, File tujuan, Kabar kabar) throws Exception {
        File tmp = new File(tujuan.getParentFile(), tujuan.getName() + ".tmp");
        Exception terakhir = null;
        for (int percobaan = 1; percobaan <= 4; percobaan++) {
            try {
                long sudah = tmp.exists() ? tmp.length() : 0;
                HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                con.setConnectTimeout(30000); con.setReadTimeout(120000);
                con.setRequestProperty("User-Agent", "RobotHpEmon/" + "update");
                con.setInstanceFollowRedirects(true);
                if (sudah > 0) con.setRequestProperty("Range", "bytes=" + sudah + "-");
                int kode = con.getResponseCode();
                if (kode == 416) { tmp.delete(); continue; }
                if (kode < 200 || kode >= 300)
                    throw new Exception("Unduh pembaruan dari " + url + " dijawab HTTP " + kode);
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
                            kabar.persen(persen);
                            kabar.kabar("Mengunduh pembaruan aplikasi: " + persen + " persen ("
                                    + (dapat / 1024) + " dari " + (total / 1024) + " KB)");
                        }
                    }
                }
                in.close(); out.close();
                if (total > 0 && dapat < total)
                    throw new Exception("Unduhan pembaruan putus di " + dapat + " dari " + total + " byte.");
                if (tujuan.exists()) tujuan.delete();
                if (!tmp.renameTo(tujuan)) throw new Exception("Tidak bisa menyimpan file pembaruan.");
                return;
            } catch (Exception e) {
                terakhir = e;
                kabar.kabar("Unduh pembaruan putus (" + e.getMessage() + "), coba lagi, dilanjutkan tidak dari awal.");
                try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
            }
        }
        throw terakhir == null ? new Exception("Unduh pembaruan gagal.") : terakhir;
    }

    private static String unduhTeks(String url) throws Exception {
        // Anti-cache: raw.githubusercontent menyimpan manifest 300 detik di CDN.
        // Tanpa penanda waktu ini, aplikasi yang dibuka sesaat sesudah versi
        // baru rilis membaca manifest lama dan mengira sudah versi terbaru.
        String segar = url + (url.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis();
        HttpURLConnection con = (HttpURLConnection) new URL(segar).openConnection();
        con.setConnectTimeout(20000); con.setReadTimeout(30000);
        con.setUseCaches(false);
        con.setRequestProperty("Cache-Control", "no-cache");
        con.setRequestProperty("Pragma", "no-cache");
        con.setRequestProperty("User-Agent", "RobotHpEmon/update");
        int kode = con.getResponseCode();
        if (kode < 200 || kode >= 300) throw new Exception("HTTP " + kode + " dari " + url);
        InputStream in = con.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
