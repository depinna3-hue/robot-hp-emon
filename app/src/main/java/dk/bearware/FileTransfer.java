package dk.bearware;
// Jembatan JNI minimal Robot HP Emon: field harus cocok dengan SDK TeamTalk Android.
public class FileTransfer {
    public boolean bInbound;
    public int nChannelID;
    public long nFileSize;
    public int nStatus;
    public int nTransferID;
    public long nTransferred;
    public String szLocalFilePath;
    public String szRemoteFileName;
}
