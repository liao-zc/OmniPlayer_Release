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
        if (runnable != null) executor.execute(() -> {
            try {
                runnable.run();
            } catch (Throwable error) {
                android.util.Log.w("MovieSpiderCompatibility", "TVBox spider background task failed", error);
            }
        });
    }

    /** Executor alias used by another bundled Java spider generation. */
    public static void execute(Runnable runnable) {
        run(runnable);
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
