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
import java.util.ArrayList;
import java.util.List;

public class RobotService extends Service {
    private PowerManager.WakeLock wake;
    private volatile boolean jalan = false;
    private final List<RobotEngine> mesin = new ArrayList<RobotEngine>();
    private NotificationManager nm;
    private String teksTerakhir = "";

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
        tampilNotifikasi("Menyiapkan robot...");
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && wake == null) {
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "robothp:robot");
            wake.acquire();
        }
        if (!jalan) {
            jalan = true;
            new Thread(new Runnable() { public void run() { kerja(); } }).start();
        }
        return START_STICKY;
    }

    private void kerja() {
        Store.log(this, "Service robot mulai.");
        // Bahan (SDK TeamTalk, yt-dlp, Python, mesin) diunduh otomatis,
        // kemajuannya tampil di notifikasi dan log.
        boolean siap = Bahan.pastikan(this, new Bahan.Kabar() {
            public void kabar(String s) {
                Store.log(RobotService.this, s);
                tampilNotifikasi(s);
            }
        });
        if (!siap) {
            tampilNotifikasi("Bahan belum lengkap. Buka aplikasi untuk unduh lagi.");
            jalan = false;
            return;
        }
        try {
            JSONObject root = Store.load(this);
            JSONArray robots = root.optJSONArray("robots");
            int hidup = 0;
            if (robots != null) for (int i = 0; i < robots.length(); i++) {
                JSONObject r = robots.optJSONObject(i);
                if (r == null || !r.optBoolean("aktif", true)) continue;
                if (r.optString("host", "").trim().isEmpty()) {
                    Store.log(this, r.optString("nama", "Robot") + ": host kosong, lewati.");
                    continue;
                }
                RobotEngine e = new RobotEngine(this, r);
                mesin.add(e);
                e.mulai();
                hidup++;
            }
            tampilNotifikasi(hidup > 0
                    ? hidup + " robot jalan. Kirim h ke robot untuk perintah."
                    : "Tidak ada robot aktif. Isi host dulu di pengaturan.");
            Store.log(this, hidup + " robot dinyalakan.");
        } catch (Exception e) {
            Store.log(this, "Service error: " + e.getMessage());
            tampilNotifikasi("Robot error: " + e.getMessage());
        }
    }

    @Override public void onDestroy() {
        jalan = false;
        for (RobotEngine e : mesin) e.berhenti();
        mesin.clear();
        Store.log(this, "Service robot berhenti.");
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }
}
