package com.runlog.network;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.core.protocol.ProbeEvaluator;
import com.runlog.core.protocol.SchoolEntry;
import com.runlog.data.AppConfig;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Fetches the live school directory from the public 9011 gateway endpoint (/app/lisshtcool),
 * falling back to encrypted /app/schoolList when needed.
 */
public class SchoolDirectoryClient {
    private static volatile List<SchoolEntry> cachedSchools = Collections.emptyList();
    private final ApiTransport transport;

    public SchoolDirectoryClient() {
        this(new HttpApiTransport());
    }

    public SchoolDirectoryClient(ApiTransport transport) {
        this.transport = transport;
    }

    public List<SchoolEntry> fetchSchools(AppConfig config, boolean forceRefresh) throws Exception {
        if (!forceRefresh && !cachedSchools.isEmpty()) {
            return cachedSchools;
        }
        String edition = (config == null || config.appEdition == null || config.appEdition.trim().isEmpty())
                ? AppConfig.DEFAULT_APP_EDITION
                : config.appEdition.trim();
        String platform = (config == null || config.platform == null || config.platform.trim().isEmpty())
                ? "android"
                : config.platform.trim();

        Exception primaryError = null;
        try {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/json");
            headers.put("version", edition);
            headers.put("platform", platform);
            headers.put("isApp", "app");
            headers.put("Accept-Encoding", "gzip");
            headers.put("User-Agent", "okhttp/4.9.1");
            ApiTransport.TransportResponse resp = transport.execute(
                    AppConfig.DEFAULT_API_HOST + "/app/lisshtcool",
                    "",
                    headers,
                    10000,
                    15000
            );
            if (resp.statusCode >= 200 && resp.statusCode < 300) {
                List<SchoolEntry> parsed = ProbeEvaluator.parseSchoolDirectory(resp.body);
                if (!parsed.isEmpty()) {
                    cachedSchools = parsed;
                    return parsed;
                }
            }
        } catch (Exception e) {
            primaryError = e;
        }

        if (config != null) {
            try {
                String uuid = UUID.randomUUID().toString().toUpperCase(java.util.Locale.US);
                long utc = System.currentTimeMillis() / 1000L;
                String sign = YunCrypto.requestSign(platform, utc, uuid, config.md5Key);
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Content-Type", "application/json");
                headers.put("token", "");
                headers.put("isApp", "app");
                headers.put("deviceId", uuid);
                headers.put("deviceName", "Android");
                headers.put("version", edition);
                headers.put("sysVersion", config.sysVersion);
                headers.put("platform", platform);
                headers.put("uuid", uuid);
                headers.put("utc", String.valueOf(utc));
                headers.put("sign", sign);
                headers.put("Accept-Encoding", "gzip");
                headers.put("User-Agent", "okhttp/4.9.1");

                String body = "{\"cipherKey\":\"" + esc(config.cipherKeyEncrypted) + "\","
                        + "\"content\":\"" + esc(YunCrypto.sm4EncryptBase64("", config.cipherKey)) + "\"}";
                ApiTransport.TransportResponse resp = transport.execute(
                        AppConfig.DEFAULT_API_HOST + "/app/schoolList",
                        body,
                        headers,
                        12000,
                        15000
                );
                if (resp.statusCode >= 200 && resp.statusCode < 300) {
                    String decoded = YunCrypto.decodeResponse(resp.body, config.cipherKey);
                    List<SchoolEntry> parsed = ProbeEvaluator.parseSchoolDirectory(decoded);
                    if (!parsed.isEmpty()) {
                        cachedSchools = parsed;
                        return parsed;
                    }
                }
            } catch (Exception fallbackEx) {
                if (primaryError != null) {
                    throw new IllegalStateException("查询学校目录失败: " + primaryError.getMessage() + " / " + fallbackEx.getMessage(), fallbackEx);
                }
                throw fallbackEx;
            }
        }

        if (primaryError != null) {
            throw primaryError;
        }
        return cachedSchools;
    }

    public static SchoolEntry findBestMatch(List<SchoolEntry> list, String query) {
        if (list == null || query == null) return null;
        String target = query.trim();
        if (target.isEmpty()) return null;
        for (SchoolEntry entry : list) {
            if (entry.schoolName.equals(target)) return entry;
        }
        for (SchoolEntry entry : list) {
            if (entry.schoolName.contains(target) || target.contains(entry.schoolName)) return entry;
        }
        return null;
    }

    private static String esc(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
