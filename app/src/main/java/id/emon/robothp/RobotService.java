package id.emon.robothp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.net.wifi.WifiManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Map;

// Service robot: tiap server/robot bisa dihubungkan dan diputus sendiri-sendiri,
// seperti Alfia/Parekoy. Ketuk nama server di daftar = connect, ketuk lagi =
// disconnect. Keadaan tiap robot disimpan statis supaya daftar di layar utama
// selalu menampilkan status terbaru (terputus / menyambung / terhubung).
public class RobotService extends Service {
    public static final String AKSI_TOGGLE = "id.emon.robothp.TOGGLE";
    public static final String AKSI_SEMUA = "id.emon.robothp.SEMUA";
    public static final String AKSI_STOP_SEMUA = "id.emon.robothp.STOP_SEMUA";
    public static final String AKSI_BAHAN = "id.emon.robothp.BAHAN";
    public static final String AKSI_HAPUS = "id.emon.robothp.HAPUS";

    // Keadaan unduhan bahan, dibaca layar utama tiap detik supaya kemajuan
    // terdengar TalkBack, dan laporan gagal untuk pop up salin kegagalan.
    public static volatile String statusBahan = "";
    public static volatile int persenBahan = -1;
    public static volatile boolean bahanBerjalan = false;
    public static volatile String laporanGagal = "";
    public static volatile boolean gagalBelumDibaca = false;
    public static void catatGagal(String laporan) {
        laporanGagal = laporan == null ? "" : laporan;
        gagalBelumDibaca = true;
    }

    // indeks robot -> keadaan terakhir, dibaca MainActivity
    public static final Map<Integer, String> KEADAAN = new HashMap<Integer, String>();
    public static String keadaan(int idx) {
        String k = KEADAAN.get(idx);
        return k == null ? "terputus" : k;
    }
    public static boolean terhubung(int idx) {
        String k = keadaan(idx);
        return k.startsWith("terhubung") || k.equals("menyambung");
    }

    // Sesudah server nomor idx dihapus dari daftar, keadaan server di
    // bawahnya naik satu nomor supaya label daftar tetap cocok.
    public static void geserKeadaanSetelahHapus(int idx) {
        synchronized (KEADAAN) {
            KEADAAN.remove(idx);
            java.util.List<Integer> kunci = new java.util.ArrayList<Integer>(KEADAAN.keySet());
            java.util.Collections.sort(kunci);
            for (int k : kunci) {
                if (k > idx) KEADAAN.put(k - 1, KEADAAN.remove(k));
            }
        }
    }

    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    // Keadaan lock dibaca RobotEngine untuk log lagu, supaya laporan
    // membuktikan lock benar-benar dipegang saat lagu jalan.
    public static volatile boolean wakeDiPegang = false;
    public static volatile boolean wifiDiPegang = false;
    public static String statusLock() {
        return "WakeLock=" + (wakeDiPegang ? "dipegang" : "TIDAK dipegang")
                + ", WifiLock=" + (wifiDiPegang ? "dipegang" : "TIDAK dipegang");
    }
    private final Map<Integer, RobotEngine> mesin = new HashMap<Integer, RobotEngine>();
    private NotificationManager nm;
    private String teksTerakhir = "";
    private volatile boolean menyiapkanBahan = false;

    @Override public IBinder onBind(Intent i) { return null; }

    private void tampilNotifikasi(String teks) { tampilNotifikasi(teks, -1); }
    private void tampilNotifikasi(String teks, int persen) {
        String kunci = teks + "|" + persen;
        if (kunci.equals(teksTerakhir)) return;
        teksTerakhir = kunci;
        String ch = "robot";
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            nm.createNotificationChannel(
                    new NotificationChannel(ch, "Robot HP", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, ch) : new Notification.Builder(this);
        b.setContentTitle("Robot HP Emon")
                .setContentText(teks)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(pi)
                .setOngoing(true);
        if (persen >= 0) b.setProgress(100, persen, false);
        Notification n = b.build();
        startForeground(1, n);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        tampilNotifikasi("Robot HP siap.");
        // Lock pengunci supaya lagu tidak berhenti di tengah: CPU
        // jangan tidur (WakeLock) dan radio WiFi jangan tidur
        // (WifiLock, keluhan Emon 15 Des 2026 07.49 lagu berhenti
        // sendiri). Dipegang selama service hidup, dicek ulang tiap
        // perintah masuk, dilepas hanya saat service mati.
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            if (wake == null) {
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "robothp:robot");
                wake.setReferenceCounted(false);
            }
            if (!wake.isHeld()) wake.acquire();
            wakeDiPegang = wake.isHeld();
        }
        try {
            WifiManager wm = (WifiManager) getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                if (wifi == null) {
                    wifi = wm.createWifiLock(
                            WifiManager.WIFI_MODE_FULL_HIGH_PERF, "robothp:wifi");
                    wifi.setReferenceCounted(false);
                }
                if (!wifi.isHeld()) wifi.acquire();
                wifiDiPegang = wifi.isHeld();
            }
        } catch (Throwable e) {
            wifiDiPegang = false;
            Store.log(this, "WifiLock gagal dipegang: " + e.getMessage());
        }
        String aksi = intent == null ? AKSI_SEMUA : intent.getAction();
        if (AKSI_STOP_SEMUA.equals(aksi)) {
            stopSemua();
            tampilNotifikasi("Semua robot terputus.");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (AKSI_BAHAN.equals(aksi)) {
            new Thread(new Runnable() { public void run() {
                boolean ok = bahanSiap();
                statusBahan = ok ? "Bahan lengkap, robot siap bunyi. Ketuk dua kali nama server untuk menghubungkan."
                        : "Bahan gagal diunduh. Pop up kegagalan tampil, ketuk Salin kegagalan lalu kirim ke Luna.";
                tampilNotifikasi(statusBahan);
            }}).start();
            return START_STICKY;
        }
        if (AKSI_HAPUS.equals(aksi)) {
            hapusIndeks(intent.getIntExtra("indeks", -1));
            return START_STICKY;
        }
        if (AKSI_TOGGLE.equals(aksi)) {
            final int idx = intent.getIntExtra("indeks", 0);
            if (mesin.containsKey(idx)) {
                putus(idx);
            } else {
                KEADAAN.put(idx, "menyambung");
                new Thread(new Runnable() { public void run() { sambung(idx); } }).start();
            }
            return START_STICKY;
        }
        // AKSI_SEMUA: hubungkan semua robot aktif
        new Thread(new Runnable() { public void run() {
            try {
                JSONObject root = Store.load(RobotService.this);
                JSONArray robots = root.optJSONArray("robots");
                if (robots != null) for (int i = 0; i < robots.length(); i++) {
                    JSONObject r = robots.optJSONObject(i);
                    if (r == null || !r.optBoolean("aktif", true)) continue;
                    if (!mesin.containsKey(i)) sambung(i);
                }
            } catch (Exception e) {
                Store.log(RobotService.this, "Service error: " + e.getMessage());
            }
        }}).start();
        return START_STICKY;
    }

    private synchronized boolean bahanSiap() {
        if (Bahan.siap(this)) { statusBahan = "Bahan sudah lengkap."; persenBahan = 100; return true; }
        bahanBerjalan = true;
        try {
            boolean ok = Bahan.pastikan(this, new Bahan.Kabar() {
                public void kabar(String s) {
                    statusBahan = s;
                    Store.log(RobotService.this, s);
                    tampilNotifikasi(s, persenBahan);
                }
                public void persen(int persen, long dapat, long total) {
                    persenBahan = persen;
                }
            });
            if (ok) persenBahan = 100;
            return ok;
        } finally { bahanBerjalan = false; }
    }

    private void sambung(final int idx) {
        try {
            JSONObject root = Store.load(this);
            JSONArray robots = root.optJSONArray("robots");
            JSONObject r = robots == null ? null : robots.optJSONObject(idx);
            if (r == null) { KEADAAN.put(idx, "terputus"); return; }
            String nama = r.optString("nama", "Robot");
            if (r.optString("host", "").trim().isEmpty()) {
                KEADAAN.put(idx, "terputus");
                catatGagal(Gagal.simpan(this, "menghubungkan robot " + nama,
                        new Exception("Alamat server masih kosong."),
                        "Isi alamat server di pengaturan atau impor dokumen .tt/.json."));
                tampilNotifikasi(nama + ": alamat server kosong.");
                return;
            }
            if (!bahanSiap()) {
                KEADAAN.put(idx, "terputus");
                tampilNotifikasi("Bahan gagal diunduh. Buka aplikasi, pop up kegagalan tampil untuk disalin.");
                return;
            }
            synchronized (mesin) {
                if (mesin.containsKey(idx)) return;
                RobotEngine e = new RobotEngine(this, r);
                pasangPendengar(e, idx);
                mesin.put(idx, e);
                KEADAAN.put(idx, "menyambung");
                e.mulai();
            }
            Store.log(this, nama + " dihubungkan.");
        } catch (Exception e) {
            KEADAAN.put(idx, "terputus");
            catatGagal(Gagal.simpan(this, "menghubungkan robot nomor " + (idx + 1), e, ""));
        }
    }

    private void pasangPendengar(RobotEngine e, final int idx) {
        e.setPendengar(new RobotEngine.Pendengar() {
            public void berubah(String namaRobot, String keadaan) {
                KEADAAN.put(idx, keadaan);
                tampilNotifikasi(namaRobot + ": " + keadaan);
            }
        });
    }

    // Server dihapus dari daftar saat ada robot jalan: putus robot itu,
    // lalu mesin server di bawahnya digeser naik satu nomor (pendengarnya
    // dipasang ulang dengan nomor baru) supaya ketuk connect/disconnect
    // dan label keadaan tetap menunjuk robot yang benar.
    private void hapusIndeks(int idx) {
        if (idx < 0) return;
        synchronized (mesin) {
            RobotEngine e = mesin.remove(idx);
            if (e != null) e.berhenti();
            java.util.List<Integer> kunci = new java.util.ArrayList<Integer>(mesin.keySet());
            java.util.Collections.sort(kunci);
            for (int k : kunci) {
                if (k > idx) {
                    RobotEngine geser = mesin.remove(k);
                    mesin.put(k - 1, geser);
                    pasangPendengar(geser, k - 1);
                }
            }
        }
        geserKeadaanSetelahHapus(idx);
        Store.log(this, "Server nomor " + (idx + 1) + " dihapus dari daftar.");
        tampilNotifikasi(mesin.isEmpty() ? "Semua robot terputus."
                : mesin.size() + " robot terhubung.");
        if (mesin.isEmpty()) stopSelf();
    }

    private void putus(int idx) {
        RobotEngine e;
        synchronized (mesin) { e = mesin.remove(idx); }
        if (e != null) e.berhenti();
        KEADAAN.put(idx, "terputus");
        Store.log(this, "Robot nomor " + (idx + 1) + " diputus.");
        tampilNotifikasi(mesin.isEmpty() ? "Semua robot terputus."
                : mesin.size() + " robot terhubung.");
        if (mesin.isEmpty()) stopSelf();
    }

    private void stopSemua() {
        synchronized (mesin) {
            for (Map.Entry<Integer, RobotEngine> en : mesin.entrySet()) {
                en.getValue().berhenti();
                KEADAAN.put(en.getKey(), "terputus");
            }
            mesin.clear();
        }
    }

    @Override public void onDestroy() {
        stopSemua();
        Store.log(this, "Service robot berhenti.");
        if (wake != null && wake.isHeld()) wake.release();
        if (wifi != null && wifi.isHeld()) wifi.release();
        wakeDiPegang = false;
        wifiDiPegang = false;
        super.onDestroy();
    }
}
