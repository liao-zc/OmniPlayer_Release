package com.omniplayer.movie.runtime;

import android.content.Context;
import com.github.catvod.Runtime;
import com.github.catvod.crawler.Spider;
import com.github.catvod.net.Net;
import com.github.catvod.utils.Local;
import dalvik.system.DexClassLoader;
import java.io.File;
import java.net.URL;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Loads TVBox Java spiders behind a feature-local runtime boundary. */
public final class TvBoxJavaSpiderRuntime {
    private static final ConcurrentHashMap<String, Class<? extends Spider>> CLASSES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, DexClassLoader> LOADERS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Object> JAR_LOCKS = new ConcurrentHashMap<>();
    private TvBoxJavaSpiderRuntime() { }

    public static String search(Context context, TvBoxScriptProvider provider, String keyword) throws Exception {
        return withSpider(context, provider, spider -> spider.searchContent(keyword, false));
    }
    public static String recommendations(Context context, TvBoxScriptProvider provider) throws Exception {
        return withSpider(context, provider, Spider::homeVideoContent);
    }
    public static String detail(Context context, TvBoxScriptProvider provider, String id) throws Exception {
        return withSpider(context, provider, spider -> spider.detailContent(List.of(id)));
    }
    public static String player(Context context, TvBoxScriptProvider provider, String flag, String id) throws Exception {
        return withSpider(context, provider, spider -> spider.playerContent(flag, id, List.of()));
    }

    private interface SpiderCall { String call(Spider spider) throws Exception; }
    private static String withSpider(Context context, TvBoxScriptProvider provider, SpiderCall call) throws Exception {
        String[] spec = provider.getSpider().split(";");
        String jarUrl = spec[0].trim();
        String className = spec.length > 1 ? spec[spec.length - 1].trim() : "";
        String expectedMd5 = "";
        if (spec.length > 2 && spec[1].trim().equalsIgnoreCase("md5")) {
            expectedMd5 = spec[2].trim();
            className = "";
        } else if (spec.length > 2 && spec[1].trim().matches("(?i)[0-9a-f]{32}")) {
            expectedMd5 = spec[1].trim();
            className = spec[2].trim();
        }
        if (jarUrl.isEmpty()) throw new IllegalArgumentException("TVBox Java spider JAR URL is missing");
        if (className.isEmpty()) className = "com.github.catvod.spider." + provider.getApi().replaceFirst("^csp_", "");
        Runtime.initialize(context);
        String cacheKey = jarUrl + "#" + className + "#" + expectedMd5;
        final String requestedClass = className;
        final String checksum = expectedMd5;
        Class<? extends Spider> type = CLASSES.computeIfAbsent(cacheKey, ignored -> {
            try { return loadSpider(context, jarUrl, requestedClass, checksum); }
            catch (Exception error) { throw new IllegalStateException(error); }
        });
        Spider spider = type.getDeclaredConstructor().newInstance();
        spider.siteKey = provider.getKey();
        spider.net = new Net();
        spider.net.setDefaultHeaders(provider.getHeaders());
        spider.local = new Local(provider.getKey());
        spider.context = context;
        try {
            spider.init(context, provider.getExtension());
            // Some third-party spiders override init without calling the SDK base implementation.
            spider.context = context;
            return call.call(spider);
        } finally { spider.close(); }
    }

    private static Class<? extends Spider> loadSpider(Context context, String jarUrl, String className, String expectedMd5) throws Exception {
        File directory = new File(context.getCodeCacheDir(), "tvbox-spiders");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IllegalStateException("Cannot create spider cache");
        }
        File jar = new File(directory, Integer.toHexString(jarUrl.hashCode()) + ".jar");
        Object lock = JAR_LOCKS.computeIfAbsent(jar.getAbsolutePath(), ignored -> new Object());
        synchronized (lock) {
            if (!jar.isFile() || jar.length() == 0 || !matchesMd5(jar, expectedMd5)) {
                if (jar.exists() && !jar.delete()) throw new IllegalStateException("Cannot replace invalid spider cache");
                File temporary = new File(directory, jar.getName() + ".part");
                if (temporary.exists() && !temporary.delete()) throw new IllegalStateException("Cannot reset spider download");
                URL url = new URL(jarUrl);
                java.net.URLConnection connection = url.openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                try (java.io.InputStream input = connection.getInputStream(); java.io.FileOutputStream output = new java.io.FileOutputStream(temporary)) {
                    byte[] buffer = new byte[16384];
                    int count;
                    long total = 0;
                    while ((count = input.read(buffer)) >= 0) {
                        total += count;
                        if (total > 64L * 1024 * 1024) throw new IllegalStateException("Spider JAR exceeds 64 MiB");
                        output.write(buffer, 0, count);
                    }
                }
                if (!matchesMd5(temporary, expectedMd5)) throw new SecurityException("Spider JAR MD5 mismatch");
                if (!temporary.renameTo(jar)) throw new IllegalStateException("Cannot finalize spider JAR cache");
            }
            if (!matchesMd5(jar, expectedMd5)) throw new SecurityException("Spider JAR MD5 mismatch");
            if (jar.canWrite() && !jar.setReadOnly()) throw new SecurityException("Cannot make spider JAR read-only");
        }
        DexClassLoader loader = LOADERS.computeIfAbsent(jarUrl, ignored ->
                new DexClassLoader(jar.getAbsolutePath(), directory.getAbsolutePath(), null, context.getClassLoader()));
        Class<?> loaded = loader.loadClass(className);
        if (!Spider.class.isAssignableFrom(loaded)) throw new IllegalArgumentException(className + " does not extend TVBox Spider");
        @SuppressWarnings("unchecked") Class<? extends Spider> result = (Class<? extends Spider>) loaded;
        return result;
    }

    private static boolean matchesMd5(File file, String expected) throws Exception {
        if (expected == null || expected.isBlank()) return true;
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("MD5");
        try (java.io.InputStream input = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[16384];
            int count;
            while ((count = input.read(buffer)) >= 0) digest.update(buffer, 0, count);
        }
        StringBuilder actual = new StringBuilder();
        for (byte value : digest.digest()) actual.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
        return actual.toString().equalsIgnoreCase(expected);
    }
}
