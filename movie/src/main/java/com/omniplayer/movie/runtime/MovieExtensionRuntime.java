package com.omniplayer.movie.runtime;

import android.content.Context;
import com.github.catvod.Runtime;
import com.github.catvod.crawler.Spider;
import com.github.catvod.net.Net;
import com.github.catvod.utils.Local;
import com.omniplayer.core.FeatureDownloadDirectories;
import com.omniplayer.core.media.MediaHttpTimeouts;
import com.omniplayer.movie.MovieHttpConnection;
import dalvik.system.DexClassLoader;
import java.io.File;
import java.net.URL;
import java.util.List;
import java.util.jar.JarFile;
import java.util.concurrent.ConcurrentHashMap;

/** Loads external Java providers behind a movie feature-local runtime boundary. */
public final class MovieExtensionRuntime {
    private static final ConcurrentHashMap<String, Class<? extends Spider>> CLASSES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, DexClassLoader> LOADERS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Object> JAR_LOCKS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> INVALID_ARCHIVE_RETRY_AFTER = new ConcurrentHashMap<>();
    private static final Object CACHE_LOCK = new Object();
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
    private static boolean isHttpUrl(String address) {
        return address != null && (address.regionMatches(true, 0, "http://", 0, 7) || address.regionMatches(true, 0, "https://", 0, 8));
    }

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
        Context extensionContext = MovieExtensionStorageContext.create(context, provider.getKey());
        Runtime.initialize(context, extensionContext);
        try {
        String cacheKey = jarUrl + "#" + className + "#" + expectedMd5;
        final String requestedClass = className;
        final String checksum = expectedMd5;
        final boolean allowGuardClassFallback = inferredClass;
        Class<? extends Spider> type;
        try {
            type = CLASSES.computeIfAbsent(cacheKey, ignored -> {
                try { return loadExtension(context, jarUrl, requestedClass, checksum, allowGuardClassFallback); }
                catch (Exception error) { throw new IllegalStateException(error); }
            });
        } finally {
            trimExtensionCaches();
        }
        Spider bootstrap = new Spider() { };
        bootstrap.siteKey = provider.getKey();
        bootstrap.net = new Net();
        bootstrap.net.setDefaultHeaders(provider.getHeaders());
        bootstrap.net.setBaseUrl(isHttpUrl(provider.getApi()) ? provider.getApi() : provider.getConfigUrl());
        bootstrap.local = new Local(provider.getKey());
        bootstrap.context = extensionContext;
        Spider.register(bootstrap);
        try {
            Spider extension = type.getDeclaredConstructor().newInstance();
            extension.siteKey = provider.getKey();
            extension.net = new Net();
            extension.net.setDefaultHeaders(provider.getHeaders());
            extension.net.setBaseUrl(isHttpUrl(provider.getApi()) ? provider.getApi() : provider.getConfigUrl());
            extension.local = new Local(provider.getKey());
            extension.context = extensionContext;
            Spider.register(extension);
            try {
                extension.init(extensionContext, provider.getExtension());
                // Some third-party extensions override init without calling the SDK base implementation.
                extension.context = extensionContext;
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
        } finally {
            Runtime.clearStorageContext();
        }
    }

    /** Keep browsing large multi-source catalogs from retaining every downloaded DEX loader forever. */
    private static void trimExtensionCaches() {
        synchronized (CACHE_LOCK) {
            while (LOADERS.size() > MAX_CACHED_EXTENSION_LOADERS) {
                String entryToEvict = LOADERS.keys().nextElement();
                LOADERS.remove(entryToEvict);
                String prefix = entryToEvict + "#";
                CLASSES.keySet().removeIf(key -> key.startsWith(prefix));
                JAR_LOCKS.remove(entryToEvict);
            }
            while (CLASSES.size() > MAX_CACHED_EXTENSION_CLASSES) {
                String entryToEvict = CLASSES.keys().nextElement();
                CLASSES.remove(entryToEvict);
            }
            while (INVALID_ARCHIVE_RETRY_AFTER.size() > MAX_CACHED_EXTENSION_LOADERS) {
                INVALID_ARCHIVE_RETRY_AFTER.remove(INVALID_ARCHIVE_RETRY_AFTER.keys().nextElement());
            }
        }
    }

    private static Class<? extends Spider> loadExtension(Context context, String jarUrl, String className, String expectedMd5, boolean allowGuardClassFallback) throws Exception {
        File directory = new File(FeatureDownloadDirectories.INSTANCE.cachePath(context, "movie"), "extensions/runtime/jars");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IllegalStateException("Cannot create extension cache");
        }
        File optimizedDirectory = new File(context.getCodeCacheDir(), "movie-extensions");
        if (!optimizedDirectory.isDirectory() && !optimizedDirectory.mkdirs() && !optimizedDirectory.isDirectory()) {
            throw new IllegalStateException("Cannot create extension code cache");
        }
        File jar = new File(directory, Integer.toHexString(jarUrl.hashCode()) + ".jar");
        String invalidArchiveKey = jarUrl + "#" + expectedMd5;
        Long retryAfter = INVALID_ARCHIVE_RETRY_AFTER.get(invalidArchiveKey);
        if (retryAfter != null) {
            if (System.currentTimeMillis() < retryAfter) {
                throw new IllegalArgumentException("TVBox Java extension is not a valid JAR archive; retry is deferred");
            }
            INVALID_ARCHIVE_RETRY_AFTER.remove(invalidArchiveKey, retryAfter);
        }
        Object lock = JAR_LOCKS.computeIfAbsent(jar.getAbsolutePath(), ignored -> new Object());
        synchronized (lock) {
            if (!jar.isFile() || jar.length() == 0 || !matchesMd5(jar, expectedMd5)) {
                if (jar.exists() && !jar.delete()) throw new IllegalStateException("Cannot replace invalid extension cache");
                File temporary = new File(directory, jar.getName() + ".part");
                for (int attempt = 0; ; attempt++) {
                    if (temporary.exists() && !temporary.delete()) throw new IllegalStateException("Cannot reset extension download");
                    try {
                        downloadExtensionJar(jarUrl, temporary);
                        if (!matchesMd5(temporary, expectedMd5)) throw new SecurityException("Spider JAR MD5 mismatch");
                        validateExtensionArchive(temporary);
                        if (!temporary.renameTo(jar)) throw new java.io.IOException("Cannot finalize extension download");
                        break;
                    } catch (Exception error) {
                        temporary.delete();
                        if (attempt + 1 >= EXTENSION_DOWNLOAD_ATTEMPTS || !isRetryableArtifactFailure(error)) {
                            if (isInvalidArchiveFailure(error)) {
                                INVALID_ARCHIVE_RETRY_AFTER.put(invalidArchiveKey, System.currentTimeMillis() + INVALID_ARCHIVE_RETRY_MS);
                            }
                            throw error;
                        }
                        try { Thread.sleep(EXTENSION_DOWNLOAD_RETRY_DELAY_MS); }
                        catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw interrupted;
                        }
                    }
                }
            }
            if (!matchesMd5(jar, expectedMd5)) throw new SecurityException("Spider JAR MD5 mismatch");
            if (jar.canWrite() && !jar.setReadOnly()) throw new SecurityException("Cannot make extension JAR read-only");
        }
        try {
            validateExtensionArchive(jar);
            INVALID_ARCHIVE_RETRY_AFTER.remove(invalidArchiveKey);
        } catch (Exception invalidArchive) {
            INVALID_ARCHIVE_RETRY_AFTER.put(invalidArchiveKey, System.currentTimeMillis() + INVALID_ARCHIVE_RETRY_MS);
            jar.setWritable(true);
            jar.delete();
            throw invalidArchive;
        }
        DexClassLoader loader = LOADERS.computeIfAbsent(jarUrl, ignored ->
                new DexClassLoader(jar.getAbsolutePath(), optimizedDirectory.getAbsolutePath(), null, context.getClassLoader()));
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

    private static void downloadExtensionJar(String jarUrl, File destination) throws Exception {
        java.net.URLConnection connection = MovieHttpConnection.open(jarUrl);
        connection.setConnectTimeout(MediaHttpTimeouts.CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(MediaHttpTimeouts.READ_TIMEOUT_MS);
        try (java.io.InputStream input = connection.getInputStream(); java.io.FileOutputStream output = new java.io.FileOutputStream(destination)) {
            byte[] buffer = new byte[16384];
            int count;
            long total = 0;
            while ((count = input.read(buffer)) >= 0) {
                total += count;
                if (total > MAX_EXTENSION_JAR_BYTES) throw new IllegalStateException("Java extension exceeds 64 MiB");
                output.write(buffer, 0, count);
            }
        }
    }

    private static boolean isRetryableArtifactFailure(Exception error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.io.IOException || cause instanceof java.util.zip.ZipException || cause instanceof SecurityException) return true;
        }
        return isInvalidArchiveFailure(error);
    }

    private static boolean isInvalidArchiveFailure(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.util.zip.ZipException) return true;
            if (cause.getMessage() != null && cause.getMessage().contains("not a valid JAR archive")) return true;
        }
        return false;
    }

    private static void validateExtensionArchive(File file) throws Exception {
        try (JarFile archive = new JarFile(file)) {
            boolean hasExecutableCode = false;
            java.util.Enumeration<java.util.jar.JarEntry> entries = archive.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.endsWith(".class") || name.matches("classes\\d*\\.dex")) {
                    hasExecutableCode = true;
                    break;
                }
            }
            if (!hasExecutableCode) throw new IllegalArgumentException("TVBox Java extension archive contains no executable code");
        } catch (java.util.zip.ZipException invalidArchive) {
            throw new IllegalArgumentException("TVBox Java extension is not a valid JAR archive", invalidArchive);
        }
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

    private static final long EXTENSION_DOWNLOAD_RETRY_DELAY_MS = 250L;
    private static final int EXTENSION_DOWNLOAD_ATTEMPTS = 2;
    private static final long MAX_EXTENSION_JAR_BYTES = 64L * 1024 * 1024;
    private static final long INVALID_ARCHIVE_RETRY_MS = 2 * 60 * 1000L;
    private static final int MAX_CACHED_EXTENSION_LOADERS = 24;
    private static final int MAX_CACHED_EXTENSION_CLASSES = 96;
}
