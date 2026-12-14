package dk.bearware;

// Jembatan JNI minimal Robot HP Emon ke libTeamTalk5-jni.so (SDK TeamTalk Android
// resmi BearWare, diunduh otomatis oleh aplikasi). Hanya metode yang dipakai robot.
public abstract class TeamTalkBase implements AutoCloseable {
    private long ttInst = 0;

    public TeamTalkBase(boolean poll) {
        if (poll) ttInst = initTeamTalkPoll();
    }

    private native long initTeamTalkPoll();
    public static native String getVersion();
    public static native String getErrorMessage(int nErrorNo);

    public native boolean connect(String szHostAddress, int nTcpPort, int nUdpPort,
                                  int nLocalTcpPort, int nLocalUdpPort, boolean bEncrypted);
    public native boolean disconnect();
    public native int doLogin(String szNickname, String szUsername, String szPassword);
    public native int doLogout();
    public native int doJoinChannelByID(int nChannelID, String szPassword);
    public native int doLeaveChannel();
    public native int doChangeNickname(String szNickname);
    public native int doChangeStatus(int nStatusMode, String szStatusMsg);
    public native int doTextMessage(TextMessage textmessage);
    public native int doPing();

    public native boolean getMessage(TTMessage pMsg, int nTimeoutMs);
    public native int getFlags();
    public native int getMyUserID();
    public native int getMyChannelID();
    public native int getRootChannelID();
    public native int getChannelIDFromPath(String szChannelPath);
    public native String getChannelPath(int nChannelID);
    public native boolean getChannel(int nChannelID, Channel lpChannel);
    public native boolean getUser(int nUserID, User lpUser);

    public native boolean enableVoiceTransmission(boolean bEnable);
    public native boolean enableVoiceActivation(boolean bEnable);
    public native boolean insertAudioBlock(AudioBlock lpAudioBlock);
    public native boolean setSoundOutputMute(boolean bMute);
    public native boolean closeTeamTalk();

    @Override public void close() {
        try { disconnect(); } catch (Throwable ignored) {}
        try { closeTeamTalk(); } catch (Throwable ignored) {}
    }
}
