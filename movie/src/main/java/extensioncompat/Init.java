package com.github.catvod.spider;

import android.app.Application;
import android.app.Activity;
import android.content.Context;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Supplies the application context expected by TVBox Java spider implementations. */
public final class Init {
    private static volatile Application context;
    private static final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "tvbox-spider");
        thread.setDaemon(true);
        return thread;
    });
    /** Compatibility flag read by Java spiders compiled against the obfuscated CatVod host. */
    public static boolean f = false;
    /** Compatibility flag read by Java spiders compiled against another CatVod host revision. */
    public static boolean i = false;
    /** Compatibility state field referenced as an integer by bundled CatVod spiders. */
    public static int d = 0;

    private Init() { }

    public static void initialize(Context value) {
        Context application = value.getApplicationContext();
        if (application instanceof Application) context = (Application) application;
    }

    /** Legacy initialization hook used by Java spider builds compiled against older host runtimes. */
    public static void init(Context value) {
        initialize(value);
    }

    /** Spider plugins use this hook before private app storage access; no runtime grant is needed. */
    public static void checkPermission() { }

    /** Compatibility lookup used by recent Java spider support libraries. */
    public static com.github.catvod.crawler.Spider getSpider(String siteKey) {
        return com.github.catvod.crawler.Spider.getSpider(siteKey);
    }

    /** Async work hook used by bundled Java spiders. */
    public static void run(Runnable runnable) {
        if (runnable != null) {
            android.content.Context storageContext = com.github.catvod.Runtime.context();
            executor.execute(() -> com.github.catvod.Runtime.runWithStorageContext(storageContext, () -> {
                try {
                    runnable.run();
                } catch (Throwable error) {
                    android.util.Log.w("MovieSpiderCompatibility", "TVBox spider background task failed", error);
                }
            }));
        }
    }

    /** Executor alias used by another bundled Java spider generation. */
    public static void execute(Runnable runnable) {
        run(runnable);
    }

    /** OmniPlayer does not expose the TVBox host WebView to extensions. */
    public static boolean canOpenWebView() {
        return false;
    }

    /** TVBox plugins can request a cloud drive proxy; OmniPlayer has no host proxy to initialize. */
    public static boolean initAliProxy(String url) {
        return false;
    }

    /** TVBox plugins can request a Sing-Box proxy; OmniPlayer has no host proxy to initialize. */
    public static boolean initSingBox(String config, String localPort, String remotePort) {
        return false;
    }

    /** TVBox plugins can request Telegram search integration; OmniPlayer has no host Telegram proxy. */
    public static boolean initTGSearch(String config) {
        return false;
    }

    /** TVBox plugins can request a WGCF proxy; OmniPlayer has no host proxy to initialize. */
    public static boolean initWgcf(String config, String localPort, String remotePort) {
        return false;
    }

    public static Application context() {
        Application value = context;
        if (value == null) throw new IllegalStateException("TVBox spider application context is not initialized");
        return value;
    }

    /** Activity access used by QR and account helpers in bundled Java spiders. */
    public static Activity activity() {
        return com.github.catvod.Runtime.activity();
    }
}
