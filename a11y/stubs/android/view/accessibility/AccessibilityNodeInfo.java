package android.view.accessibility;
import android.graphics.Rect;
import java.util.List;
public class AccessibilityNodeInfo {
  public static final int ACTION_CLICK = 16;
  public static final int ACTION_SCROLL_UP = 4096;
  public static final int ACTION_SCROLL_DOWN = 8192;
  public static AccessibilityNodeInfo obtain(AccessibilityNodeInfo info) { return null; }
  public int getChildCount() { return 0; }
  public AccessibilityNodeInfo getChild(int index) { return null; }
  public boolean isClickable() { return false; }
  public boolean isScrollable() { return false; }
  public boolean isVisibleToUser() { return false; }
  public boolean refresh() { return false; }
  public AccessibilityNodeInfo getParent() { return null; }
  public List<AccessibilityAction> getActionList() { return null; }
  public boolean performAction(int action) { return false; }
  public void getBoundsInScreen(Rect outBounds) {}
  public CharSequence getPackageName() { return null; }
  public CharSequence getClassName() { return null; }
  public CharSequence getContentDescription() { return null; }
  public String getViewIdResourceName() { return null; }
  public CharSequence getText() { return null; }
  public void recycle() {}

  public static final class AccessibilityAction {
    private final int id;
    private final CharSequence label;
    public AccessibilityAction(int action, CharSequence label) {
      id = action;
      this.label = label;
    }
    public int getId() { return id; }
    public CharSequence getLabel() { return label; }
  }
}
