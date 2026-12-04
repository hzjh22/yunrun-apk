package com.runlog.network;

import android.os.Build;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.core.protocol.SchoolEntry;
import com.runlog.data.AppConfig;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class LoginClient {
    private static final int TIMEOUT_MS = 20000;
    private final ApiTransport transport;

    public LoginClient() {
        this(new HttpApiTransport());
    }

    public LoginClient(ApiTransport transport) {
        this.transport = transport;
    }

    public LoginResult login(AppConfig input) throws Exception {
        resolveSchoolIfNeeded(input);
        require(input.schoolId, "学校 ID");
        require(input.username, "账号");
        require(input.password, "密码");
        require(input.cipherKey, "cipherkey");
        require(input.cipherKeyEncrypted, "cipherKeyEncrypted");
        require(input.md5Key, "md5key");

        String platform = blank(input.platform) ? "android" : input.platform.toLowerCase(Locale.US);
        String appEdition = blank(input.appEdition) ? AppConfig.DEFAULT_APP_EDITION : input.appEdition;
        String sysVer = blank(input.sysVersion)
                ? (Build.VERSION.RELEASE == null ? "14" : Build.VERSION.RELEASE)
                : input.sysVersion;
        String schoolHost = normalizeSchoolHost(input.schoolHost);
        String route = resolveLoginRoute(input.schoolId);
        String url = schoolHost + "/login/" + route;

        String deviceId = blank(input.deviceId) ? randomDeviceId() : input.deviceId;
        String deviceName = blank(input.deviceName) ? Build.MANUFACTURER + "(" + Build.MODEL + ")" : input.deviceName;
        String savedUuid = blank(input.uuid) ? UUID.randomUUID().toString().toUpperCase(Locale.US) : input.uuid;
        String requestUuid = UUID.randomUUID().toString().toUpperCase(Locale.US);
        long utc = System.currentTimeMillis() / 1000L;
        String sign = YunCrypto.requestSign(platform, utc, requestUuid, input.md5Key);
        String userType = blank(input.userType) ? "1" : input.userType;

        JSONObject loginBody = new JSONObject();
        loginBody.put("password", input.password);
        loginBody.put("schoolId", input.schoolId);
        loginBody.put("userName", input.username);
        loginBody.put("type", userType);

        String body = encryptedBody(loginBody.toString(), input);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("token", "");
        headers.put("isApp", "app");
        headers.put("deviceId", deviceId);
        headers.put("deviceName", deviceName);
        headers.put("version", appEdition);
        headers.put("sysVersion", sysVer);
        headers.put("platform", platform);
        headers.put("uuid", requestUuid);
        headers.put("utc", String.valueOf(utc));
        headers.put("sign", sign);
        headers.put("Accept-Encoding", "gzip");
        headers.put("User-Agent", "okhttp/4.9.1");

        ApiTransport.TransportResponse resp = transport.execute(url, body, headers, TIMEOUT_MS, TIMEOUT_MS);
        if (resp.statusCode < 200 || resp.statusCode >= 300) {
            throw new IllegalStateException("HTTP " + resp.statusCode + ": " + YunCrypto.safeSnippet(resp.body, 200));
        }
        String decoded = YunCrypto.decodeResponse(resp.body, input.cipherKey);
        JSONObject root = new JSONObject(decoded);
        int code = root.optInt("code", -1);
        if (code != 200) {
            throw new IllegalStateException("登录失败 code=" + code + " msg=" + root.optString("msg", ""));
        }
        String token = extractToken(root);
        if (blank(token)) {
            throw new IllegalStateException("登录响应未找到 token: " + YunCrypto.safeSnippet(decoded, 160));
        }

        LoginResult result = new LoginResult();
        result.token = token;
        result.deviceId = deviceId;
        result.deviceName = deviceName;
        result.uuid = savedUuid;
        result.sysEdition = sysVer;
        result.schoolId = input.schoolId;
        result.schoolName = input.schoolName;
        result.schoolHost = schoolHost;
        result.rawResponse = YunCrypto.redactJson(decoded);
        return result;
    }

    private void resolveSchoolIfNeeded(AppConfig input) throws Exception {
        if (!blank(input.schoolId)) return;
        require(input.schoolName, "学校名称");
        List<SchoolEntry> directory = new SchoolDirectoryClient(transport).fetchSchools(input, false);
        SchoolEntry match = SchoolDirectoryClient.findBestMatch(directory, input.schoolName);
        if (match == null) {
            throw new IllegalStateException("未在学校目录中找到: " + input.schoolName + "（请先通过「在线选择学校」查找全称）");
        }
        input.schoolId = match.schoolId;
        input.schoolName = match.schoolName;
        input.schoolHost = normalizeSchoolHost(match.schoolUrl);
    }

    private String encryptedBody(String contentPlain, AppConfig config) {
        return "{"
                + "\"cipherKey\":\"" + escape(config.cipherKeyEncrypted) + "\","
                + "\"content\":\"" + escape(YunCrypto.sm4EncryptBase64(contentPlain, config.cipherKey)) + "\""
                + "}";
    }

    public static String resolveLoginRoute(String schoolId) {
        String id = schoolId == null ? "" : schoolId.trim();
        if ("100".equals(id)) return "appLoginHGD";
        if ("106".equals(id)) return "appLoginCHZU";
        return "appLogin";
    }

    public static String normalizeSchoolHost(String host) {
        String value = host == null ? "" : host.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (blank(value) || value.contains(":9001") || value.contains(":9011")) {
            return AppConfig.DEFAULT_SCHOOL_HOST;
        }
        return value;
    }

    private static String extractToken(JSONObject root) {
        String direct = root.optString("token", "").trim();
        if (!direct.isEmpty()) return direct;
        JSONObject data = root.optJSONObject("data");
        if (data != null) {
            String t = data.optString("token", "").trim();
            if (!t.isEmpty()) return t;
            JSONObject user = data.optJSONObject("user");
            if (user != null) {
                return user.optString("token", "").trim();
            }
        }
        return "";
    }

    private static void require(String value, String name) {
        if (blank(value)) throw new IllegalArgumentException("缺少 " + name);
    }

    private static String randomDeviceId() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
