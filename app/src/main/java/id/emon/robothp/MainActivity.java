package id.emon.robothp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.Manifest;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {
    private JSONObject root;
    private int dipilih = 0;
    private LinearLayout layar;
    private ScrollView gulirLayar;
    private TextView judulPengaturan;
    private TextView status;
    private final Map<String, EditText> kolom = new LinkedHashMap<String, EditText>();
    private final Map<String, CheckBox> centang = new LinkedHashMap<String, CheckBox>();
    private static final int REQ_IMPOR = 41;
    private static final int REQ_IZIN = 42;
    private final java.util.List<Button> tombolServer = new ArrayList<Button>();
    private final Handler penyegar = new Handler();
    private int persenDiumumkan = -1;
    private boolean popupGagalTampil = false;
    private final Runnable segarkan = new Runnable() { public void run() {
        segarkanDaftarServer();
        segarkanStatusBahan();
        if (RobotService.gagalBelumDibaca && !popupGagalTampil) {
            RobotService.gagalBelumDibaca = false;
            String laporan = RobotService.laporanGagal;
            if (laporan == null || laporan.isEmpty()) laporan = Gagal.baca(MainActivity.this);
            if (!laporan.isEmpty()) tampilPopupGagal(laporan);
        }
        penyegar.postDelayed(this, 1000);
    }};

    private String statusBahanTerakhir = "";
    private void segarkanStatusBahan() {
        String st = RobotService.statusBahan;
        // Hanya terapkan bila berubah: dulu status bahan lama ditimpakan lagi
        // tiap detik sehingga kabar pembaruan tidak pernah terbaca TalkBack.
        if (st != null && !st.isEmpty() && status != null
                && !st.equals(statusBahanTerakhir)) {
            statusBahanTerakhir = st;
            status.setText(st);
        }
        int persen = RobotService.persenBahan;
        if (RobotService.bahanBerjalan && persen >= 0 && persen % 5 == 0
                && persen != persenDiumumkan && status != null) {
            persenDiumumkan = persen;
            status.announceForAccessibility("Mengunduh bahan " + persen + " persen");
        }
    }

    // Pop up kegagalan: sebab persisnya tampil, ada tombol Salin kegagalan
    // supaya Emon bisa menempel dan mengirimnya ke Luna tanpa menebak-nebak.
    private void tampilPopupGagal(final String laporan) {
        if (isFinishing()) return;
        popupGagalTampil = true;
        TextView isi = new TextView(this);
        isi.setText(laporan);
        isi.setTextIsSelectable(true);
        isi.setContentDescription(laporan);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        isi.setPadding(pad, pad, pad, pad);
        ScrollView gulir = new ScrollView(this);
        gulir.addView(isi);
        new AlertDialog.Builder(this)
                .setTitle("Gagal. Ini sebab persisnya")
                .setView(gulir)
                .setPositiveButton("Salin kegagalan", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { salinKegagalan(laporan); }
                })
                .setNeutralButton("Coba lagi", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { unduhBahanOtomatis(); }
                })
                .setNegativeButton("Tutup", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    public void onDismiss(DialogInterface d) { popupGagalTampil = false; }
                })
                .show();
        if (status != null) status.announceForAccessibility(
                "Gagal. Pop up kegagalan tampil. Ketuk Salin kegagalan lalu kirim ke Luna.");
    }

    private void salinKegagalan(String laporan) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Kegagalan Robot HP Emon", laporan));
        // Sebut waktu + versi yang tersalin supaya Emon dengar sendiri
        // ini laporan terbaru, bukan laporan lama (keluhan 15 Des 2026).
        String jam = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
        pesan("Laporan terbaru tersalin jam " + jam + ", versi aplikasi "
                + Update.versiNama(this) + ". Tempel dan kirim ke Luna ya.");
    }

    // key, label, jenis: t=teks n=angka p=sandi
    private static final String[][] KOLOM_ROBOT = {
        {"nama", "Nama robot", "t"},
        {"host", "Alamat server TeamTalk (host)", "t"},
        {"tcpport", "Port TCP", "n"},
        {"udpport", "Port UDP", "n"},
        {"username", "Username akun robot", "t"},
        {"password", "Kata sandi akun robot", "p"},
        {"nickname", "Nickname robot di server", "t"},
        {"status", "Status robot", "t"},
        {"channel", "Channel tujuan, contoh /gudang bot/", "t"},
        {"chanpasswd", "Kata sandi channel (kosongkan bila tidak ada)", "p"},
        {"admins", "Admin robot, pisahkan koma, contoh maca", "t"},
        {"volume", "Volume 0 sampai 200, 100 normal", "n"},
        {"autoplay_mode", "Mode autoplay: mix atau artist", "t"},
        {"sumber", "Sumber lagu: yt atau ytm", "t"},
        {"welcome", "Pesan sambutan, {name} untuk nama orang", "t"},
        {"filter_kata", "Filter kata terlarang, pisahkan koma", "t"},
        {"cookies_file", "Nama file cookies YouTube (bila ada)", "t"},
        {"proxy", "Proxy (kosongkan bila tidak pakai)", "t"},
        {"server_restart_url", "Tautan restart server untuk perintah rss (kosongkan bila tidak ada)", "t"},
        {"crossfade_detik", "Crossfade antar lagu, detik", "n"},
        {"tts_bahasa", "Bahasa suara TTS, contoh id-ID", "t"},
        {"tts_suara", "Nama suara TTS (kosongkan untuk bawaan)", "t"},
    };
    private static final String[][] CENTANG_ROBOT = {
        {"aktif", "Robot ini aktif"},
        {"autoplay", "Autoplay nyala"},
        {"hasil_pencarian", "Hasil pencarian bernomor (mati = langsung putar hasil pertama)"},
        {"kunci_admin_saja", "Kunci: hanya admin yang bisa pakai robot"},
        {"auto_join", "Gabung otomatis ke channel teramai (aj)"},
        {"follow", "Ikuti admin pindah channel (fw)"},
        {"ducking", "Musik mengecil saat ada yang bicara (ducking)"},
    };
    private static final String[][] KOLOM_GLOBAL = {
        {"bahasa", "Bahasa aplikasi: id atau en", "t"},
        {"server_bahan", "Alamat server bahan unduhan otomatis (manifest)", "t"},
    };
    private static final String[][] CENTANG_GLOBAL = {
        {"mode_gelap", "Mode gelap"},
        {"update_beta", "Terima update beta"},
        {"cek_update_otomatis", "Cek update otomatis"},
        {"autostart", "Mulai otomatis saat HP menyala"},
        {"abaikan_baterai", "Minta abaikan penghemat baterai"},
        {"notifikasi", "Notifikasi robot"},
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // Laporan kegagalan dari versi lama dibuang: sesudah pembaruan
        // terpasang, salinan harus laporan versi sekarang, bukan yang lama.
        Gagal.bersihkanBilaVersiBerubah(this);
        root = Store.load(this);
        ScrollView gulir = new ScrollView(this);
        gulirLayar = gulir;
        layar = new LinearLayout(this);
        layar.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layar.setPadding(pad, pad, pad, pad);
        gulir.addView(layar);
        setContentView(gulir);
        gambar();
        penyegar.postDelayed(segarkan, 1000);
        // Izin diminta otomatis begitu aplikasi dibuka (penyimpanan, notifikasi,
        // mikrofon). Sesudah dijawab, bahan diunduh otomatis seperti Alfia.
        mintaIzinLaluUnduh();
        // Pembaruan aplikasi dicek dan diunduh otomatis begitu aplikasi
        // dibuka (bisa dimatikan di pengaturan umum). Kalau ada versi baru,
        // pop up Pasang tampil; Android mewajibkan ketuk Pasang sekali.
        JSONObject g0 = root.optJSONObject("global");
        if (g0 == null || g0.optBoolean("cek_update_otomatis", true))
            cekPembaruan(true);
    }

    private boolean popupUpdateTampil = false;
    private boolean popupGagalUpdateSudah = false;
    private long cekUpdateTerakhir = 0;
    private int cekUlangOtomatis = 0;
    private void cekPembaruan(final boolean otomatis) {
        cekUpdateTerakhir = System.currentTimeMillis();
        Update.cek(this, otomatis, new Update.Kabar() {
            public void kabar(final String teks) { diLayar(new Runnable() { public void run() {
                if (status != null) status.setText(teks);
            }}); }
            public void persen(final int persen) { diLayar(new Runnable() { public void run() {
                if (status != null && persen % 5 == 0)
                    status.announceForAccessibility("Mengunduh pembaruan " + persen + " persen");
            }}); }
            public void siapPasang(final java.io.File apk, final String versiBaru, final String catatan) {
                diLayar(new Runnable() { public void run() { tampilPopupUpdate(apk, versiBaru, catatan); }});
            }
            public void tidakAda(final String pesanTeks) { diLayar(new Runnable() { public void run() {
                if (!otomatis) pesan(pesanTeks);
                else {
                    // Manifest bisa masih salinan cache sesaat sesudah versi
                    // baru rilis: cek ulang sendiri tiap 70 detik (4x), lalu
                    // tiap 5 menit selama aplikasi terbuka. v0.12: dulu cek
                    // berhenti total sesudah 4x, jadi v0.11 yang rilis
                    // semenit sesudah cek terakhir tidak pernah ditawarkan
                    // walau aplikasi terbuka semalaman (laporan Emon).
                    cekUlangOtomatis++;
                    final long jedaCek = cekUlangOtomatis <= 4 ? 70000 : 300000;
                    penyegar.postDelayed(new Runnable() { public void run() {
                        if (!isFinishing()) cekPembaruan(true);
                    }}, jedaCek);
                    Store.log(MainActivity.this, pesanTeks);
                    if (status != null) status.setText(pesanTeks
                            + " Impor dokumen robot atau tambah robot baru, lalu ketuk dua kali nama server untuk menghubungkan.");
                }
            }}); }
            public void gagal(final String laporan) { diLayar(new Runnable() { public void run() {
                // Kegagalan pembaruan otomatis tidak boleh diam: pop up tampil
                // sekali per sesi dengan tombol Salin kegagalan.
                if (!otomatis || !popupGagalUpdateSudah) {
                    popupGagalUpdateSudah = true;
                    tampilPopupGagal(laporan);
                } else Store.log(MainActivity.this, "Cek pembaruan otomatis gagal lagi.");
            }}); }
        });
    }
    private void diLayar(Runnable r) { penyegar.post(r); }

    private void tampilPopupUpdate(final java.io.File apk, String versiBaru, String catatan) {
        if (isFinishing() || popupUpdateTampil) return;
        popupUpdateTampil = true;
        String isi = "Ada pembaruan Robot HP Emon versi " + versiBaru
                + " dan sudah diunduh otomatis. Ketuk Pasang pembaruan untuk memasangnya. "
                + "Android mewajibkan ketuk Pasang sekali, sesudah itu aplikasi terbuka versi baru."
                + (catatan == null || catatan.isEmpty() ? "" : "\n\nBaru di versi ini: " + catatan);
        new AlertDialog.Builder(this)
                .setTitle("Pembaruan siap dipasang")
                .setMessage(isi)
                .setPositiveButton("Pasang pembaruan", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { pasangPembaruan(apk); }
                })
                .setNegativeButton("Nanti saja", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    public void onDismiss(DialogInterface d) { popupUpdateTampil = false; }
                })
                .show();
        if (status != null) status.announceForAccessibility(
                "Pembaruan versi " + versiBaru + " sudah diunduh otomatis. Pop up tampil, ketuk Pasang pembaruan.");
    }

    private void pasangPembaruan(java.io.File apk) {
        try {
            if (Build.VERSION.SDK_INT >= 26
                    && !getPackageManager().canRequestPackageInstalls()) {
                pesan("Izinkan pasang aplikasi dari Robot HP Emon dulu ya, lalu buka lagi aplikasinya, pembaruan akan ditawarkan lagi.");
                Intent izin = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivity(izin);
                return;
            }
            Uri uri = Uri.parse("content://id.emon.robothp.fileprovider/" + apk.getName());
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            tampilPopupGagal(Gagal.simpan(this, "memasang pembaruan aplikasi", e, ""));
        }
    }

    private void mintaIzinLaluUnduh() {
        java.util.List<String> perlu = new ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED)
            perlu.add(Manifest.permission.POST_NOTIFICATIONS);
        if (Build.VERSION.SDK_INT <= 32
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED)
            perlu.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        if (Build.VERSION.SDK_INT <= 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED)
            perlu.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED)
            perlu.add(Manifest.permission.RECORD_AUDIO);
        if (perlu.isEmpty()) { unduhBahanOtomatis(); return; }
        if (status != null) status.setText(
                "Meminta izin penyimpanan dan notifikasi, ketuk Izinkan ya. "
                + "Sesudah itu bahan robot diunduh otomatis.");
        requestPermissions(perlu.toArray(new String[0]), REQ_IZIN);
    }

    @Override public void onRequestPermissionsResult(int req, String[] izin, int[] hasil) {
        super.onRequestPermissionsResult(req, izin, hasil);
        if (req == REQ_IZIN) {
            // Diizinkan atau tidak, bahan tetap diunduh otomatis ke folder
            // aplikasi sendiri yang tidak butuh izin penyimpanan.
            pesan("Izin dijawab, bahan robot diunduh otomatis sekarang.");
            unduhBahanOtomatis();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // Kembali ke aplikasi yang sudah terbuka juga dihitung membuka:
        // cek pembaruan lagi bila cek terakhir sudah lewat 60 detik.
        // Ini juga menawarkan lagi pembaruan sesudah izin pasang diberikan.
        JSONObject g = root == null ? null : root.optJSONObject("global");
        boolean auto = g == null || g.optBoolean("cek_update_otomatis", true);
        if (auto && System.currentTimeMillis() - cekUpdateTerakhir > 60000)
            cekPembaruan(true);
    }

    @Override protected void onDestroy() {
        penyegar.removeCallbacks(segarkan);
        super.onDestroy();
    }

    private String labelServer(int i, JSONObject r) {
        String nama = r == null ? "Robot" : r.optString("nama", "Robot");
        String host = r == null ? "" : r.optString("host", "");
        String keadaan = RobotService.keadaan(i);
        String aksi = RobotService.terhubung(i)
                ? "Ketuk dua kali untuk memutus sambungan."
                : "Ketuk dua kali untuk menghubungkan.";
        return nama + (host.isEmpty() ? "" : ", " + host) + ", " + keadaan + ". " + aksi;
    }

    private void segarkanDaftarServer() {
        for (int i = 0; i < tombolServer.size() && i < robots().length(); i++) {
            String label = labelServer(i, robots().optJSONObject(i));
            Button b = tombolServer.get(i);
            if (!label.equals(b.getText().toString())) {
                b.setText(label);
                b.setContentDescription(label);
            }
        }
    }

    private void unduhBahanOtomatis() {
        if (Bahan.siap(this)) {
            if (status != null) status.setText(Bahan.ringkasan(this)
                    + " Impor dokumen robot atau tambah robot baru, lalu ketuk dua kali nama server untuk menghubungkan.");
            return;
        }
        persenDiumumkan = -1;
        RobotService.persenBahan = 0;
        RobotService.statusBahan = "Mengunduh bahan robot otomatis dari GitHub Emon, tunggu ya. "
                + Bahan.ringkasan(this);
        if (status != null) status.setText(RobotService.statusBahan);
        // Unduhan jalan di foreground service + wake lock (pola Alfia),
        // tidak mati saat layar mati atau pindah aplikasi.
        Intent i = new Intent(this, RobotService.class);
        i.setAction(RobotService.AKSI_BAHAN);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }

    private TextView judul(String s, float ukuran) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(ukuran);
        t.setPadding(0, 24, 0, 8);
        layar.addView(t);
        return t;
    }
    private Button tombol(String s, View.OnClickListener klik) {
        Button btn = new Button(this);
        btn.setText(s); btn.setContentDescription(s);
        btn.setOnClickListener(klik);
        layar.addView(btn);
        return btn;
    }
    private void pesan(String s) {
        if (status != null) status.setText(s);
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
        Store.log(this, s);
    }

    private JSONArray robots() {
        JSONArray a = root.optJSONArray("robots");
        if (a == null) { a = new JSONArray(); try { root.put("robots", a); } catch (Exception ignored) {} }
        return a;
    }
    private JSONObject robotDipilih() {
        JSONArray a = robots();
        if (a.length() == 0) return null;
        if (dipilih >= a.length()) dipilih = a.length() - 1;
        if (dipilih < 0) dipilih = 0;
        return a.optJSONObject(dipilih);
    }

    private void gambar() {
        judulPengaturan = null;
        layar.removeAllViews();
        kolom.clear(); centang.clear();
        judul("Robot HP Emon versi " + Update.versiNama(this), 24);
        status = new TextView(this);
        if (Build.VERSION.SDK_INT >= 19)
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setText(Bahan.ringkasan(this)
                + " Satu aplikasi bisa menjalankan beberapa robot dari HP ini, semua Android.");
        layar.addView(status);

        // Tombol salin kegagalan di paling atas, hal pertama yang ketemu
        // TalkBack sesudah status. v0.14: SELALU laporan segar dibuat
        // sekarang (waktu + versi + log terbaru), tidak pernah menyalin
        // file laporan lama apa adanya lagi.
        tombol("Salin kegagalan terakhir", new View.OnClickListener() { public void onClick(View v) {
            salinKegagalan(Gagal.laporanSegar(MainActivity.this));
        }});
        tombol("Lihat kegagalan terakhir", new View.OnClickListener() { public void onClick(View v) {
            tampilPopupGagal(Gagal.laporanSegar(MainActivity.this));
        }});
        tombol("Cek pembaruan aplikasi sekarang", new View.OnClickListener() { public void onClick(View v) {
            pesan("Mengecek pembaruan aplikasi, kalau ada yang baru langsung diunduh otomatis.");
            cekPembaruan(false);
        }});

        judul("Daftar server (" + robots().length() + ")", 20);
        TextView petunjuk = new TextView(this);
        petunjuk.setText(robots().length() == 0
                ? "Belum ada server. Impor dokumen robot (.tt atau .json) di bawah, "
                  + "atau ketuk Tambah robot baru lalu isi alamat server dan akun robotnya."
                : "Ketuk dua kali nama server untuk menghubungkan robotnya, "
                  + "ketuk dua kali lagi untuk memutus sambungan, seperti Alfia dan Parekoy. "
                  + "Di bawah tiap nama server ada tombol Pengaturan dan tombol Hapus server itu.");
        layar.addView(petunjuk);
        tombolServer.clear();
        for (int i = 0; i < robots().length(); i++) {
            JSONObject r = robots().optJSONObject(i);
            final int idx = i;
            String label = labelServer(i, r);
            Button b = tombol(label, new View.OnClickListener() { public void onClick(View v) {
                simpanDariLayar(); Store.save(MainActivity.this, root);
                boolean nyambung = !RobotService.terhubung(idx);
                Intent it = new Intent(MainActivity.this, RobotService.class);
                it.setAction(RobotService.AKSI_TOGGLE);
                it.putExtra("indeks", idx);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(it); else startService(it);
                JSONObject rr = robots().optJSONObject(idx);
                pesan((rr == null ? "Robot" : rr.optString("nama", "Robot"))
                        + (nyambung ? " menyambung..." : " diputus."));
                segarkanDaftarServer();
            }});
            tombolServer.add(b);
            String namaR = r == null ? "Robot" : r.optString("nama", "Robot");
            tombol("Pengaturan: " + namaR + (i == dipilih ? " (sedang dibuka di bawah)" : ""),
                new View.OnClickListener() { public void onClick(View v) {
                    bukaPengaturan(idx);
                }});
            // Hapus tepat di bawah servernya sendiri: dulu satu-satunya jalan
            // menghapus adalah tombol "Hapus robot yang dipilih" jauh di
            // bawah yang menghapus robot nomor pilihan (bawaan nomor 1)
            // tanpa nama dan tanpa konfirmasi, dan pengaturan robot lain
            // tidak terjangkau TalkBack karena layar digambar ulang tanpa
            // memindah fokus (keluhan Emon 15 Des 2026 07.36).
            tombol("Hapus server: " + namaR,
                new View.OnClickListener() { public void onClick(View v) {
                    konfirmasiHapus(idx);
                }});
        }
        tombol("Tambah robot baru", new View.OnClickListener() { public void onClick(View v) {
            simpanDariLayar();
            try { robots().put(Store.defaultRobot("Robot " + (robots().length() + 1))); } catch (Exception ignored) {}
            dipilih = robots().length() - 1; Store.save(MainActivity.this, root); gambar();
            pesan("Robot baru ditambah. Isi pengaturannya di bawah.");
        }});
        tombol("Impor dokumen robot (.tt atau .json)", new View.OnClickListener() { public void onClick(View v) {
            simpanDariLayar();
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPOR);
        }});

        JSONObject r = robotDipilih();
        if (r != null) {
            judulPengaturan = judul("Pengaturan robot: " + r.optString("nama", "Robot"), 20);
            judulPengaturan.setFocusable(true);
            final int idxDipilih = dipilih;
            tombol("Hapus server ini: " + r.optString("nama", "Robot"),
                new View.OnClickListener() { public void onClick(View v) {
                    konfirmasiHapus(idxDipilih);
                }});
            for (String[] c : CENTANG_ROBOT) {
                CheckBox cb = new CheckBox(this);
                cb.setText(c[1]); cb.setContentDescription(c[1]);
                cb.setChecked(r.optBoolean(c[0], false));
                centang.put("r:" + c[0], cb); layar.addView(cb);
            }
            for (String[] k : KOLOM_ROBOT) tambahKolom("r:" + k[0], k[1], k[2], String.valueOf(r.opt(k[0]) == null ? "" : r.opt(k[0])));
        }

        JSONObject g = root.optJSONObject("global");
        if (g == null) { try { g = Store.defaultGlobal(); root.put("global", g); } catch (Exception ignored) {} }
        judul("Pengaturan umum aplikasi", 20);
        for (String[] c : CENTANG_GLOBAL) {
            CheckBox cb = new CheckBox(this);
            cb.setText(c[1]); cb.setContentDescription(c[1]);
            cb.setChecked(g != null && g.optBoolean(c[0], false));
            centang.put("g:" + c[0], cb); layar.addView(cb);
        }
        for (String[] k : KOLOM_GLOBAL) tambahKolom("g:" + k[0], k[1], k[2], g == null ? "" : g.optString(k[0], ""));

        tombol("Simpan semua pengaturan", new View.OnClickListener() { public void onClick(View v) {
            simpanDariLayar(); Store.save(MainActivity.this, root); pesan("Pengaturan disimpan."); gambar();
        }});

        judul("Bahan otomatis (seperti Alfia)", 20);
        TextView info = new TextView(this);
        info.setText("Mesin YouTube bawaan aplikasi, tanpa Python besar. Yang diunduh otomatis begitu aplikasi dibuka cuma mesin TeamTalk sesuai arsitektur HP ini dari GitHub Emon, belasan MB, bukan SDK raksasa. Kemajuan unduhan tampil persennya dan dibacakan tiap 5 persen. Kalau gagal, pop up kegagalan tampil dengan tombol Salin kegagalan. " + Bahan.ringkasan(this));
        layar.addView(info);
        tombol("Unduh bahan robot sekarang", new View.OnClickListener() { public void onClick(View v) {
            unduhBahanOtomatis();
            pesan("Mengunduh bahan robot, kemajuan tampil di status atas.");
        }});
        tombol("Lihat bahan yang sudah terunduh", new View.OnClickListener() { public void onClick(View v) {
            status.setText(Bahan.ringkasan(MainActivity.this)
                    + " Folder bahan: " + Bahan.dir(MainActivity.this).getAbsolutePath());
        }});

        judul("Jalankan robot dari HP", 20);
        tombol("Jalankan semua robot aktif", new View.OnClickListener() { public void onClick(View v) {
            simpanDariLayar(); Store.save(MainActivity.this, root);
            Intent i = new Intent(MainActivity.this, RobotService.class);
            i.setAction(RobotService.AKSI_SEMUA);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            pesan("Semua robot aktif dihubungkan. Keadaan tiap server tampil di daftar atas.");
        }});
        tombol("Stop semua robot", new View.OnClickListener() { public void onClick(View v) {
            Intent i = new Intent(MainActivity.this, RobotService.class);
            i.setAction(RobotService.AKSI_STOP_SEMUA);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            pesan("Semua robot diputus.");
        }});
        tombol("Minta izin abaikan penghemat baterai", new View.OnClickListener() { public void onClick(View v) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) { pesan("Tidak bisa buka pengaturan baterai: " + e.getMessage()); }
        }});
        tombol("Lihat log", new View.OnClickListener() { public void onClick(View v) {
            status.setText(Store.readLog(MainActivity.this));
        }});
        tombol("Hapus log", new View.OnClickListener() { public void onClick(View v) {
            Store.logFile(MainActivity.this).delete(); status.setText("Log dihapus.");
        }});

        judul("Cara pakai robot", 20);
        TextView catatan = new TextView(this);
        catatan.setText("Tidak ada server bawaan, daftar server mulai kosong. Impor dokumen robot (.tt atau .json) atau ketuk Tambah robot baru lalu isi alamat server, username, dan kata sandi akun robot di pengaturan, simpan, lalu ketuk dua kali nama server di daftar atas untuk menghubungkan, ketuk dua kali lagi untuk memutus. Orang kirim pesan pribadi ke robot: h untuk bantuan, p judul lagu untuk memutar, s berhenti, n berikutnya, v 120 volume. Aplikasi tetap jalan saat layar mati selama tidak ditutup paksa.");
        layar.addView(catatan);
    }

    // Buka pengaturan robot tertentu DAN pindah ke sana: gulir layar ke
    // judul pengaturannya, beri fokus TalkBack ke judul itu, umumkan.
    // Dulu layar cuma digambar ulang, fokus hilang ke atas dan pengaturan
    // terkubur jauh di bawah daftar server, jadi terasa tidak bisa dibuka.
    private void bukaPengaturan(final int idx) {
        simpanDariLayar(); dipilih = idx; gambar();
        JSONObject r = robotDipilih();
        final String nama = r == null ? "Robot" : r.optString("nama", "Robot");
        penyegar.post(new Runnable() { public void run() {
            if (judulPengaturan != null && gulirLayar != null) {
                gulirLayar.smoothScrollTo(0, Math.max(0, judulPengaturan.getTop() - 24));
                judulPengaturan.requestFocus();
                if (Build.VERSION.SDK_INT >= 16)
                    judulPengaturan.performAccessibilityAction(
                            android.view.accessibility.AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
                judulPengaturan.announceForAccessibility("Pengaturan " + nama
                        + " dibuka. Di bawah judul ini ada tombol Hapus server ini, "
                        + "lalu semua kolom pengaturannya.");
            }
        }});
    }

    private void konfirmasiHapus(final int idx) {
        JSONObject r = robots().optJSONObject(idx);
        if (r == null) { pesan("Server itu sudah tidak ada."); gambar(); return; }
        final String nama = r.optString("nama", "Robot");
        String host = r.optString("host", "");
        String channel = r.optString("channel", "");
        boolean nyambung = RobotService.terhubung(idx);
        String isi = "Hapus server " + nama + (host.isEmpty() ? "" : " (" + host + ")")
                + (channel.isEmpty() ? "" : ", channel " + channel) + " dari daftar?"
                + (nyambung ? " Robot ini sedang terhubung, sambungannya akan diputus dulu." : "")
                + " Server lain tidak ikut terhapus.";
        new AlertDialog.Builder(this)
                .setTitle("Hapus server " + nama + "?")
                .setMessage(isi)
                .setPositiveButton("Hapus server ini", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { hapusServer(idx); }
                })
                .setNegativeButton("Batal, jangan hapus", null)
                .show();
        if (status != null) status.announceForAccessibility(
                "Pop up hapus server " + nama + " tampil. Ketuk Hapus server ini untuk menghapus, atau Batal.");
    }

    private void hapusServer(int idx) {
        JSONObject r = robots().optJSONObject(idx);
        if (r == null) { gambar(); return; }
        String nama = r.optString("nama", "Robot");
        simpanDariLayar();
        // Robot yang sedang jalan digeser nomornya di service supaya
        // sambungan server lain tidak kacau sesudah daftar menyusut.
        boolean adaTerhubung = false;
        for (int i = 0; i < robots().length(); i++)
            if (RobotService.terhubung(i)) { adaTerhubung = true; break; }
        if (adaTerhubung) {
            Intent it = new Intent(this, RobotService.class);
            it.setAction(RobotService.AKSI_HAPUS);
            it.putExtra("indeks", idx);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(it); else startService(it);
        } else {
            RobotService.geserKeadaanSetelahHapus(idx);
        }
        robots().remove(idx);
        if (dipilih > idx) dipilih--;
        if (dipilih >= robots().length()) dipilih = Math.max(0, robots().length() - 1);
        Store.save(this, root); gambar();
        pesan("Server " + nama + " dihapus. Sisa " + robots().length() + " server di daftar.");
    }

    private void tambahKolom(String key, String label, String jenis, String nilai) {
        TextView t = new TextView(this); t.setText(label); layar.addView(t);
        EditText e = new EditText(this);
        e.setHint(label); e.setContentDescription(label);
        e.setText(nilai == null || "null".equals(nilai) ? "" : nilai);
        if ("n".equals(jenis)) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        else if ("p".equals(jenis)) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        else e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setSingleLine(true);
        kolom.put(key, e); layar.addView(e);
    }

    private void simpanDariLayar() {
        try {
            JSONObject r = robotDipilih();
            if (r != null) {
                for (String[] c : CENTANG_ROBOT) {
                    CheckBox cb = centang.get("r:" + c[0]);
                    if (cb != null) r.put(c[0], cb.isChecked());
                }
                for (String[] k : KOLOM_ROBOT) {
                    EditText e = kolom.get("r:" + k[0]);
                    if (e == null) continue;
                    String v = e.getText().toString().trim();
                    if ("n".equals(k[2])) { try { r.put(k[0], Integer.parseInt(v)); } catch (Exception ex) { r.put(k[0], 0); } }
                    else r.put(k[0], v);
                }
            }
            JSONObject g = root.optJSONObject("global");
            if (g != null) {
                for (String[] c : CENTANG_GLOBAL) {
                    CheckBox cb = centang.get("g:" + c[0]);
                    if (cb != null) g.put(c[0], cb.isChecked());
                }
                for (String[] k : KOLOM_GLOBAL) {
                    EditText e = kolom.get("g:" + k[0]);
                    if (e != null) g.put(k[0], e.getText().toString().trim());
                }
            }
        } catch (Exception ignored) {}
    }

    @Override protected void onActivityResult(int req, int hasil, Intent data) {
        super.onActivityResult(req, hasil, data);
        if (req != REQ_IMPOR || hasil != RESULT_OK || data == null || data.getData() == null) return;
        try {
            InputStream in = getContentResolver().openInputStream(data.getData());
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536]; int n;
            while (in != null && (n = in.read(buf)) > 0) bos.write(buf, 0, n);
            if (in != null) in.close();
            String isi = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            List<JSONObject> baru = imporIsi(isi);
            if (baru.isEmpty()) { pesan("Dokumen tidak dikenali. Pakai file .tt TeamTalk atau .json profil robot."); return; }
            for (JSONObject r : baru) robots().put(r);
            dipilih = robots().length() - 1;
            Store.save(this, root); gambar();
            pesan("Impor berhasil: " + baru.size() + " robot ditambah. Total robot sekarang " + robots().length() + ".");
        } catch (Exception e) {
            pesan("Impor gagal: " + e.getMessage());
        }
    }

    private List<JSONObject> imporIsi(String isi) throws Exception {
        List<JSONObject> hasil = new ArrayList<JSONObject>();
        String t = isi.trim();
        if (t.startsWith("{") || t.startsWith("[")) {
            if (t.startsWith("[")) {
                JSONArray a = new JSONArray(t);
                for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) hasil.add(lengkapi(a.optJSONObject(i)));
            } else {
                JSONObject o = new JSONObject(t);
                JSONArray a = o.optJSONArray("robots");
                if (a != null) for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) hasil.add(lengkapi(a.optJSONObject(i)));
                else hasil.add(lengkapi(o));
            }
            return hasil;
        }
        // File .tt TeamTalk (XML). Format aslinya:
        // <teamtalk><host><name>..</name><address>host.asli</address>
        // <tcpport>..</tcpport><udpport>..</udpport><encrypted>..</encrypted>
        // <auth><username>..</username><password>..</password></auth></host></teamtalk>
        // Jadi <host> itu WADAH, alamatnya ada di <address>. Satu file bisa
        // berisi beberapa <host>; tiap host jadi satu robot.
        String rendah = t.toLowerCase(java.util.Locale.US);
        if (rendah.contains("<teamtalk") || rendah.contains("<host") || rendah.contains("<address>")
                || rendah.contains("<hostname>")) {
            java.util.regex.Matcher blok = java.util.regex.Pattern
                    .compile("<host[^>]*>(.*?)</host>", java.util.regex.Pattern.DOTALL | java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(t);
            boolean adaBlok = false;
            while (blok.find()) {
                adaBlok = true;
                JSONObject r = robotDariBlokTt(blok.group(1));
                if (r != null) hasil.add(r);
            }
            if (!adaBlok) {
                JSONObject r = robotDariBlokTt(t);
                if (r != null) hasil.add(r);
            }
        }
        return hasil;
    }

    private JSONObject lengkapi(JSONObject masuk) throws Exception {
        JSONObject r = Store.defaultRobot(masuk.optString("nama", masuk.optString("name", "Robot impor")));
        java.util.Iterator<String> kunci = masuk.keys();
        while (kunci.hasNext()) { String k = kunci.next(); r.put(k, masuk.opt(k)); }
        if (!r.has("host") || r.optString("host").isEmpty()) r.put("host", masuk.optString("hostname", ""));
        return r;
    }
    private JSONObject robotDariBlokTt(String blok) throws Exception {
        JSONObject r = Store.defaultRobot("Robot impor");
        String nama = ambilTag(blok, "name", "Robot impor");
        // Nama bawaan file .tt sering berakhiran #teamtalkpublish#; buang biar bersih dibaca TalkBack.
        nama = nama.replaceAll("(?i)#teamtalkpublish#$", "").trim();
        if (!nama.isEmpty()) r.put("nama", nama);
        // Alamat asli ada di <address>; <hostname> format lama; <host> teks polos
        // hanya dipakai kalau isinya bukan XML lagi.
        String host = ambilTag(blok, "address", "");
        if (host.isEmpty()) host = ambilTag(blok, "hostname", "");
        if (host.isEmpty()) {
            String h = ambilTag(blok, "host", "");
            if (!h.contains("<")) host = h;
        }
        host = host.trim();
        if (host.isEmpty()) return null;
        r.put("host", host);
        r.put("tcpport", angkaTag(blok, "tcpport", 10333));
        r.put("udpport", angkaTag(blok, "udpport", r.optInt("tcpport", 10333)));
        r.put("username", ambilTag(blok, "username", ""));
        r.put("password", ambilTag(blok, "password", ""));
        String nick = ambilTag(blok, "nickname", "");
        if (!nick.isEmpty()) r.put("nickname", nick);
        String ch = ambilTag(blok, "channel", "");
        if (!ch.isEmpty()) r.put("channel", ch);
        r.put("chanpasswd", ambilTag(blok, "chanpassword", ambilTag(blok, "channelpassword", "")));
        return r;
    }
    private String ambilTag(String xml, String tag, String bawaan) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<" + tag + "(?:\\s[^>]*)?>(.*?)</" + tag + ">", java.util.regex.Pattern.DOTALL | java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(xml);
        if (!m.find()) return bawaan;
        String v = m.group(1).trim();
        if (v.startsWith("<![CDATA[") && v.endsWith("]]>")) v = v.substring(9, v.length() - 3).trim();
        return v.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&").trim();
    }
    private int angkaTag(String xml, String tag, int bawaan) {
        try { return Integer.parseInt(ambilTag(xml, tag, String.valueOf(bawaan)).trim()); }
        catch (Exception e) { return bawaan; }
    }
}
