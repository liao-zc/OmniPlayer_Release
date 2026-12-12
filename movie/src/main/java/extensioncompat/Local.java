package com.github.catvod.utils;

import android.content.Context;
import android.content.SharedPreferences;

import com.github.catvod.Runtime;

public final class Local {
    private final String name;
    public Local(String siteKey) { name = "movie-tvbox-local-" + Integer.toHexString(String.valueOf(siteKey).hashCode()); }
    private SharedPreferences preferences() { return Runtime.context().getSharedPreferences(name, Context.MODE_PRIVATE); }
    public String get(String key) { return preferences().getString(key, null); }
    public void set(String key, String value) { preferences().edit().putString(key, value).apply(); }
    public void delete(String key) { preferences().edit().remove(key).apply(); }
    public void clear() { preferences().edit().clear().apply(); }
}
