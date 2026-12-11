package com.github.catvod.crawler;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;

import com.github.catvod.Runtime;
import com.github.catvod.net.Net;
import com.github.catvod.utils.Js;
import com.github.catvod.utils.Local;
import com.github.catvod.utils.Dialog;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Binary-compatible subset of the TVBox Java spider contract. */
public abstract class Spider implements AutoCloseable {
    public Context context;
    public String siteKey;
    public Net net;
    public Local local;
    public final Js js = new Js();

    public static okhttp3.Dns safeDns() { return okhttp3.Dns.SYSTEM; }
    public Activity getActivity() { return Runtime.activity(); }
    public void init(Context context) throws Exception { this.context = context; }
    public void init(Context context, String extend) throws Exception { init(context); }
    public String homeContent(boolean filter) throws Exception { return "{\"class\":[]}"; }
    public String homeVideoContent() throws Exception { return "{\"list\":[]}"; }
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception { return "{\"list\":[]}"; }
    public String detailContent(List<String> ids) throws Exception { return "{\"list\":[]}"; }
    public String searchContent(String key, boolean quick) throws Exception { return searchContent(key, quick, "1"); }
    public String searchContent(String key, boolean quick, String pg) throws Exception { return "{\"list\":[]}"; }
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception { return "{}"; }
    public String liveContent(String url) throws Exception { return ""; }
    public boolean manualVideoCheck() throws Exception { return false; }
    public boolean isVideoFormat(String url) throws Exception { return false; }
    public Object[] proxy(Map<String, String> params) throws Exception { return new Object[]{404, "text/plain", new ByteArrayInputStream(new byte[0])}; }
    public String action(String action) throws Exception { return "{}"; }
    public static String danmakuUrl(String siteKey, String id) {
        return Uri.parse("spider://" + Uri.encode(siteKey) + "/" + Uri.encode(id)).toString();
    }
    public String danmakuUrl(String id) { return danmakuUrl(siteKey, id); }
    public String proxyUrl() { return proxyUrl(Collections.emptyMap()); }
    public String proxyUrl(Map<String, String> params) { return ""; }
    public String proxyUrl(Map<String, String> params, boolean local) { return proxyUrl(params); }
    public JSONObject dialog(JSONObject options) { return options == null ? new JSONObject() : options; }
    public JSONObject dialog(JSONObject options, Dialog.Callback callback) throws Exception { return dialog(options); }
    public final void closeDialog() { }
    public void destroy() { }
    @Override public void close() { destroy(); if (js != null) js.close(); if (net != null) net.close(); }
}
