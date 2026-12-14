package dk.bearware;
// Jembatan JNI minimal Robot HP Emon: field harus cocok dengan SDK TeamTalk Android.
public class Channel {
    public AudioConfig audiocfg;
    public AudioCodec audiocodec;
    public boolean bPassword;
    public int nChannelID;
    public long nDiskQuota;
    public int nMaxUsers;
    public int nParentID;
    public int nTimeOutTimerMediaFileMSec;
    public int nTimeOutTimerVoiceMSec;
    public int nTransmitUsersQueueDelayMSec;
    public int nUserData;
    public String szName;
    public String szOpPassword;
    public String szPassword;
    public String szTopic;
    public int[][] transmitUsers;
    public int[] transmitUsersQueue;
    public int uChannelType;
}
