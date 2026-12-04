package com.runlog.network;

import android.util.Log;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.core.protocol.YunBusinessException;
import com.runlog.core.protocol.YunDecodeException;
import com.runlog.core.protocol.YunHttpStatusException;
import com.runlog.data.AppConfig;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class ApiClient {
    private static final int TIMEOUT_MS = 20000;
    private static final String TAG = "RunLog";
    private final AppConfig config;
    private final ApiTransport transport;

    private static volatile String learnedEdition;

    public ApiClient(AppConfig config) {
        this(config, new HttpApiTransport());
    }

    public ApiClient(AppConfig config, ApiTransport transport) {
        this.config = config;
        this.transport = transport;
    }

    public String post(String path, String plainJson) throws Exception {
        return post(path, plainJson, false);
    }

    public String post(String path, String plainJson, boolean gzipAfterDecrypt) throws Exception {
        byte[] bytes = (plainJson == null ? "" : plainJson).getBytes(StandardCharsets.UTF_8);
        return postEnvelope(path, bytes, false, config.fixedEnvelope);
    }

    public String postGzipJson(String path, String plainJson) throws Exception {
        byte[] gz = YunCrypto.gzipApk((plainJson == null ? "" : plainJson).getBytes(StandardCharsets.UTF_8));
        return postEnvelope(path, gz, false, config.fixedEnvelope);
    }

    public JSONObject postJsonChecked(
            String path,
            String plainJson,
            boolean gzipBody,
            boolean fixedEnvelope
    ) throws Exception {
        JSONObject obj = postJsonUnchecked(path, plainJson, gzipBody, fixedEnvelope, TIMEOUT_MS, TIMEOUT_MS);
        int code = obj.optInt("code", -1);
        if (code != 200) {
            throw new YunBusinessException(code, obj.optString("msg", ""), obj.toString());
        }
        return obj;
    }

    public JSONObject postJsonUnchecked(
            String path,
            String plainJson,
            boolean gzipBody,
            boolean fixedEnvelope,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws Exception {
        byte[] raw = (plainJson == null ? "" : plainJson).getBytes(StandardCharsets.UTF_8);
        byte[] bodyBytes = gzipBody ? YunCrypto.gzipApk(raw) : raw;
        String text = postEnvelope(path, bodyBytes, fixedEnvelope, connectTimeoutMs, readTimeoutMs);
        try {
            return new JSONObject(text);
        } catch (JSONException e) {
            throw new YunDecodeException("响应不是 JSON 对象: " + YunCrypto.safeSnippet(text, 180), e);
        }
    }

    private String postEnvelope(
            String path,
            byte[] plainBytes,
            boolean unusedGzipFlag,
            boolean fixedEnvelope
    ) throws Exception {
        return postEnvelope(path, plainBytes, fixedEnvelope, TIMEOUT_MS, TIMEOUT_MS);
    }

    private String postEnvelope(
            String path,
            byte[] plainBytes,
            boolean fixedEnvelope,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws Exception {
        int cMs = connectTimeoutMs <= 0 ? TIMEOUT_MS : connectTimeoutMs;
        int rMs = readTimeoutMs <= 0 ? TIMEOUT_MS : readTimeoutMs;
        String edition = currentEdition();
        String sm4Key = resolveSm4Key(fixedEnvelope);
        String body = buildEnvelopeJson(plainBytes, sm4Key, fixedEnvelope);
        String first = sendOnce(path, body, edition, sm4Key, cMs, rMs);

        String required = outdatedEdition(first);
        if (required == null) return first;

        if (required.equals(edition)) {
            throw outdatedFailure(first, required);
        }

        Log.i(TAG, "服务端要求版本 " + required + "，当前 " + edition + "，自动适配并重试");
        learnedEdition = required;
        if (!required.equals(config.appEdition)) {
            config.appEdition = required;
        }

        String retrySm4Key = resolveSm4Key(fixedEnvelope);
        String retryBody = buildEnvelopeJson(plainBytes, retrySm4Key, fixedEnvelope);
        String second = sendOnce(path, retryBody, required, retrySm4Key, cMs, rMs);
        String stillOutdated = outdatedEdition(second);
        if (stillOutdated != null) {
            throw outdatedFailure(second, stillOutdated);
        }
        return second;
    }

    private String resolveSm4Key(boolean fixedEnvelope) {
        if (fixedEnvelope || blank(config.publicKey)) {
            require(config.cipherKey, "cipherkey");
            return config.cipherKey;
        }
        return YunCrypto.generateSm4KeyBase64();
    }

    private String buildEnvelopeJson(byte[] plainBytes, String sm4KeyB64, boolean fixedEnvelope) {
        String contentB64 = YunCrypto.sm4EncryptBase64(plainBytes, sm4KeyB64);
        String cipherKey;
        if (fixedEnvelope || blank(config.publicKey)) {
            require(config.cipherKeyEncrypted, "cipherKeyEncrypted");
            cipherKey = config.cipherKeyEncrypted;
        } else {
            cipherKey = YunCrypto.sm2EncryptBase64(sm4KeyB64, config.publicKey);
        }
        return "{"
                + "\"cipherKey\":\"" + escape(cipherKey) + "\","
                + "\"content\":\"" + escape(contentB64) + "\""
                + "}";
    }

    private String currentEdition() {
        String learned = learnedEdition;
        if (learned != null && !learned.trim().isEmpty()) return learned;
        return blank(config.appEdition) ? AppConfig.DEFAULT_APP_EDITION : config.appEdition;
    }

    public static String learnedEdition() {
        return learnedEdition;
    }

    public static void seedEdition(String edition) {
        if (edition != null && !edition.trim().isEmpty()) {
            learnedEdition = edition.trim();
        }
    }

    private String sendOnce(String path, String body, String appEdition, String sm4KeyB64) throws Exception {
        return sendOnce(path, body, appEdition, sm4KeyB64, TIMEOUT_MS, TIMEOUT_MS);
    }

    private String sendOnce(
            String path,
            String body,
            String appEdition,
            String sm4KeyB64,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws Exception {
        require(config.schoolHost, "schoolHost");
        require(config.token, "token");
        require(config.deviceId, "deviceId");
        require(config.deviceName, "deviceName");
        require(config.md5Key, "md5key");

        String platform = blank(config.platform) ? "android" : config.platform.toLowerCase(Locale.US);
        String requestUuid = (config.legacyUuid && !blank(config.uuid))
                ? config.uuid.trim()
                : UUID.randomUUID().toString().toUpperCase(Locale.US);
        long utc = System.currentTimeMillis() / 1000L;
        String sign = YunCrypto.requestSign(platform, utc, requestUuid, config.md5Key);
        String sysVer = blank(config.sysVersion) ? "14" : config.sysVersion.trim();
        String url = normalizeHost(config.schoolHost) + "/" + trimSlashes(path);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("token", config.token);
        headers.put("isApp", "app");
        headers.put("deviceId", config.deviceId);
        headers.put("deviceName", config.deviceName);
        headers.put("version", appEdition);
        headers.put("sysVersion", sysVer);
        headers.put("platform", platform);
        headers.put("uuid", requestUuid);
        headers.put("utc", String.valueOf(utc));
        headers.put("sign", sign);
        headers.put("Accept-Encoding", "gzip");
        headers.put("User-Agent", "okhttp/4.9.1");

        ApiTransport.TransportResponse resp = transport.execute(url, body, headers, connectTimeoutMs, readTimeoutMs);
        if (resp.statusCode < 200 || resp.statusCode >= 300) {
            throw new YunHttpStatusException(resp.statusCode, url, YunCrypto.safeSnippet(resp.body, 200));
        }
        return YunCrypto.decodeResponse(resp.body, sm4KeyB64);
    }

    private static String outdatedEdition(String json) {
        if (json == null || !json.contains("911")) return null;
        try {
            JSONObject root = new JSONObject(json);
            if (root.optInt("code", 0) != 911) return null;
            JSONObject data = root.optJSONObject("data");
            if (data == null) return "";
            String name = data.optString("edtitionName", "").trim();
            if (!name.isEmpty()) return name;
            String versionCode = data.optString("appEdtitionNumber", "").trim();
            if (!versionCode.isEmpty()) {
                return editionFromVersionCode(versionCode);
            }
            return "";
        } catch (JSONException e) {
            return null;
        }
    }

    private static String editionFromVersionCode(String versionCode) {
        try {
            int code = Integer.parseInt(versionCode.trim());
            int minor = code - 58;
            if (minor > 0) return "3.6." + minor;
        } catch (NumberFormatException ignored) {
        }
        return "";
    }

    private IllegalStateException outdatedFailure(String json, String required) {
        String msg = "当前版本过低，请升级！";
        try {
            JSONObject root = new JSONObject(json);
            msg = root.optString("msg", msg);
        } catch (JSONException ignored) {
        }
        String saw = blank(config.appEdition) ? "未知" : config.appEdition;
        return new IllegalStateException(msg
                + "（服务端要求 " + (required.trim().isEmpty() ? "更高版本" : required)
                + "，当前 " + saw + "）");
    }

    public static String normalizeHost(String host) {
        String value = host == null ? "" : host.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (blank(value) || value.contains(":9001") || value.contains(":9011")) {
            return AppConfig.DEFAULT_SCHOOL_HOST;
        }
        return value;
    }

    private static String trimSlashes(String path) {
        String value = path == null ? "" : path.trim();
        while (value.startsWith("/")) value = value.substring(1);
        return value;
    }

    private static void require(String value, String name) {
        if (blank(value)) throw new IllegalArgumentException("缺少 " + name);
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
