package id.emon.robothp;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import dk.bearware.AudioBlock;
import dk.bearware.TTMessage;
import dk.bearware.TeamTalk5;
import dk.bearware.TextMessage;
import dk.bearware.User;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

// Mesin satu robot musik jalan di HP: login TeamTalk, masuk channel,
// terima perintah lewat pesan pribadi, unduh lagu pakai mesin YouTube Java murni,
// decode pakai decoder HP, kirim suara ke channel pakai InsertAudioBlock.
public class RobotEngine {
    private final Context ctx;
    private final JSONObject cfg;
    private final String nama;
    private volatile boolean jalan = false;
    private volatile boolean berhentiLagu = false;
    private volatile boolean jeda = false;
    private volatile int volume;
    private TeamTalk5 tt;
    private Thread utasUtama;
    private Thread utasPutar;
    private final LinkedBlockingQueue<String> antrean = new LinkedBlockingQueue<String>();
    private volatile String laguSekarang = "";
    public interface Pendengar { void berubah(String nama, String keadaan); }
    private Pendengar pendengar;
    private volatile String keadaan = "terputus";
    public void setPendengar(Pendengar p) { pendengar = p; }
    public String keadaan() { return keadaan; }
    public boolean hidup() { return jalan; }
    private void setKeadaan(String k) {
        keadaan = k;
        if (pendengar != null) pendengar.berubah(nama, k);
    }
    // ID sesi audio input (nStreamID), naik 1..250 tiap lagu seperti
    // Alfia (field k/h di dex base.apk). Bukan 0 terus.
    private volatile int streamIdBerikut = 1;
    private volatile int streamIdSekarang = 0;

    private static final int EV_CON_SUCCESS = 10;
    private static final int EV_CON_FAILED = 20;
    private static final int EV_CON_LOST = 30;
    private static final int EV_CMD_ERROR = 210;
    private static final int EV_MYSELF_LOGGEDIN = 230;
    private static final int EV_USER_JOINED = 290;
    private static final int EV_USER_TEXTMSG = 310;

    public RobotEngine(Context ctx, JSONObject cfg) {
        this.ctx = ctx.getApplicationContext();
        this.cfg = cfg;
        this.nama = cfg.optString("nama", "Robot");
        this.volume = cfg.optInt("volume", 100);
    }

    private void log(String s) { Store.log(ctx, nama + ": " + s); }

    // Kegagalan connect dicatat + pop up tampil (sekali per sesi nyala robot,
    // percobaan ulang berikutnya cuma log; reset sesudah login berhasil).
    private volatile boolean gagalConnectDicatat = false;
    private void catatGagalConnect(String tahap, String sebab) {
        log(sebab);
        if (gagalConnectDicatat) return;
        gagalConnectDicatat = true;
        RobotService.catatGagal(Gagal.simpan(ctx, tahap + " robot " + nama,
                new Exception(sebab),
                "Server: " + cfg.optString("host", "") + ":" + cfg.optInt("tcpport", 0)
                + ", channel: " + cfg.optString("channel", "")
                + ", username: " + (cfg.optString("username", "").isEmpty() ? "KOSONG" : "terisi")
                + ", kata sandi: " + (cfg.optString("password", "").isEmpty() ? "KOSONG" : "terisi")));
    }

    public void mulai() {
        if (jalan) return;
        jalan = true;
        gagalConnectDicatat = false;
        utasUtama = new Thread(new Runnable() { public void run() { kerja(); } });
        utasUtama.start();
        utasPutar = new Thread(new Runnable() { public void run() { putarTerus(); } });
        utasPutar.start();
    }

    public void berhenti() {
        jalan = false;
        berhentiLagu = true;
        setKeadaan("terputus");
        try { if (tt != null) { tt.disconnect(); tt.close(); } } catch (Throwable ignored) {}
    }

    // v0.12 (laporan Emon 15 Des 2026 01.04): sambungan hilang sesudah
    // idle ~27 menit. Sebabnya tidak pernah ada ping berkala, jadi
    // server/NAT memutus sambungan diam. Sekarang doPing tiap 20 detik.
    // Sambungan hilang sesudah login berhasil bukan kegagalan fatal:
    // cukup log + sambung ulang cepat 5 detik, pop up kegagalan hanya
    // kalau 3x berturut-turut gagal tanpa pernah login.
    private volatile boolean pernahLogin = false;
    private volatile int gagalBerturut = 0;

    private void kerja() {
        while (jalan) {
            boolean loginSesiIni = false;
            try {
                loginSesiIni = sambungDanLayani();
            } catch (Throwable e) {
                log("Error: " + e.getMessage());
                if (gagalBerturut >= 3)
                    RobotService.catatGagal(Gagal.simpan(ctx,
                            "menghubungkan robot " + nama, e,
                            "Server: " + cfg.optString("host", "") + ":" + cfg.optInt("tcpport", 0)));
            }
            if (loginSesiIni) gagalBerturut = 0; else gagalBerturut++;
            if (jalan) {
                int tunggu = loginSesiIni ? 5 : 15;
                log("Sambungan putus, coba lagi " + tunggu + " detik...");
                for (int i = 0; i < tunggu && jalan; i++) tidur(1000);
            }
        }
        setKeadaan("terputus"); log("Robot berhenti.");
    }

    private boolean sambungDanLayani() throws Exception {
        TeamTalk5.libraryPath = Bahan.libTeamTalk(ctx).getAbsolutePath();
        TeamTalk5.loadLibrary();
        tt = new TeamTalk5();
        String host = cfg.optString("host", "").trim();
        int tcp = cfg.optInt("tcpport", 10333);
        int udp = cfg.optInt("udpport", tcp);
        if (host.isEmpty()) { catatGagalConnect("menghubungkan", "Alamat server masih kosong."); tidur(60000); return false; }
        setKeadaan("menyambung"); log("Menyambung ke " + host + ":" + tcp + " (" + Bahan.abi() + ")...");
        if (!tt.connect(host, tcp, udp, 0, 0, false)) {
            catatGagalConnect("menghubungkan", "Gagal mulai sambungan ke " + host + ":" + tcp + ".");
            return false;
        }
        boolean sudahLogin = false;
        boolean sudahJoin = false;
        long pingTerakhir = System.currentTimeMillis();
        while (jalan) {
            // Ping berkala supaya sambungan idle tidak diputus server/NAT.
            if (System.currentTimeMillis() - pingTerakhir >= 20000) {
                pingTerakhir = System.currentTimeMillis();
                try { tt.doPing(); } catch (Throwable ignored) {}
            }
            TTMessage msg = new TTMessage();
            boolean ada = tt.getMessage(msg, 1000);
            if (!ada) continue;
            int ev = msg.nClientEvent;
            if (ev == EV_CON_SUCCESS) {
                String nick = cfg.optString("nickname", nama);
                int cmd = tt.doLogin(nick, cfg.optString("username", ""),
                        cfg.optString("password", ""));
                setKeadaan("terhubung, login"); log("Terhubung, login sebagai " + nick + " (cmd " + cmd + ")...");
            } else if (ev == EV_CON_FAILED) {
                setKeadaan("gagal menyambung");
                catatGagalConnect("menghubungkan", "Sambungan ke server gagal (EV_CON_FAILED). Cek alamat server, port, dan jaringan HP.");
                return sudahLogin;
            } else if (ev == EV_CON_LOST) {
                setKeadaan("sambungan hilang");
                // Sesudah login berhasil ini cuma putus sesaat: log saja,
                // kerja() menyambung ulang 5 detik. Pop up kegagalan hanya
                // kalau belum pernah login dan sudah gagal berulang.
                if (sudahLogin) log("Sambungan ke server hilang, menyambung ulang...");
                else if (gagalBerturut >= 2)
                    catatGagalConnect("menghubungkan", "Sambungan ke server hilang (EV_CON_LOST) berulang kali. Cek jaringan HP.");
                else log("Sambungan ke server hilang (EV_CON_LOST), coba lagi...");
                return sudahLogin;
            } else if (ev == EV_MYSELF_LOGGEDIN) {
                sudahLogin = true;
                pernahLogin = true;
                gagalBerturut = 0;
                gagalConnectDicatat = false;
                setKeadaan("terhubung"); log("Login berhasil. ID saya " + tt.getMyUserID());
                String status = cfg.optString("status", "");
                if (!status.isEmpty()) tt.doChangeStatus(0, status);
                joinChannel();
                sudahJoin = true;
            } else if (ev == EV_CMD_ERROR) {
                String pesanServer = msg.clienterrormsg == null ? "" : msg.clienterrormsg.szErrorMsg;
                if (!sudahLogin)
                    catatGagalConnect("login", "Server menolak login: " + pesanServer
                            + " Cek username dan kata sandi akun robot di pengaturan.");
                else log("Server menolak: " + pesanServer);
            } else if (ev == EV_USER_JOINED) {
                if (msg.user != null && msg.user.nUserID != tt.getMyUserID()
                        && msg.user.nChannelID == tt.getMyChannelID()) {
                    String sambutan = cfg.optString("welcome", "");
                    if (!sambutan.isEmpty()) {
                        String sapa = sambutan.replace("{name}",
                                msg.user.szNickname == null ? "" : msg.user.szNickname);
                        kirimPesan(msg.user.nUserID, sapa);
                    }
                }
            } else if (ev == EV_USER_TEXTMSG) {
                if (msg.textmessage != null && msg.textmessage.nMsgType == 1)
                    tanganiPerintah(msg.textmessage);
            }
            if (sudahLogin && !sudahJoin) { joinChannel(); sudahJoin = true; }
        }
        return sudahLogin;
    }

    private void joinChannel() {
        String channel = cfg.optString("channel", "/").trim();
        if (channel.isEmpty()) channel = "/";
        int id = tt.getChannelIDFromPath(channel);
        if (id <= 0) id = tt.getRootChannelID();
        int cmd = tt.doJoinChannelByID(id, cfg.optString("chanpasswd", ""));
        log("Masuk channel " + channel + " (id " + id + ", cmd " + cmd + ")");
        // JANGAN enableVoiceTransmission(true): dokumentasi SDK resmi
        // (TeamTalk.h TT_InsertAudioBlock) menyatakan insertAudioBlock
        // PASTI GAGAL kalau flag CLIENT_TX_VOICE aktif karena
        // STREAMTYPE_VOICE sudah dipakai transmisi mikrofon. Itu akar
        // terbukti laporan Emon 15 Des 2026 07.23 (v0.16 blok ditolak
        // SDK 50x): kode lama memanggil enableVoiceTransmission(true)
        // di sini dan sebelum putar. Alfia (base.apk) tidak pernah
        // memanggilnya sama sekali. Matikan eksplisit untuk berjaga-jaga.
        tt.enableVoiceTransmission(false);
        tt.setSoundOutputMute(true);
    }

    private void kirimPesan(int keUserID, String teks) {
        if (tt == null || teks == null) return;
        // Potong per 480 karakter supaya tidak ditolak server.
        for (int i = 0; i < teks.length(); i += 480) {
            TextMessage m = new TextMessage();
            m.nMsgType = 1;
            m.nToUserID = keUserID;
            m.nChannelID = 0;
            m.szMessage = teks.substring(i, Math.min(teks.length(), i + 480));
            tt.doTextMessage(m);
        }
    }

    private boolean admin(String username) {
        String daftar = cfg.optString("admins", "");
        for (String a : daftar.split(",")) if (a.trim().equalsIgnoreCase(username)) return true;
        return false;
    }

    private void tanganiPerintah(final TextMessage m) {
        final String teks = m.szMessage == null ? "" : m.szMessage.trim();
        final int dari = m.nFromUserID;
        String username = m.szFromUsername == null ? "" : m.szFromUsername;
        if (dari == tt.getMyUserID()) return;
        if (cfg.optBoolean("kunci_admin_saja", false) && !admin(username)) {
            kirimPesan(dari, "Maaf, robot ini dikunci hanya untuk admin.");
            return;
        }
        String bawah = teks.toLowerCase();
        if (bawah.equals("h") || bawah.equals("help") || bawah.equals("bantuan")) {
            kirimPesan(dari, "Perintah " + nama + ":\n"
                    + "p <judul lagu atau link> - cari dan putar\n"
                    + "pp <judul> - putar sekarang juga (potong antrean)\n"
                    + "q - lihat antrean\n"
                    + "s - berhenti\n"
                    + "x - jeda / lanjut\n"
                    + "n - lagu berikutnya\n"
                    + "v <0-200> - volume\n"
                    + "h - bantuan ini");
        } else if (bawah.startsWith("pp ")) {
            pemintaTerakhir = dari;
            antrean.clear();
            berhentiLagu = true;
            antrean.offer(teks.substring(3).trim());
            kirimPesan(dari, "Siap, langsung putar: " + teks.substring(3).trim());
        } else if (bawah.startsWith("p ")) {
            pemintaTerakhir = dari;
            String q = teks.substring(2).trim();
            antrean.offer(q);
            kirimPesan(dari, antrean.size() <= 1 && laguSekarang.isEmpty()
                    ? "Mencari dan mengunduh: " + q
                    : "Masuk antrean nomor " + antrean.size() + ": " + q);
        } else if (bawah.equals("p") || bawah.equals("x")) {
            jeda = !jeda;
            kirimPesan(dari, jeda ? "Jeda." : "Lanjut.");
        } else if (bawah.equals("s") || bawah.equals("ss") || bawah.equals("stop")) {
            antrean.clear();
            berhentiLagu = true;
            jeda = false;
            kirimPesan(dari, "Berhenti.");
        } else if (bawah.equals("n") || bawah.equals("next")) {
            berhentiLagu = true;
            jeda = false;
            kirimPesan(dari, "Lagu berikutnya.");
        } else if (bawah.equals("q")) {
            StringBuilder sb = new StringBuilder();
            sb.append(laguSekarang.isEmpty() ? "Tidak ada lagu yang diputar."
                    : "Sedang diputar: " + laguSekarang);
            int i = 1;
            for (String q : antrean) sb.append("\n").append(i++).append(". ").append(q);
            kirimPesan(dari, sb.toString());
        } else if (bawah.startsWith("v ")) {
            try {
                volume = Math.max(0, Math.min(200, Integer.parseInt(teks.substring(2).trim())));
                kirimPesan(dari, "Volume " + volume + ".");
            } catch (Exception e) { kirimPesan(dari, "Contoh: v 120"); }
        } else if (bawah.startsWith("cari ")) {
            final String q = teks.substring(5).trim();
            new Thread(new Runnable() { public void run() {
                try {
                    java.util.List<YouTube.Hasil> r = YouTube.cari(q);
                    if (r.isEmpty()) { kirimPesan(dari, "Tidak ketemu."); return; }
                    StringBuilder sb = new StringBuilder("Hasil cari:\n");
                    for (int i = 0; i < Math.min(r.size(), 10); i++)
                        sb.append(i + 1).append(". ").append(r.get(i).judul).append("\n");
                    sb.append("Putar pakai: p <judul atau link>");
                    kirimPesan(dari, sb.toString());
                } catch (Exception e) {
                    kirimPesan(dari, "Cari gagal: " + e.getMessage());
                    // Log gagal musik WAJIB tampil pop up salin kegagalan.
                    RobotService.catatGagal(Gagal.simpan(ctx,
                            "mencari lagu \"" + q + "\" di robot " + nama, e,
                            "Robot: " + nama + ", pencarian: " + q));
                }
            }}).start();
        }
    }

    private void putarTerus() {
        while (jalan) {
            String query;
            try { query = antrean.take(); }
            catch (InterruptedException e) { return; }
            if (!jalan) return;
            try {
                putarSatu(query, false);
                // Autoplay: lagu mirip berikutnya kalau antrean kosong.
                while (jalan && cfg.optBoolean("autoplay", false) && antrean.isEmpty()
                        && !laguSekarang.isEmpty() && !berhentiLagu) {
                    putarSatu(laguSekarang, true);
                }
            } catch (Throwable e) {
                log("Putar gagal: " + e.getMessage());
                // Log gagal putar musik WAJIB: pop up salin kegagalan tampil
                // (dulu cuma disimpan diam-diam, tidak pernah muncul) dan
                // peminta lagu dikabari sebabnya lewat pesan pribadi.
                RobotService.catatGagal(Gagal.simpan(ctx,
                        "memutar lagu di robot " + nama, e,
                        "Robot: " + nama + ", permintaan lagu: " + query));
                if (pemintaTerakhir > 0)
                    kirimPesan(pemintaTerakhir,
                            "Putar gagal: " + e.getMessage());
            }
        }
    }

    private String videoIdTerakhir = "";
    private volatile int pemintaTerakhir = 0;

    private void putarSatu(String query, boolean autoplay) throws Exception {
        berhentiLagu = false;
        jeda = false;
        File folder = new File(ctx.getCacheDir(), "lagu");
        if (!folder.exists()) folder.mkdirs();
        log((autoplay ? "Autoplay: " : "Mencari: ") + query);
        YouTube.pencatat = new YouTube.Pencatat() {
            public void log(String pesan) { RobotEngine.this.log(pesan); }
        };
        List<String> calon = new ArrayList<String>();
        String dariLink = YouTube.videoIdDariLink(query);
        if (dariLink != null) {
            calon.add(dariLink);
        } else {
            List<YouTube.Hasil> hasil = YouTube.cari(query);
            if (hasil.isEmpty()) throw new Exception("Lagu tidak ketemu: " + query);
            for (YouTube.Hasil h : hasil) {
                if (autoplay && h.videoId.equals(videoIdTerakhir)) continue;
                calon.add(h.videoId);
                if (calon.size() >= 5) break;
            }
            if (calon.isEmpty()) calon.add(hasil.get(0).videoId);
        }
        // Streaming langsung pola Alfia/Parekoy: lagu bunyi dari internet
        // tanpa menunggu unduhan selesai. Kalau hasil pertama ditolak
        // YouTube (403/login), coba hasil berikutnya, jangan langsung mati.
        Exception gagalTerakhir = null;
        int nomorCalon = 0;
        for (String videoId : calon) {
            nomorCalon++;
            if (!jalan || berhentiLagu) return;
            try {
                log("Mengambil lagu calon " + nomorCalon + " dari "
                        + calon.size() + "...");
                YouTube.Stream stream = YouTube.ambilStream(videoId);
                videoIdTerakhir = videoId;
                laguSekarang = stream.judul;
                log("URL audio ketemu dari " + stream.sumber
                        + (stream.segmen != null
                                ? ", " + stream.segmen.size()
                                        + " segmen HLS diunduh di latar"
                                : ", potongan Range "
                                        + (stream.potongan / 1024)
                                        + " KB, ukuran "
                                        + (stream.panjang / 1024) + " KB"));
                log("Streaming langsung: " + stream.judul
                        + " (" + stream.sumber + ")");
                try {
                    putarStream(stream);
                } catch (Exception eStream) {
                    // Watchdog macet sesudah sempat bunyi: jangan putar
                    // ulang dari awal, lanjut calon berikutnya (log
                    // watchdog-nya sudah tercatat di putarExtractor).
                    if (eStream.getMessage() != null
                            && eStream.getMessage().startsWith("Watchdog")
                            && frameTerakhir > 0) throw eStream;
                    if (frameTerakhir > 200000L) throw eStream; // sudah bunyi >5 dtk
                    log("Streaming langsung gagal (" + eStream.getMessage()
                            + "), coba unduh potongan Range...");
                    String[] unduhan = YouTube.unduh(videoId, folder);
                    laguSekarang = unduhan[0];
                    log("Memutar unduhan: " + unduhan[0]);
                    File berkas = new File(unduhan[1]);
                    try { putarFile(berkas); }
                    finally { try { berkas.delete(); } catch (Exception ignored) {} }
                }
                laguSekarang = "";
                return;
            } catch (Exception e) {
                gagalTerakhir = e;
                laguSekarang = "";
                log("Calon " + videoId + " gagal: " + e.getMessage());
            }
        }
        throw gagalTerakhir != null ? gagalTerakhir
                : new Exception("Semua calon lagu gagal diputar.");
    }

    private volatile long frameTerakhir = 0;

    // Streaming langsung: decoder HP membaca URL audio dari internet
    // lewat SumberRange (readAt selalu pakai header Range potongan kecil).
    // Cara lama ex.setDataSource(url) mengambil GET polos tanpa Range,
    // ditolak googlevideo HTTP 403: "Failed to instantiate extractor".
    private void putarStream(YouTube.Stream stream) throws Exception {
        SumberRange sumber = new SumberRange(stream, new SumberRange.Kabar() {
            public void log(String pesan) { RobotEngine.this.log(pesan); }
        });
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(sumber);
            putarExtractor(ex, sumber);
        } finally {
            sumber.close();
        }
    }

    private void putarFile(File berkas) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(berkas.getAbsolutePath());
        putarExtractor(ex, null);
    }

    // Decode audio pakai decoder HP, resample ke 48000 Hz stereo,
    // kirim PCM ke channel 20ms per blok (960 frame).
    private void putarExtractor(MediaExtractor ex, SumberRange sumber) throws Exception {
        frameTerakhir = 0;
        int trek = -1;
        MediaFormat format = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) { trek = i; format = f; break; }
        }
        if (trek < 0) { ex.release(); throw new Exception("Tidak ada trek audio."); }
        ex.selectTrack(trek);
        int sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        String mime = format.getString(MediaFormat.KEY_MIME);
        long durasiDtk = format.containsKey(MediaFormat.KEY_DURATION)
                ? format.getLong(MediaFormat.KEY_DURATION) / 1000000L : -1;
        log("Extractor terbuka: " + mime + ", " + sampleRate + " Hz, "
                + channels + " channel, durasi "
                + (durasiDtk >= 0 ? durasiDtk + " detik" : "tidak diketahui")
                + ", volume robot " + volume
                + ". Dikirim sebagai 48000 Hz stereo.");
        if (tt == null) { ex.release(); throw new Exception(
                "Robot belum terhubung ke server, suara tidak bisa dikirim."); }
        MediaCodec codec = MediaCodec.createDecoderByType(mime);
        codec.configure(format, null, null, 0);
        codec.start();
        // Sesi audio input baru tiap lagu, pola Alfia.
        streamIdSekarang = streamIdBerikut;
        streamIdBerikut = streamIdBerikut >= 250 ? 1 : streamIdBerikut + 1;
        // Pastikan CLIENT_TX_VOICE (0x100) tidak aktif, kalau aktif
        // insertAudioBlock pasti ditolak SDK (TeamTalk.h).
        tt.enableVoiceTransmission(false);
        int flags = tt.getFlags();
        log("Siap kirim suara: streamID " + streamIdSekarang
                + ", channel saya " + tt.getMyChannelID()
                + ", flags SDK 0x" + Integer.toHexString(flags)
                + ", CLIENT_TX_VOICE " + ((flags & 0x100) != 0 ? "AKTIF (insert akan ditolak!)" : "mati")
                + ", lock: " + RobotService.statusLock());
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean masukSelesai = false;
        boolean keluarSelesai = false;
        long mulaiNs = System.nanoTime();
        boolean mulaiKirim = false; // buffer bunyi 2 detik dulu, pola Alfia
        long blokTerakhirMs = 0;
        long terunduhSaatWatchdog = -1;
        long frameTerkirim = 0; // frame 48kHz
        long frameTerakhirMs = System.currentTimeMillis();
        boolean logBlokPertama = false;
        boolean logLimaDetik = false;
        int outRate = sampleRate;
        int outChannels = channels;
        int outEncoding = 2; // PCM 16-bit
        Resample48k resampler = new Resample48k(outRate, outChannels);
        byte[] siap = new byte[0]; // PCM 48k stereo menunggu dikirim
        long sampleTerakhirUs = -1;
        long laporJalanBerikut = 48000L * 30;
        boolean berhentiTengah = false;
        String infoBerhentiTengah = "";
        int blokGagalInsert = 0;
        int blokBerhasilInsert = 0;
        int peak = 0;
        try {
            while (jalan && !berhentiLagu && !keluarSelesai) {
                if (jeda) { tidur(200); mulaiNs = System.nanoTime()
                        - frameTerkirim * 1000000000L / 48000;
                        frameTerakhirMs = System.currentTimeMillis(); continue; }
                if (System.currentTimeMillis() - frameTerakhirMs > 20000) {
                    // Unduhan latar masih maju = jaringan lambat sesaat,
                    // bukan macet: tunggu, jangan matikan lagu di tengah
                    // (keluhan Emon 15 Des 2026 07.37 bunyi berhenti
                    // padahal jaringan stabil, Alfia lancar karena
                    // unduh-di-depan di latar).
                    long terunduh = sumber == null ? -1 : sumber.byteTerunduh();
                    if (sumber != null && !sumber.unduhSelesai()
                            && terunduh != terunduhSaatWatchdog) {
                        terunduhSaatWatchdog = terunduh;
                        frameTerakhirMs = System.currentTimeMillis();
                        log("Bunyi menunggu unduhan: buffer "
                                + (terunduh / 1024) + " KB dari "
                                + (sumber.panjangTotal() / 1024)
                                + " KB, lagu dilanjutkan, tidak dimatikan.");
                    } else {
                        String sebab = frameTerkirim == 0
                                ? "Watchdog: tidak ada frame suara pertama dalam 20 detik"
                                : "Watchdog: tidak ada frame suara baru 20 detik di tengah lagu";
                        log(sebab + ", frame terkirim " + frameTerkirim
                                + ", buffer unduhan "
                                + (sumber == null ? "file lokal"
                                        : (terunduh / 1024) + " KB, selesai="
                                                + sumber.unduhSelesai()
                                                + (sumber.galatUnduh().isEmpty() ? ""
                                                        : ", galat=" + sumber.galatUnduh()))
                                + ", lagu: " + laguSekarang);
                        throw new Exception(sebab + " (frame terkirim "
                                + frameTerkirim + ").");
                    }
                }
                if (!masukSelesai) {
                    int idx = codec.dequeueInputBuffer(10000);
                    if (idx >= 0) {
                        ByteBuffer buf = codec.getInputBuffer(idx);
                        int n = ex.readSampleData(buf, 0);
                        if (n < 0) {
                            codec.queueInputBuffer(idx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            masukSelesai = true;
                        } else {
                            sampleTerakhirUs = ex.getSampleTime();
                            codec.queueInputBuffer(idx, 0, n, sampleTerakhirUs, 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                        outRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                        outChannels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey("pcm-encoding"))
                        outEncoding = of.getInteger("pcm-encoding");
                    log("Format keluaran decoder: " + outRate + " Hz, "
                            + outChannels + " channel, pcm-encoding "
                            + outEncoding + " (2=16-bit, 4=float)");
                    resampler = new Resample48k(outRate, outChannels);
                } else if (outIdx >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                        keluarSelesai = true;
                    ByteBuffer buf = codec.getOutputBuffer(outIdx);
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        byte[] mentah = new byte[info.size];
                        buf.get(mentah);
                        byte[] pcm16 = mentah;
                        if (outEncoding == 4) { // PCM float -> 16-bit
                            int n = mentah.length / 4;
                            pcm16 = new byte[n * 2];
                            ByteBuffer fb = ByteBuffer.wrap(mentah)
                                    .order(ByteOrder.LITTLE_ENDIAN);
                            ByteBuffer ob = ByteBuffer.wrap(pcm16)
                                    .order(ByteOrder.LITTLE_ENDIAN);
                            for (int i = 0; i < n; i++) {
                                float v = fb.getFloat(i * 4);
                                int s16 = (int) (v * 32767f);
                                if (s16 > 32767) s16 = 32767;
                                if (s16 < -32768) s16 = -32768;
                                ob.putShort(i * 2, (short) s16);
                            }
                        }
                        byte[] hasil48 = resampler.ubah(pcm16);
                        byte[] gabung = new byte[siap.length + hasil48.length];
                        System.arraycopy(siap, 0, gabung, 0, siap.length);
                        System.arraycopy(hasil48, 0, gabung, siap.length, hasil48.length);
                        int blokBytes = 960 * 2 * 2; // 20ms 48k stereo 16-bit
                        int posisi = 0;
                        // Buffer bunyi: kumpulkan 2 detik PCM dulu sebelum
                        // blok pertama dikirim, supaya gangguan jaringan/
                        // decode sesaat tidak langsung jadi bunyi berhenti.
                        if (!mulaiKirim && !keluarSelesai
                                && gabung.length < 48000 * 2 * 2 * 2) {
                            siap = gabung;
                            codec.releaseOutputBuffer(outIdx, false);
                            continue;
                        }
                        if (!mulaiKirim) {
                            mulaiKirim = true;
                            mulaiNs = System.nanoTime();
                            log("Buffer bunyi siap " + (gabung.length / 1024)
                                    + " KB PCM, mulai kirim suara"
                                    + (sumber == null ? " dari file lokal."
                                            : ", buffer unduhan "
                                                    + (sumber.byteTerunduh() / 1024)
                                                    + " KB dari "
                                                    + (sumber.panjangTotal() / 1024) + " KB."));
                        }
                        while (posisi + blokBytes <= gabung.length
                                && jalan && !berhentiLagu) {
                            while (jeda && jalan && !berhentiLagu) {
                                tidur(200);
                                mulaiNs = System.nanoTime()
                                        - frameTerkirim * 1000000000L / 48000;
                                frameTerakhirMs = System.currentTimeMillis();
                            }
                            byte[] blok = new byte[blokBytes];
                            System.arraycopy(gabung, posisi, blok, 0, blokBytes);
                            posisi += blokBytes;
                            // Ukur keras suara sebelum dikirim.
                            for (int i = 0; i + 1 < blok.length; i += 2) {
                                int v = (blok[i] & 0xff) | (blok[i + 1] << 8);
                                if (v > 32767) v -= 65536;
                                int av = Math.abs(v);
                                if (av > peak) peak = av;
                            }
                            long sekarangMs = System.currentTimeMillis();
                            if (blokTerakhirMs > 0 && sekarangMs - blokTerakhirMs > 1000)
                                log("Bunyi tersendat " + (sekarangMs - blokTerakhirMs)
                                        + " ms di detik ke-" + (frameTerkirim / 48000)
                                        + " lagu, buffer unduhan "
                                        + (sumber == null ? "file lokal"
                                                : (sumber.byteTerunduh() / 1024) + " KB dari "
                                                        + (sumber.panjangTotal() / 1024)
                                                        + " KB, selesai=" + sumber.unduhSelesai())
                                        + ", lagu dilanjutkan.");
                            blokTerakhirMs = sekarangMs;
                            boolean ok = kirimBlok(blok);
                            if (ok) blokBerhasilInsert++; else blokGagalInsert++;
                            frameTerkirim += 960;
                            frameTerakhir = frameTerkirim;
                            frameTerakhirMs = System.currentTimeMillis();
                            if (!logBlokPertama) {
                                logBlokPertama = true;
                                log("Blok suara pertama dikirim 48000 Hz stereo, "
                                        + "insertAudioBlock="
                                        + (ok ? "BERHASIL" : "DITOLAK SDK"));
                                // Keterangan ke peminta tidak cuma
                                // "mencari dan mengunduh": kabari saat
                                // lagu benar-benar mulai diputar.
                                if (ok && pemintaTerakhir > 0)
                                    kirimPesan(pemintaTerakhir,
                                            "Memutar: " + laguSekarang);
                            }
                            if (blokBerhasilInsert == 0 && blokGagalInsert >= 50)
                                throw new Exception("SDK TeamTalk menolak semua "
                                        + "blok suara (insertAudioBlock=false 50x). "
                                        + "Robot mungkin belum masuk channel "
                                        + "atau tidak punya izin transmit suara.");
                            if (!logLimaDetik && frameTerkirim >= 48000L * 5) {
                                logLimaDetik = true;
                                double db = peak > 0
                                        ? 20 * Math.log10(peak / 32768.0) : -99;
                                log("Suara sesudah 5 detik: frame " + frameTerkirim
                                        + ", blok diterima SDK " + blokBerhasilInsert
                                        + ", ditolak " + blokGagalInsert
                                        + ", keras puncak " + peak + " ("
                                        + String.format("%.1f", db) + " dB)"
                                        + (sumber == null ? ""
                                                : ", buffer unduhan "
                                                        + (sumber.byteTerunduh() / 1024)
                                                        + " KB dari "
                                                        + (sumber.panjangTotal() / 1024) + " KB")
                                        + ", lagu: " + laguSekarang);
                                if (peak == 0)
                                    throw new Exception("Hasil decode hening total "
                                            + "(peak 0) sesudah 5 detik, decoder "
                                            + "mengeluarkan suara kosong.");
                            }
                            if (frameTerkirim >= laporJalanBerikut) {
                                laporJalanBerikut += 48000L * 30;
                                log("Lagu jalan detik " + (frameTerkirim / 48000)
                                        + " dari " + durasiDtk + ", "
                                        + (sumber == null ? "file lokal"
                                                : sumber.ringkasan())
                                        + ", lock: " + RobotService.statusLock());
                            }
                            long targetNs = mulaiNs + frameTerkirim * 1000000000L / 48000;
                            long sekarangNs = System.nanoTime();
                            // Anti-ledakan: sesudah tersendat jangan kirim
                            // blok meledak mengejar ketertinggalan, itu
                            // membuat antrean SDK membuang suara. Geser
                            // jam kirim, cukup kejar 250 ms.
                            if (targetNs < sekarangNs - 250000000L) {
                                mulaiNs += (sekarangNs - 250000000L) - targetNs;
                                targetNs = mulaiNs + frameTerkirim * 1000000000L / 48000;
                            }
                            long tungguMs = (targetNs - System.nanoTime()) / 1000000L;
                            if (tungguMs > 2) tidur(Math.min(tungguMs, 100));
                        }
                        int sisaPanjang = gabung.length - posisi;
                        siap = new byte[sisaPanjang];
                        System.arraycopy(gabung, posisi, siap, 0, sisaPanjang);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                }
            }
        } finally {
            if (berhentiLagu)
                log("Lagu berhenti karena perintah, frame terkirim "
                        + frameTerkirim + ", blok diterima SDK "
                        + blokBerhasilInsert + ", ditolak " + blokGagalInsert
                        + ", keras puncak " + peak);
            else if (keluarSelesai && durasiDtk > 0
                    && frameTerkirim < (durasiDtk - 5) * 48000L) {
                // Decoder mengira file habis padahal lagu belum selesai:
                // ini berhenti di tengah, BUKAN lagu selesai. Catat
                // keterangan kesalahan lengkap dan lempar sebagai
                // kegagalan supaya pop up Salin kegagalan tampil
                // (keluhan Emon 15 Des 2026 07.49-07.50).
                berhentiTengah = true;
                infoBerhentiTengah = "KESALAHAN lagu berhenti di tengah di detik "
                        + (frameTerkirim / 48000) + " dari " + durasiDtk
                        + " detik, lagu: " + laguSekarang
                        + ", frame terkirim " + frameTerkirim
                        + ", blok diterima SDK " + blokBerhasilInsert
                        + ", ditolak " + blokGagalInsert
                        + ", keras puncak " + peak
                        + ", sample terakhir extractor detik "
                        + (sampleTerakhirUs < 0 ? "tidak diketahui"
                                : String.valueOf(sampleTerakhirUs / 1000000L))
                        + ", " + (sumber == null ? "file lokal"
                                : sumber.ringkasan())
                        + ", lock: " + RobotService.statusLock()
                        + ". Decoder mengira file habis sebelum lagu selesai.";
                log(infoBerhentiTengah);
            } else if (keluarSelesai)
                log("Lagu selesai, frame terkirim " + frameTerkirim
                        + ", blok diterima SDK " + blokBerhasilInsert
                        + ", ditolak " + blokGagalInsert
                        + ", keras puncak " + peak
                        + ", durasi lagu " + durasiDtk + " detik, "
                        + (sumber == null ? "file lokal" : sumber.ringkasan()));
            // Akhiri sesi audio input dengan blok kosong pola Alfia
            // (nSamples=0, lpRawAudio kosong, nStreamID sama), supaya
            // sesi berikutnya bersih. Dokumentasi SDK: sesi berakhir
            // saat blok kosong di-insert.
            if (tt != null && (blokBerhasilInsert > 0 || blokGagalInsert > 0)) {
                try {
                    AudioBlock akhir = new AudioBlock();
                    akhir.nStreamID = streamIdSekarang;
                    akhir.nSampleRate = 48000;
                    akhir.nChannels = 2;
                    akhir.nSamples = 0;
                    akhir.lpRawAudio = new byte[0];
                    akhir.uSampleIndex = 0;
                    boolean okAkhir = tt.insertAudioBlock(akhir);
                    log("Sesi suara diakhiri (blok kosong streamID "
                            + streamIdSekarang + "): "
                            + (okAkhir ? "BERHASIL" : "DITOLAK SDK"));
                } catch (Throwable ignored) {}
            }
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            ex.release();
        }
        if (berhentiTengah) throw new Exception(infoBerhentiTengah);
    }

    // Blok SELALU 48000 Hz stereo (v0.16), hasil insertAudioBlock dicek.
    // Perbaikan laporan Emon 15 Des 2026 07.23 (blok DITOLAK SDK 50x):
    // akar terbukti enableVoiceTransmission(true) lama (lihat
    // joinChannel). Bentuk blok disamakan persis Alfia Android
    // (dex base.apk T/b1): nStreamID = ID sesi naik 1..250,
    // uSampleIndex selalu 0 (dokumentasi SDK: diabaikan),
    // uStreamTypes tidak diisi (0; insert memang selalu
    // STREAMTYPE_VOICE menurut TeamTalk.h).
    private boolean kirimBlok(byte[] pcm48kStereo) {
        if (tt == null) return false;
        if (volume != 100) {
            ByteBuffer bb = ByteBuffer.wrap(pcm48kStereo).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i + 1 < pcm48kStereo.length; i += 2) {
                int s = bb.getShort(i);
                s = s * volume / 100;
                if (s > 32767) s = 32767;
                if (s < -32768) s = -32768;
                bb.putShort(i, (short) s);
            }
        }
        AudioBlock blok = new AudioBlock();
        blok.nStreamID = streamIdSekarang;
        blok.nSampleRate = 48000;
        blok.nChannels = 2;
        blok.nSamples = 960; // 20ms di 48000 Hz
        blok.lpRawAudio = pcm48kStereo;
        blok.uSampleIndex = 0;
        // uStreamTypes sengaja 0 seperti Alfia.
        return tt.insertAudioBlock(blok);
    }

    // Resampler streaming ke 48000 Hz stereo (interpolasi linear,
    // fase dijaga antar potongan decode supaya tidak putus-putus).
    private static class Resample48k {
        private final int rateSumber;
        private final int channelSumber;
        private short[] sisa = new short[0]; // stereo interleaved
        private double posisi = 0; // posisi baca dalam frame sisa
        Resample48k(int rateSumber, int channelSumber) {
            this.rateSumber = rateSumber;
            this.channelSumber = Math.max(1, channelSumber);
        }
        // pcm16 interleaved -> byte 48k stereo (bisa kosong kalau
        // potongannya belum cukup untuk interpolasi).
        byte[] ubah(byte[] pcm) {
            int frames = pcm.length / (2 * channelSumber);
            short[] stereo = new short[sisa.length + frames * 2];
            System.arraycopy(sisa, 0, stereo, 0, sisa.length);
            ByteBuffer bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            int w = sisa.length;
            for (int f = 0; f < frames; f++) {
                short kiri = bb.getShort((f * channelSumber) * 2);
                short kanan = channelSumber >= 2
                        ? bb.getShort((f * channelSumber + 1) * 2) : kiri;
                stereo[w++] = kiri; stereo[w++] = kanan;
            }
            int totalFrames = stereo.length / 2;
            double langkah = (double) rateSumber / 48000.0;
            java.io.ByteArrayOutputStream keluar = new java.io.ByteArrayOutputStream();
            ByteBuffer ob = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
            while (posisi + 1 < totalFrames) {
                int i = (int) posisi;
                double frac = posisi - i;
                for (int c = 0; c < 2; c++) {
                    int a = stereo[i * 2 + c];
                    int b = stereo[(i + 1) * 2 + c];
                    int v = (int) Math.round(a + (b - a) * frac);
                    ob.clear(); ob.putShort((short) v);
                    keluar.write(ob.array(), 0, 2);
                }
                posisi += langkah;
            }
            int buang = Math.min((int) posisi, totalFrames);
            int sisaFrames = totalFrames - buang;
            sisa = new short[sisaFrames * 2];
            System.arraycopy(stereo, buang * 2, sisa, 0, sisaFrames * 2);
            posisi -= buang;
            return keluar.toByteArray();
        }
    }

    private void tidur(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
