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

    private PowerManager.WakeLock wake;
    private final Map<Integer, RobotEngine> mesin = new HashMap<Integer, RobotEngine>();
    private NotificationManager nm;
    private String teksTerakhir = "";
    private volatile boolean menyiapkanBahan = false;

    @Override public IBinder onBind(Intent i) { return null; }

    private void tampilNotifikasi(String teks) {
        if (teks.equals(teksTerakhir)) return;
        teksTerakhir = teks;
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
        Notification n = b.setContentTitle("Robot HP Emon")
                .setContentText(teks)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        startForeground(1, n);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        tampilNotifikasi("Robot HP siap.");
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && wake == null) {
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "robothp:robot");
            wake.acquire();
        }
        String aksi = intent == null ? AKSI_SEMUA : intent.getAction();
        if (AKSI_STOP_SEMUA.equals(aksi)) {
            stopSemua();
            tampilNotifikasi("Semua robot terputus.");
            stopSelf();
            return START_NOT_STICKY;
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
        if (Bahan.siap(this)) return true;
        if (menyiapkanBahan) {
            // Tunggu unduhan bahan yang sedang jalan (dari layar utama/service lain)
            for (int i = 0; i < 600 && !Bahan.siap(this); i++) {
                try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
            }
            return Bahan.siap(this);
        }
        menyiapkanBahan = true;
        try {
            return Bahan.pastikan(this, new Bahan.Kabar() {
                public void kabar(String s) {
                    Store.log(RobotService.this, s);
                    tampilNotifikasi(s);
                }
            });
        } finally { menyiapkanBahan = false; }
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
                Store.log(this, nama + ": alamat server masih kosong, isi di pengaturan atau impor dokumen.");
                tampilNotifikasi(nama + ": alamat server kosong.");
                return;
            }
            if (!bahanSiap()) {
                KEADAAN.put(idx, "terputus");
                tampilNotifikasi("Bahan belum lengkap. Buka aplikasi, unduhan lanjut otomatis.");
                return;
            }
            synchronized (mesin) {
                if (mesin.containsKey(idx)) return;
                RobotEngine e = new RobotEngine(this, r);
                e.setPendengar(new RobotEngine.Pendengar() {
                    public void berubah(String namaRobot, String keadaan) {
                        KEADAAN.put(idx, keadaan);
                        tampilNotifikasi(namaRobot + ": " + keadaan);
                    }
                });
                mesin.put(idx, e);
                KEADAAN.put(idx, "menyambung");
                e.mulai();
            }
            Store.log(this, nama + " dihubungkan.");
        } catch (Exception e) {
            KEADAAN.put(idx, "terputus");
            Store.log(this, "Sambung error: " + e.getMessage());
        }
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
        super.onDestroy();
    }
}
