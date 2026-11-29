package android.view.accessibility;
import android.graphics.Rect;
public class AccessibilityWindowInfo {
  public static final int TYPE_APPLICATION = 1;
  public static final int TYPE_INPUT_METHOD = 2;
  public static final int TYPE_SYSTEM = 3;
  public void getBoundsInScreen(Rect outBounds) {}
  public AccessibilityNodeInfo getRoot() { return null; }
  public int getType() { return 0; }
  public boolean isActive() { return false; }
  public boolean isFocused() { return false; }
  public void recycle() {}
}
