package org.json;
// Minimal compile-time stub. Real implementation is provided by the framework at runtime.
// Signatures verified against /system/framework/framework.jar (classes*.dex).
public class JSONObject {
    public JSONObject() {}
    public JSONObject(String json) {}
    public JSONObject put(String name, Object value) { return this; }
    public Object opt(String name) { return null; }
    public JSONObject getJSONObject(String name) { return null; }
    public JSONObject optJSONObject(String name) { return null; }
    public String optString(String name) { return ""; }
    public String optString(String name, String fallback) { return fallback; }
    public boolean optBoolean(String name) { return false; }
    public boolean optBoolean(String name, boolean fallback) { return fallback; }
    public int optInt(String name) { return 0; }
    public int optInt(String name, int fallback) { return fallback; }
    public double optDouble(String name, double fallback) { return fallback; }
    public boolean has(String name) { return false; }
    public Object remove(String name) { return null; }
    public JSONArray names() { return null; }
    public int length() { return 0; }
    public String toString() { return ""; }
    public java.util.Iterator<String> keys() { return null; }
}
