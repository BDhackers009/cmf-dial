package android.os;

/** Minimal stub. SDK_INT stays a runtime field so it is not inlined at compile time. */
public final class Build {
  private Build() {}

  public static final class VERSION {
    private VERSION() {}
    public static int SDK_INT;
  }
}
