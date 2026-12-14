package dk.bearware;

public class TeamTalk5 extends TeamTalkBase {
    public static volatile String libraryPath = null;
    private static boolean loaded = false;

    public TeamTalk5() { super(true); }
    private TeamTalk5(boolean poll) { super(poll); }

    public static synchronized void loadLibrary() {
        if (!loaded) {
            if (libraryPath != null) System.load(libraryPath);
            else System.loadLibrary("TeamTalk5-jni");
            loaded = true;
        }
        // Sama seperti SDK resmi: satu instance kosong untuk inisialisasi native.
        new TeamTalk5(false);
    }
}
