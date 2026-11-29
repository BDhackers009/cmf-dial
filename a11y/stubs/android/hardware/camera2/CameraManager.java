package android.hardware.camera2;
public class CameraManager {
  public String[] getCameraIdList() { return new String[0]; }
  public CameraCharacteristics getCameraCharacteristics(String cameraId) { return null; }
  public void setTorchMode(String cameraId, boolean enabled) {}
}
