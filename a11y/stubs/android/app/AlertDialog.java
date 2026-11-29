package android.app;
public class AlertDialog {
  public static class Builder {
    public Builder(android.content.Context context) {}
    public Builder setTitle(CharSequence title) { return this; }
    public Builder setSingleChoiceItems(CharSequence[] items, int checkedItem,
        android.content.DialogInterface.OnClickListener listener) { return this; }
    public Builder setItems(CharSequence[] items,
        android.content.DialogInterface.OnClickListener listener) { return this; }
    public AlertDialog show() { return null; }
  }
}
