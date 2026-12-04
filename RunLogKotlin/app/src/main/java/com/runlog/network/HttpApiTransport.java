package com.runlog.network;

import com.runlog.core.protocol.YunTransportUnknownException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

public class HttpApiTransport implements ApiTransport {
    private static volatile boolean cookieInitialized = false;

    public HttpApiTransport() {
        ensureCookieJar();
    }

    private static synchronized void ensureCookieJar() {
        if (cookieInitialized) return;
        if (CookieHandler.getDefault() == null) {
            CookieHandler.setDefault(new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        }
        cookieInitialized = true;
    }

    @Override
    public TransportResponse execute(
            String url,
            String body,
            Map<String, String> headers,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setDoOutput(true);
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                conn.setRequestProperty(entry.getKey(), entry.getValue());
            }
            byte[] payload = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            InputStream raw = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
            String respText = read(conn, raw);
            return new TransportResponse(code, respText);
        } catch (IOException ioe) {
            throw new YunTransportUnknownException(
                    url,
                    "传输失败(结果未知，勿盲目重发): " + ioe.getClass().getSimpleName() + ": " + ioe.getMessage(),
                    ioe
            );
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String read(HttpURLConnection conn, InputStream raw) throws IOException {
        if (raw == null) return "";
        InputStream in = raw;
        String encoding = conn.getContentEncoding();
        if (encoding != null && encoding.toLowerCase(Locale.US).contains("gzip")) {
            in = new GZIPInputStream(raw);
        }
        try (InputStream closeable = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = closeable.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
