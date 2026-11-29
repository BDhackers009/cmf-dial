package android.content;
public class Intent {
  public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000;
  public Intent() {}
  public Intent(String action) {}
  public Intent(Context packageContext, Class<?> cls) {}
  public String getAction() { return null; }
  public boolean hasExtra(String name) { return false; }
  public String getStringExtra(String name) { return null; }
  public long getLongExtra(String name, long defaultValue) { return defaultValue; }
  public boolean getBooleanExtra(String name, boolean defaultValue) { return defaultValue; }
  public Intent addFlags(int flags) { return this; }
  public Intent setAction(String action) { return this; }
  public Intent addCategory(String category) { return this; }
  public Intent setPackage(String packageName) { return this; }
  public Intent putExtra(String name, String value) { return this; }
  public Intent putExtra(String name, boolean value) { return this; }
}
