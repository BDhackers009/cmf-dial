package android.content;
public class Context {
  public static final int RECEIVER_EXPORTED = 2;
  public static final int RECEIVER_NOT_EXPORTED = 4;
  public static final String AUDIO_SERVICE = "audio";
  public static final String CAMERA_SERVICE = "camera";
  public Object getSystemService(String name) { return null; }
  public void startActivity(Intent i) {}
  public android.content.pm.PackageManager getPackageManager() { return null; }
  public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) { return null; }
  public Intent registerReceiver(BroadcastReceiver r, IntentFilter f, int flags) { return null; }
  public Intent registerReceiver(BroadcastReceiver r, IntentFilter f, String permission, android.os.Handler h) { return null; }
  public Intent registerReceiver(BroadcastReceiver r, IntentFilter f, String permission, android.os.Handler h, int flags) { return null; }
  public void unregisterReceiver(BroadcastReceiver r) {}
  public void sendBroadcast(Intent i) {}
  public android.content.res.Resources getResources() { return null; }
  public java.io.File getFilesDir() { return null; }
}
