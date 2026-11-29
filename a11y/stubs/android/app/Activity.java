package android.app;
import android.os.Bundle;
import android.view.View;
public class Activity extends android.content.ContextWrapper {
  protected void onCreate(Bundle savedInstanceState) {}
  protected void onResume() {}
  public android.content.Intent getIntent() { return null; }
  public void runOnUiThread(Runnable r) { r.run(); }
  public void setContentView(View view) {}
  public void finish() {}
}
