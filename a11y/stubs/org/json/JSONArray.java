package org.json;
// Minimal compile-time stub. Real implementation is provided by the framework at runtime.
public class JSONArray {
    public JSONArray() {}
    public int length() { return 0; }
    public String optString(int index) { return ""; }
    public String optString(int index, String fallback) { return fallback; }
    public JSONObject getJSONObject(int index) { return null; }
    public JSONArray put(Object value) { return this; }
}
