package com.github.catvod.spider;

import android.app.Application;
import android.content.Context;

/** Supplies the application context expected by TVBox Java spider implementations. */
public final class Init {
    private static volatile Application context;

    private Init() { }

    public static void initialize(Context value) {
        Context application = value.getApplicationContext();
        if (application instanceof Application) context = (Application) application;
    }

    /** Spider plugins use this hook before private app storage access; no runtime grant is needed. */
    public static void checkPermission() { }

    public static Application context() {
        Application value = context;
        if (value == null) throw new IllegalStateException("TVBox spider application context is not initialized");
        return value;
    }
}
