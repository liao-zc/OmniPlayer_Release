package com.github.catvod.utils;

import org.json.JSONObject;

/** TVBox spider dialog callback API. Dialog UI belongs to the hosting app. */
public final class Dialog implements AutoCloseable {
    public interface Callback { JSONObject onAction(JSONObject event) throws Exception; }
    public JSONObject show(JSONObject options) { return options; }
    public JSONObject show(JSONObject options, Callback callback) { return options; }
    @Override public void close() { }
}
