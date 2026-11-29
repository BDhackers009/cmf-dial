package android.view;
import android.content.Context;
public class ViewGroup extends View {
  public ViewGroup(Context c) { super(c); }
  public void addView(View child) {}
  public void addView(View child, int index) {}
  public void addView(View child, LayoutParams params) {}
  public void addView(View child, int width, int height) {}
  public void removeAllViews() {}
  public static class LayoutParams {
    public static final int FILL_PARENT = -1;
    public static final int MATCH_PARENT = -1;
    public static final int WRAP_CONTENT = -2;
    public int width;
    public int height;
    public LayoutParams(int width, int height) { this.width = width; this.height = height; }
  }
  public static class MarginLayoutParams extends LayoutParams {
    public int leftMargin, rightMargin, topMargin, bottomMargin;
    public MarginLayoutParams(int width, int height) { super(width, height); }
    public void setMargins(int left, int top, int right, int bottom) {}
  }
}
