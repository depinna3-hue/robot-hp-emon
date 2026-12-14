package id.emon.robothp;

import android.content.Context;
import android.os.Build;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

// Laporan kegagalan yang bisa disalin Emon dan dikirim ke Luna.
// Isinya sebab persisnya: tahap apa, di mana, HTTP berapa, HP apa,
// ruang kosong berapa, dan log terakhir. TIDAK PERNAH berisi kata sandi.
public class Gagal {
    public static File file(Context c) { return new File(c.getFilesDir(), "kegagalan-terakhir.txt"); }

    public static synchronized String simpan(Context c, String tahap, Throwable e, String rincian) {
        StringBuilder sb = new StringBuilder();
        sb.append("LAPORAN KEGAGALAN ROBOT HP EMON\n");
        sb.append("Waktu: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())).append("\n");
        sb.append("Versi aplikasi: ").append(Update.versiNama(c))
          .append(" (kode ").append(Update.versiKode(c)).append(")\n");
        sb.append("HP: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
          .append(", Android ").append(Build.VERSION.RELEASE)
          .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Arsitektur: ").append(Bahan.abi()).append("\n");
        try {
            long bebas = c.getFilesDir().getFreeSpace() / 1048576;
            sb.append("Ruang kosong penyimpanan aplikasi: ").append(bebas).append(" MB\n");
        } catch (Exception ignored) {}
        sb.append("Tahap gagal: ").append(tahap).append("\n");
        if (rincian != null && !rincian.isEmpty()) sb.append("Rincian: ").append(sensor(rincian)).append("\n");
        if (e != null) {
            sb.append("Sebab: ").append(e.getClass().getSimpleName());
            if (e.getMessage() != null) sb.append(": ").append(sensor(e.getMessage()));
            sb.append("\n");
            StackTraceElement[] st = e.getStackTrace();
            if (st != null) for (int i = 0; i < Math.min(st.length, 8); i++)
                sb.append("  di ").append(st[i].toString()).append("\n");
            Throwable sebab = e.getCause();
            if (sebab != null && sebab != e)
                sb.append("Penyebab bawahnya: ").append(sebab.getClass().getSimpleName())
                  .append(": ").append(sensor(sebab.getMessage())).append("\n");
        }
        sb.append("Keadaan bahan: ").append(Bahan.ringkasan(c)).append("\n");
        sb.append("--- Log terakhir ---\n");
        String log = Store.readLog(c);
        String[] baris = log.split("\n");
        int mulai = Math.max(0, baris.length - 30);
        for (int i = mulai; i < baris.length; i++) sb.append(sensor(baris[i])).append("\n");
        String isi = sensor(sb.toString());
        try {
            FileOutputStream out = new FileOutputStream(file(c));
            out.write(isi.getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Exception ignored) {}
        Store.log(c, "GAGAL [" + tahap + "] " + (e == null ? rincian : e.getMessage()));
        return isi;
    }

    // Laporan segar untuk tombol Salin/Lihat kegagalan terakhir.
    // v0.14 (keluhan Emon 15 Des 2026 pagi): dulu tombol salin cuma membaca
    // file kegagalan-terakhir.txt, jadi sesudah pembaruan terpasang yang
    // tersalin tetap laporan LAMA versi sebelumnya (01.04, v0.10) selama
    // belum ada kegagalan baru yang menimpanya. Sekarang laporan selalu
    // dibuat SEKARANG saat tombol diketuk: waktu dan versi paling atas
    // selalu yang terbaru, log terakhir yang terbaru, dan kegagalan lama
    // (kalau masih ada) hanya tampil sebagai sub-bagian berlabel jelas.
    public static String laporanSegar(Context c) {
        return diagnostik(c);
    }

    // Buang laporan kegagalan dari versi aplikasi lain. Laporan v0.10
    // tidak relevan lagi sesudah v0.14 terpasang dan cuma membingungkan
    // saat disalin. Dipanggil tiap aplikasi dibuka.
    public static synchronized void bersihkanBilaVersiBerubah(Context c) {
        try {
            String isi = baca(c);
            if (isi.isEmpty()) return;
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\\(kode (\\d+)\\)").matcher(isi);
            int kodeLaporan = m.find() ? Integer.parseInt(m.group(1)) : -1;
            int kodeSekarang = Update.versiKode(c);
            if (kodeLaporan != kodeSekarang) {
                hapus(c);
                Store.log(c, "Laporan kegagalan lama versi kode " + kodeLaporan
                        + " dibuang sesudah pembaruan ke versi kode " + kodeSekarang
                        + ", supaya salinan berikutnya laporan terbaru.");
            }
        } catch (Exception ignored) {}
    }

    // Kegagalan lama sudah teratasi (login berhasil / lagu bunyi):
    // buang laporannya supaya tidak tersalin lagi sebagai laporan lama.
    public static synchronized void hapus(Context c) {
        try { file(c).delete(); } catch (Exception ignored) {}
        RobotService.laporanGagal = "";
    }

    // Laporan diagnostik selalu bisa disalin walau belum ada kegagalan
    // tercatat, supaya Emon tidak pernah ketemu jalan buntu. Tanpa kata sandi.
    public static String diagnostik(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("LAPORAN TERBARU ROBOT HP EMON\n");
        sb.append("Catatan: laporan ini dibuat sekarang saat tombol salin diketuk, bukan laporan lama.\n");
        sb.append("Waktu: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())).append("\n");
        sb.append("Versi aplikasi: ").append(Update.versiNama(c))
          .append(" (kode ").append(Update.versiKode(c)).append(")\n");
        sb.append("HP: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
          .append(", Android ").append(Build.VERSION.RELEASE)
          .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Arsitektur: ").append(Bahan.abi()).append("\n");
        try {
            long bebas = c.getFilesDir().getFreeSpace() / 1048576;
            sb.append("Ruang kosong penyimpanan aplikasi: ").append(bebas).append(" MB\n");
        } catch (Exception ignored) {}
        sb.append("Keadaan bahan: ").append(Bahan.ringkasan(c)).append("\n");
        sb.append("Status bahan terakhir: ").append(RobotService.statusBahan).append("\n");
        try {
            org.json.JSONArray robots = Store.load(c).optJSONArray("robots");
            if (robots != null) for (int i = 0; i < robots.length(); i++) {
                org.json.JSONObject r = robots.optJSONObject(i);
                if (r == null) continue;
                sb.append("Robot ").append(i + 1).append(": ")
                  .append(r.optString("nama", "Robot"))
                  .append(", server ").append(sensor(r.optString("host", "")))
                  .append(":").append(r.optInt("tcpport", 0))
                  .append(", channel ").append(r.optString("channel", ""))
                  .append(", username ").append(r.optString("username", "").isEmpty() ? "KOSONG" : "terisi")
                  .append(", kata sandi ").append(r.optString("password", "").isEmpty() ? "KOSONG" : "terisi")
                  .append(", keadaan ").append(RobotService.keadaan(i)).append("\n");
            }
        } catch (Exception ignored) {}
        String gagal = baca(c);
        if (!gagal.isEmpty())
            sb.append("--- Kegagalan terakhir tercatat (bisa jadi sudah lama, lihat waktu di dalamnya) ---\n")
              .append(gagal);
        else
            sb.append("Kegagalan terakhir tercatat: tidak ada. Kalau ada yang gagal, sebabnya ada di log terakhir di bawah.\n");
        sb.append("--- Log terakhir ---\n");
        String[] baris = Store.readLog(c).split("\n");
        int mulai = Math.max(0, baris.length - 40);
        for (int i = mulai; i < baris.length; i++) sb.append(sensor(baris[i])).append("\n");
        return sensor(sb.toString());
    }

    // Sensor kata sandi apa pun bentuknya, termasuk yang nyangkut di XML
    // mentah profil rusak lama. Laporan tidak pernah berisi kata sandi.
    public static String sensor(String s) {
        if (s == null) return "";
        return s.replaceAll("(?is)<(password|chanpassword|channelpassword)(\\s[^>]*)?>.*?</\\1>",
                        "<$1>***</$1>");
    }

    public static String baca(Context c) {
        try {
            File f = file(c);
            if (!f.exists() || f.length() == 0) return "";
            byte[] b = new byte[(int) Math.min(f.length(), 30000)];
            FileInputStream in = new FileInputStream(f);
            int total = 0, n;
            while (total < b.length && (n = in.read(b, total, b.length - total)) > 0)
                total += n;
            in.close();
            return total > 0 ? new String(b, 0, total, StandardCharsets.UTF_8) : "";
        } catch (Exception e) { return ""; }
    }
}
