package android.hardware.camera2;
public class CameraCharacteristics {
  public static final int LENS_FACING_FRONT = 0;
  public static final int LENS_FACING_BACK = 1;
  public static class Key<T> {}
  public static final Key<Integer> LENS_FACING = new Key<Integer>();
  public static final Key<Boolean> FLASH_INFO_AVAILABLE = new Key<Boolean>();
  public <T> T get(Key<T> key) { return null; }
}
