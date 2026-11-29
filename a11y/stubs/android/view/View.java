package android.view;
import android.content.Context;
import android.graphics.Canvas;
public class View {
  public View() {}
  public View(Context c) {}
  protected void onDraw(Canvas c) {}
  public boolean onTouchEvent(MotionEvent e) { return false; }
  public int getWidth() { return 0; }
  public int getHeight() { return 0; }
  public void invalidate() {}
  public void postInvalidateDelayed(long ms) {}
  public void setFocusable(boolean b) {}
  public void setBackgroundColor(int color) {}
  public void setPadding(int left, int top, int right, int bottom) {}
  public void setLayoutParams(ViewGroup.LayoutParams params) {}
  public void setContentDescription(CharSequence cd) {}
  public void setOnClickListener(OnClickListener l) {}
  public interface OnClickListener { void onClick(View v); }
}
