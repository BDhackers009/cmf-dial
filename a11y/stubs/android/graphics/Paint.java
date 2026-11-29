package android.graphics;
public class Paint {
  public static final int ANTI_ALIAS_FLAG = 1;
  public enum Style { FILL, STROKE, FILL_AND_STROKE }
  public enum Align { LEFT, CENTER, RIGHT }
  public Paint() {}
  public Paint(int flags) {}
  public void setAntiAlias(boolean b) {}
  public void setColor(int c) {}
  public void setStyle(Style s) {}
  public void setStrokeWidth(float w) {}
  public void setStrokeCap(Cap c) {}
  public enum Cap { BUTT, ROUND, SQUARE }
  public void setTextSize(float s) {}
  public void setTextAlign(Align a) {}
  public Align getTextAlign() { return Align.LEFT; }
  public void setLetterSpacing(float spacing) {}
  public Typeface setTypeface(Typeface t) { return t; }
  public Shader setShader(Shader s) { return s; }
  public void setShadowLayer(float r, float dx, float dy, int c) {}
  public float measureText(String s) { return 0; }
}
