package android.view.accessibility;
public class AccessibilityEvent extends AccessibilityRecord {
  public static final int TYPE_VIEW_CLICKED = 1;
  public static final int TYPE_WINDOW_STATE_CHANGED = 32;
  public int getEventType() { return 0; }
  public CharSequence getPackageName() { return null; }
}
