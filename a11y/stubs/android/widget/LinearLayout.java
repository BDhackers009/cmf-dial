package android.widget;
public class LinearLayout extends android.view.ViewGroup {
  public static final int HORIZONTAL = 0;
  public static final int VERTICAL = 1;
  public LinearLayout(android.content.Context c) { super(c); }
  public void setOrientation(int orientation) {}
  public void setGravity(int gravity) {}
  public static class LayoutParams extends android.view.ViewGroup.MarginLayoutParams {
    public float weight;
    public int gravity;
    public LayoutParams(int width, int height) { super(width, height); }
    public LayoutParams(int width, int height, float weight) { super(width, height); this.weight = weight; }
  }
}
