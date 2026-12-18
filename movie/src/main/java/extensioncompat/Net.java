package com.github.catvod.net;

import com.omniplayer.core.media.MediaHttpTimeouts;
import com.omniplayer.movie.MovieHttpConnection;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Iterator;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HTTP facade used by TVBox Java spider implementations. */
public class Net implements AutoCloseable {
    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    private static final Pattern CHARSET_PATTERN = Pattern.compile("(?i)charset=([^;\\s]+)");
    public interface Cookies {
        String getCookie(String url);
        boolean setCookie(String url, String cookie);
    }
    private final Cookies cookies;
    private Map<String, String> defaultHeaders = Collections.emptyMap();
    private String baseUrl = "";

    public Net() { this.cookies = null; }
    public Net(Cookies cookies) { this.cookies = cookies; }
    public Net(Cookies cookies, String siteKey) { this.cookies = cookies; }
    public Net(Object cookies) { this.cookies = cookies instanceof Cookies ? (Cookies) cookies : null; }
    public Net(Object cookies, String siteKey) { this(cookies); }
    public Net session() { return this; }
    public void setDefaultHeaders(Map<String, String> headers) {
        defaultHeaders = headers == null ? Collections.emptyMap() : new LinkedHashMap<>(headers);
    }
    public void setBaseUrl(String value) { baseUrl = value == null ? "" : value.trim(); }
    public String getCookie(String url) { return cookies == null ? "" : cookies.getCookie(url); }
    public boolean setCookie(String url, String value) { return cookies != null && cookies.setCookie(url, value); }
    public String get(String url) { return req(url, "{}"); }
    public String get(String url, Map<String, String> headers) { return req(url, options("GET", null, headers)); }
    public String get(String url, int timeout) { return req(url, options("GET", null, null, timeout)); }
    public String post(String url, String json) { return req(url, options("POST", json, null)); }
    public String post(String url, String json, Map<String, String> headers) { return req(url, options("POST", json, headers)); }
    public String json(String url, String options) { return req(url, options); }
    public String jsonText(String url, String options) { return req(url, options); }

    public String req(String address, String optionsText) {
        HttpURLConnection connection = null;
        try {
            JSONObject options = new JSONObject(optionsText == null || optionsText.isBlank() ? "{}" : optionsText);
            String requestUrl = resolveAddress(address);
            connection = MovieHttpConnection.open(requestUrl);
            connection.setConnectTimeout(options.optInt("timeout", MediaHttpTimeouts.CONNECT_TIMEOUT_MS));
            connection.setReadTimeout(options.optInt("timeout", MediaHttpTimeouts.READ_TIMEOUT_MS));
            connection.setInstanceFollowRedirects(true);
            String method = options.optString("method", "GET").toUpperCase();
            connection.setRequestMethod(method);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 OmniPlayer TVBoxSpider");
            for (Map.Entry<String, String> entry : defaultHeaders.entrySet()) {
                connection.setRequestProperty(entry.getKey(), entry.getValue());
            }
            JSONObject headers = options.optJSONObject("headers");
            if (cookies != null && (headers == null || !headers.has("Cookie"))) {
                String cookie = cookies.getCookie(requestUrl);
                if (cookie != null && !cookie.isBlank()) connection.setRequestProperty("Cookie", cookie);
            }
            if (headers != null) {
                Iterator<String> keys = headers.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    connection.setRequestProperty(key, headers.optString(key));
                }
            }
            Object bodyValue = options.opt("body");
            if (bodyValue == JSONObject.NULL) bodyValue = options.opt("data");
            if (bodyValue != JSONObject.NULL && bodyValue != null && !method.equals("GET")) {
                connection.setDoOutput(true);
                byte[] body = String.valueOf(bodyValue).getBytes(StandardCharsets.UTF_8);
                try (OutputStream output = connection.getOutputStream()) { output.write(body); }
            }
            int status = connection.getResponseCode();
            InputStream input = status >= 200 && status < 400 ? connection.getInputStream() : connection.getErrorStream();
            if (input == null) return "";
            try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int remaining = MAX_BODY_BYTES;
                while (remaining > 0) {
                    int count = stream.read(buffer, 0, Math.min(buffer.length, remaining));
                    if (count < 0) break;
                    output.write(buffer, 0, count);
                    remaining -= count;
                }
                String contentType = connection.getContentType();
                Matcher charsetMatch = contentType == null ? null : CHARSET_PATTERN.matcher(contentType);
                String charsetName = charsetMatch != null && charsetMatch.find()
                        ? charsetMatch.group(1).replace("\"", "").replace("'", "") : null;
                Charset charset = StandardCharsets.UTF_8;
                if (charsetName != null) {
                    try { charset = Charset.forName(charsetName); }
                    catch (Exception ignored) { }
                }
                return output.toString(charset.name());
            }
        } catch (Exception error) {
            throw new IllegalStateException("TVBox spider request failed: " + error.getMessage(), error);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private String resolveAddress(String address) throws Exception {
        String value = address == null ? "" : address.trim();
        if (value.regionMatches(true, 0, "http://", 0, 7) || value.regionMatches(true, 0, "https://", 0, 8) || baseUrl.isBlank()) return value;
        return new URL(new URL(baseUrl), value).toExternalForm();
    }

    private static String options(String method, String body, Map<String, String> headers) { return options(method, body, headers, 15000); }

    private static String options(String method, String body, Map<String, String> headers, int timeout) {
        try {
            JSONObject json = new JSONObject().put("method", method).put("timeout", timeout);
            if (body != null) json.put("body", body);
            if (headers != null) json.put("headers", new JSONObject(headers));
            return json.toString();
        } catch (Exception error) {
            throw new IllegalArgumentException("Invalid TVBox request options", error);
        }
    }

    @Override public void close() { }
}
