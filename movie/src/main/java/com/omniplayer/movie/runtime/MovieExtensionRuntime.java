package com.omniplayer.movie.runtime;

import android.content.Context;
import com.github.catvod.Runtime;
import com.github.catvod.crawler.Spider;
import com.github.catvod.net.Net;
import com.github.catvod.utils.Local;
import com.omniplayer.core.media.MediaHttpTimeouts;
import dalvik.system.DexClassLoader;
import java.io.File;
import java.net.URL;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Loads external Java providers behind a movie feature-local runtime boundary. */
public final class MovieExtensionRuntime {
    private static final ConcurrentHashMap<String, Class<? extends Spider>> CLASSES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, DexClassLoader> LOADERS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Object> JAR_LOCKS = new ConcurrentHashMap<>();
    private MovieExtensionRuntime() { }

    public static String search(Context context, MovieExtensionProvider provider, String keyword) throws Exception {
        return withExtension(context, provider, plugin -> plugin.searchContent(keyword, false));
    }
    public static String recommendations(Context context, MovieExtensionProvider provider) throws Exception {
        return withExtension(context, provider, Spider::homeVideoContent);
    }
    public static String detail(Context context, MovieExtensionProvider provider, String id) throws Exception {
        return withExtension(context, provider, plugin -> plugin.detailContent(List.of(id)));
    }
    public static String player(Context context, MovieExtensionProvider provider, String flag, String id) throws Exception {
        return withExtension(context, provider, plugin -> plugin.playerContent(flag, id, List.of()));
    }

    private interface PluginCall { String call(Spider plugin) throws Exception; }
    private static String withExtension(Context context, MovieExtensionProvider provider, PluginCall call) throws Exception {
        String[] spec = provider.getJavaExtensionJar().split(";");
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
        if (jarUrl.isEmpty()) throw new IllegalArgumentException("TVBox Java extension JAR URL is missing");
        boolean inferredClass = className.isEmpty();
        if (inferredClass) className = "com.github.catvod.spider." + provider.getApi().replaceFirst("^csp_", "");
        Runtime.initialize(context);
        String cacheKey = jarUrl + "#" + className + "#" + expectedMd5;
        final String requestedClass = className;
        final String checksum = expectedMd5;
        final boolean allowGuardClassFallback = inferredClass;
        Class<? extends Spider> type = CLASSES.computeIfAbsent(cacheKey, ignored -> {
            try { return loadExtension(context, jarUrl, requestedClass, checksum, allowGuardClassFallback); }
            catch (Exception error) { throw new IllegalStateException(error); }
        });
        Spider bootstrap = new Spider() { };
        bootstrap.siteKey = provider.getKey();
        bootstrap.net = new Net();
        bootstrap.net.setDefaultHeaders(provider.getHeaders());
        bootstrap.local = new Local(provider.getKey());
        bootstrap.context = context;
        Spider.register(bootstrap);
        try {
            Spider extension = type.getDeclaredConstructor().newInstance();
            extension.siteKey = provider.getKey();
            extension.net = new Net();
            extension.net.setDefaultHeaders(provider.getHeaders());
            extension.local = new Local(provider.getKey());
            extension.context = context;
            Spider.register(extension);
            try {
                extension.init(context, provider.getExtension());
                // Some third-party extensions override init without calling the SDK base implementation.
                extension.context = context;
                return call.call(extension);
            } catch (Error error) {
                if ((context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                    android.util.Log.w("MovieExtensionCompatibility", "TVBox extension failed for " + provider.getKey(), error);
                }
                throw error;
            } finally {
                Spider.unregister(extension);
                extension.close();
            }
        } finally {
            Spider.unregister(bootstrap);
            bootstrap.close();
        }
    }

    private static Class<? extends Spider> loadExtension(Context context, String jarUrl, String className, String expectedMd5, boolean allowGuardClassFallback) throws Exception {
        File directory = new File(context.getCodeCacheDir(), "movie-extensions");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IllegalStateException("Cannot create extension cache");
        }
        File jar = new File(directory, Integer.toHexString(jarUrl.hashCode()) + ".jar");
        Object lock = JAR_LOCKS.computeIfAbsent(jar.getAbsolutePath(), ignored -> new Object());
        synchronized (lock) {
            if (!jar.isFile() || jar.length() == 0 || !matchesMd5(jar, expectedMd5)) {
                if (jar.exists() && !jar.delete()) throw new IllegalStateException("Cannot replace invalid extension cache");
                File temporary = new File(directory, jar.getName() + ".part");
                if (temporary.exists() && !temporary.delete()) throw new IllegalStateException("Cannot reset extension download");
                URL url = new URL(jarUrl);
                java.net.URLConnection connection = url.openConnection();
                connection.setConnectTimeout(MediaHttpTimeouts.CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(MediaHttpTimeouts.READ_TIMEOUT_MS);
                try (java.io.InputStream input = connection.getInputStream(); java.io.FileOutputStream output = new java.io.FileOutputStream(temporary)) {
                    byte[] buffer = new byte[16384];
                    int count;
                    long total = 0;
                    while ((count = input.read(buffer)) >= 0) {
                        total += count;
                    if (total > 64L * 1024 * 1024) throw new IllegalStateException("Java extension exceeds 64 MiB");
                        output.write(buffer, 0, count);
                    }
                }
                if (!matchesMd5(temporary, expectedMd5)) throw new SecurityException("Spider JAR MD5 mismatch");
                if (!temporary.renameTo(jar)) throw new IllegalStateException("Cannot finalize extension JAR cache");
            }
            if (!matchesMd5(jar, expectedMd5)) throw new SecurityException("Spider JAR MD5 mismatch");
            if (jar.canWrite() && !jar.setReadOnly()) throw new SecurityException("Cannot make extension JAR read-only");
        }
        DexClassLoader loader = LOADERS.computeIfAbsent(jarUrl, ignored ->
                new DexClassLoader(jar.getAbsolutePath(), directory.getAbsolutePath(), null, context.getClassLoader()));
        Class<?> loaded;
        try {
            loaded = loader.loadClass(className);
        } catch (ClassNotFoundException missingPrimaryClass) {
            if (!allowGuardClassFallback) throw missingPrimaryClass;
            try {
                loaded = loader.loadClass(className + "Guard");
            } catch (ClassNotFoundException missingGuardClass) {
                missingPrimaryClass.addSuppressed(missingGuardClass);
                throw missingPrimaryClass;
            }
        }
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
