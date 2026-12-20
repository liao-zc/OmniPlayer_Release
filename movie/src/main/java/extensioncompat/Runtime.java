package com.github.catvod;

import android.app.Activity;
import android.content.Context;
import java.lang.ref.WeakReference;

/** Minimal host bridge exposed to TVBox Java spider plugins. */
public final class Runtime {
    private static volatile Context context;
    private static final ThreadLocal<Context> storageContext = new ThreadLocal<>();
    private static volatile WeakReference<Activity> activity = new WeakReference<>(null);

    private Runtime() { }

    public static void initialize(Context value) {
        context = value.getApplicationContext();
        com.github.catvod.spider.Init.initialize(value);
        if (value instanceof Activity) activity = new WeakReference<>((Activity) value);
    }
    public static void initialize(Context value, Context storageContext) {
        initialize(value);
        Runtime.storageContext.set(storageContext);
    }
    public static Context context() {
        Context value = storageContext.get();
        if (value == null) value = com.github.catvod.crawler.Spider.currentContext();
        if (value == null) value = context;
        if (value == null) throw new IllegalStateException("TVBox spider host is not initialized");
        return value;
    }
    public static void clearStorageContext() { storageContext.remove(); }
    public static void runWithStorageContext(Context value, Runnable runnable) {
        Context previous = storageContext.get();
        storageContext.set(value);
        try { runnable.run(); }
        finally {
            if (previous == null) storageContext.remove();
            else storageContext.set(previous);
        }
    }
    /** Resolves the active spider for TVBox plugins using the host runtime lookup. */
    public static com.github.catvod.crawler.Spider getSpider(String siteKey) {
        return com.github.catvod.crawler.Spider.getSpider(siteKey);
    }
    public static Activity activity() { return activity.get(); }
    public static void setActivity(Activity value) { activity = new WeakReference<>(value); }
}
