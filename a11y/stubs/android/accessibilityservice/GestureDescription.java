package android.accessibilityservice;
import android.graphics.Path;
public class GestureDescription {
  public static class StrokeDescription {
    public StrokeDescription(Path path, long startTime, long duration) {}
  }
  public static class GestureResultCallback {}
  public static class Builder {
    public Builder addStroke(StrokeDescription s) { return this; }
    public GestureDescription build() { return null; }
  }
}
