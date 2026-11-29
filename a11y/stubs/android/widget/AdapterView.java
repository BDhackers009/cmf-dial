package android.widget;
import android.view.View;
public class AdapterView extends android.view.ViewGroup {
  public AdapterView(android.content.Context c) { super(c); }
  public void setOnItemClickListener(OnItemClickListener l) {}
  public interface OnItemClickListener {
    void onItemClick(AdapterView parent, View view, int position, long id);
  }
}
