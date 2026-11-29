package android.accessibilityservice;
import android.os.Handler;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.List;
public abstract class AccessibilityService extends android.app.Service {
  public static final int GLOBAL_ACTION_BACK = 1;
  public static final int GLOBAL_ACTION_HOME = 2;
  public static final int GLOBAL_ACTION_RECENTS = 3;
  public static final int GLOBAL_ACTION_LOCK_SCREEN = 8;
  public boolean performGlobalAction(int action) { return false; }
  public static class GestureResultCallback {
    public void onCompleted(GestureDescription g) {}
    public void onCancelled(GestureDescription g) {}
  }
  protected void onServiceConnected() {}
  protected abstract void onAccessibilityEvent(AccessibilityEvent event);
  protected abstract void onInterrupt();
  public boolean dispatchGesture(GestureDescription g, GestureResultCallback cb, Handler h) { return false; }
  public AccessibilityNodeInfo getRootInActiveWindow() { return null; }
  public List<AccessibilityWindowInfo> getWindows() { return null; }
}
