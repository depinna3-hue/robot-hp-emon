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
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

// Mesin satu robot musik jalan di HP: login TeamTalk, masuk channel,
// terima perintah lewat pesan pribadi, unduh lagu pakai yt-dlp (Python),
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
    private volatile int sampleIndex = 0;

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

    public void mulai() {
        if (jalan) return;
        jalan = true;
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

    private void kerja() {
        while (jalan) {
            try {
                sambungDanLayani();
            } catch (Throwable e) {
                log("Error: " + e.getMessage());
            }
            if (jalan) {
                log("Sambungan putus, coba lagi 15 detik...");
                for (int i = 0; i < 15 && jalan; i++) tidur(1000);
            }
        }
        setKeadaan("terputus"); log("Robot berhenti.");
    }

    private void sambungDanLayani() throws Exception {
        TeamTalk5.libraryPath = Bahan.libTeamTalk(ctx).getAbsolutePath();
        TeamTalk5.loadLibrary();
        tt = new TeamTalk5();
        String host = cfg.optString("host", "").trim();
        int tcp = cfg.optInt("tcpport", 10333);
        int udp = cfg.optInt("udpport", tcp);
        if (host.isEmpty()) { log("Host masih kosong."); tidur(60000); return; }
        setKeadaan("menyambung"); log("Menyambung ke " + host + ":" + tcp + " (" + Bahan.abi() + ")...");
        if (!tt.connect(host, tcp, udp, 0, 0, false)) {
            log("Gagal mulai sambungan.");
            return;
        }
        boolean sudahLogin = false;
        boolean sudahJoin = false;
        while (jalan) {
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
                setKeadaan("gagal menyambung"); log("Sambungan gagal.");
                return;
            } else if (ev == EV_CON_LOST) {
                setKeadaan("sambungan hilang"); log("Sambungan hilang.");
                return;
            } else if (ev == EV_MYSELF_LOGGEDIN) {
                sudahLogin = true;
                setKeadaan("terhubung"); log("Login berhasil. ID saya " + tt.getMyUserID());
                String status = cfg.optString("status", "");
                if (!status.isEmpty()) tt.doChangeStatus(0, status);
                joinChannel();
                sudahJoin = true;
            } else if (ev == EV_CMD_ERROR) {
                if (msg.clienterrormsg != null)
                    log("Server menolak: " + msg.clienterrormsg.szErrorMsg);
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
    }

    private void joinChannel() {
        String channel = cfg.optString("channel", "/").trim();
        if (channel.isEmpty()) channel = "/";
        int id = tt.getChannelIDFromPath(channel);
        if (id <= 0) id = tt.getRootChannelID();
        int cmd = tt.doJoinChannelByID(id, cfg.optString("chanpasswd", ""));
        log("Masuk channel " + channel + " (id " + id + ", cmd " + cmd + ")");
        tt.enableVoiceTransmission(true);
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
            antrean.clear();
            berhentiLagu = true;
            antrean.offer(teks.substring(3).trim());
            kirimPesan(dari, "Siap, langsung putar: " + teks.substring(3).trim());
        } else if (bawah.startsWith("p ")) {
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
                    JSONObject hasil = jalankanWorker("search", q, null);
                    JSONArray r = hasil.optJSONArray("results");
                    if (r == null || r.length() == 0) { kirimPesan(dari, "Tidak ketemu."); return; }
                    StringBuilder sb = new StringBuilder("Hasil cari:\n");
                    for (int i = 0; i < r.length(); i++) {
                        JSONObject o = r.optJSONObject(i);
                        sb.append(i + 1).append(". ").append(o.optString("title")).append("\n");
                    }
                    sb.append("Putar pakai: p <judul atau link>");
                    kirimPesan(dari, sb.toString());
                } catch (Exception e) { kirimPesan(dari, "Cari gagal: " + e.getMessage()); }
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
            }
        }
    }

    private void putarSatu(String query, boolean autoplay) throws Exception {
        berhentiLagu = false;
        jeda = false;
        File folder = new File(ctx.getCacheDir(), "lagu");
        if (!folder.exists()) folder.mkdirs();
        log((autoplay ? "Autoplay: " : "Mengunduh: ") + query);
        JSONObject hasil = jalankanWorker(autoplay ? "autoplay" : "download", query, folder);
        if (!hasil.optBoolean("ok", false))
            throw new Exception(hasil.optString("error", "unduh gagal"));
        String judul = hasil.optString("title", query);
        File berkas = new File(hasil.optString("file", ""));
        laguSekarang = judul;
        log("Memutar: " + judul);
        try {
            putarFile(berkas);
        } finally {
            laguSekarang = "";
            try { berkas.delete(); } catch (Exception ignored) {}
        }
    }

    private JSONObject jalankanWorker(String perintah, String argumen, File folder) throws Exception {
        List<String> cmd = new ArrayList<String>();
        cmd.add(Bahan.pythonBin(ctx).getAbsolutePath());
        cmd.add(Bahan.ytworker(ctx).getAbsolutePath());
        cmd.add(perintah);
        cmd.add(argumen);
        if (folder != null) cmd.add(folder.getAbsolutePath());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        File bahan = Bahan.dir(ctx);
        pb.environment().put("PYTHONPATH",
                new File(bahan, "python/stdlib.zip").getAbsolutePath() + ":"
                + new File(bahan, "python/lib-dynload").getAbsolutePath());
        pb.environment().put("PYTHONDONTWRITEBYTECODE", "1");
        pb.environment().put("SSL_CERT_FILE", Bahan.cacert(ctx).getAbsolutePath());
        pb.environment().put("HOME", ctx.getFilesDir().getAbsolutePath());
        pb.environment().put("TMPDIR", ctx.getCacheDir().getAbsolutePath());
        pb.environment().put("LD_LIBRARY_PATH",
                Bahan.pythonLib(ctx).getAbsolutePath() + ":" + Bahan.binDir(ctx).getAbsolutePath());
        String cookies = cfg.optString("cookies_file", "").trim();
        if (!cookies.isEmpty()) pb.environment().put("ROBOT_COOKIES", cookies);
        String proxy = cfg.optString("proxy", "").trim();
        if (!proxy.isEmpty()) pb.environment().put("ROBOT_PROXY", proxy);
        pb.redirectErrorStream(false);
        Process proses = pb.start();
        // Baca stderr di utas lain supaya tidak macet.
        final BufferedReader err = new BufferedReader(
                new InputStreamReader(proses.getErrorStream(), "UTF-8"));
        new Thread(new Runnable() { public void run() {
            try { String l; while ((l = err.readLine()) != null) log("yt: " + l); }
            catch (Exception ignored) {}
        }}).start();
        BufferedReader out = new BufferedReader(
                new InputStreamReader(proses.getInputStream(), "UTF-8"));
        String baris, terakhir = null;
        while ((baris = out.readLine()) != null) if (!baris.trim().isEmpty()) terakhir = baris;
        proses.waitFor();
        if (terakhir == null) throw new Exception("Worker tidak memberi hasil.");
        return new JSONObject(terakhir);
    }

    // Decode audio pakai decoder HP, kirim PCM ke channel 20ms per blok.
    private void putarFile(File berkas) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(berkas.getAbsolutePath());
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
        MediaCodec codec = MediaCodec.createDecoderByType(mime);
        codec.configure(format, null, null, 0);
        codec.start();
        if (tt != null) tt.enableVoiceTransmission(true);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean masukSelesai = false;
        boolean keluarSelesai = false;
        long mulaiNs = System.nanoTime();
        long frameTerkirim = 0;
        byte[] sisa = new byte[0];
        try {
            while (jalan && !berhentiLagu && !keluarSelesai) {
                if (jeda) { tidur(200); mulaiNs = System.nanoTime()
                        - frameTerkirim * 1000000000L / sampleRate; continue; }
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
                            codec.queueInputBuffer(idx, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                        keluarSelesai = true;
                    ByteBuffer buf = codec.getOutputBuffer(outIdx);
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        byte[] pcm = new byte[info.size];
                        buf.get(pcm);
                        // Gabung sisa blok sebelumnya, potong per 20ms.
                        byte[] gabung = new byte[sisa.length + pcm.length];
                        System.arraycopy(sisa, 0, gabung, 0, sisa.length);
                        System.arraycopy(pcm, 0, gabung, sisa.length, pcm.length);
                        int frameBytes = channels * 2;
                        int blokFrames = sampleRate / 50; // 20ms
                        int blokBytes = blokFrames * frameBytes;
                        int posisi = 0;
                        while (posisi + blokBytes <= gabung.length
                                && jalan && !berhentiLagu) {
                            while (jeda && jalan && !berhentiLagu) {
                                tidur(200);
                                mulaiNs = System.nanoTime()
                                        - frameTerkirim * 1000000000L / sampleRate;
                            }
                            byte[] blok = new byte[blokBytes];
                            System.arraycopy(gabung, posisi, blok, 0, blokBytes);
                            posisi += blokBytes;
                            kirimBlok(blok, blokFrames, channels, sampleRate);
                            frameTerkirim += blokFrames;
                            // Jaga tempo realtime.
                            long targetNs = mulaiNs + frameTerkirim * 1000000000L / sampleRate;
                            long tungguMs = (targetNs - System.nanoTime()) / 1000000L;
                            if (tungguMs > 2) tidur(Math.min(tungguMs, 100));
                        }
                        int sisaPanjang = gabung.length - posisi;
                        sisa = new byte[sisaPanjang];
                        System.arraycopy(gabung, posisi, sisa, 0, sisaPanjang);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                }
            }
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            try { codec.release(); } catch (Exception ignored) {}
            ex.release();
        }
    }

    private void kirimBlok(byte[] pcm, int frames, int channels, int sampleRate) {
        if (tt == null) return;
        if (volume != 100) {
            ByteBuffer bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i + 1 < pcm.length; i += 2) {
                int s = bb.getShort(i);
                s = s * volume / 100;
                if (s > 32767) s = 32767;
                if (s < -32768) s = -32768;
                bb.putShort(i, (short) s);
            }
        }
        AudioBlock blok = new AudioBlock();
        blok.lpRawAudio = pcm;
        blok.nSamples = frames;
        blok.nChannels = channels;
        blok.nSampleRate = sampleRate;
        blok.nStreamID = 0;
        blok.uStreamTypes = 1; // STREAMTYPE_VOICE
        blok.uSampleIndex = sampleIndex;
        sampleIndex += frames;
        tt.insertAudioBlock(blok);
    }

    private void tidur(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
