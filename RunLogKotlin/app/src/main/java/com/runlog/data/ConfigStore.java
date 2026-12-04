package com.runlog.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class ConfigStore {
    private static final String PREFS = "runlog_config";
    private final SharedPreferences prefs;
    private final File backupDir;

    public ConfigStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        backupDir = new File(context.getFilesDir(), "config_backups");
        if (!backupDir.exists()) backupDir.mkdirs();
    }

    public void saveLearnedEdition(String edition) {
        if (edition == null || edition.trim().isEmpty()) return;
        prefs.edit().putString("app_edition", edition.trim()).apply();
    }

    public AppConfig load() {
        AppConfig config = new AppConfig();
        config.schoolId = prefs.getString("school_id", "");
        config.schoolName = prefs.getString("school_name", "");
        config.schoolHost = prefs.getString("school_host", AppConfig.DEFAULT_SCHOOL_HOST);

        String storedEdition = prefs.getString("app_edition", AppConfig.DEFAULT_APP_EDITION);
        config.appEdition = maxEdition(storedEdition, AppConfig.DEFAULT_APP_EDITION);
        if (!config.appEdition.equals(storedEdition)) {
            prefs.edit().putString("app_edition", config.appEdition).apply();
        }
        config.platform = prefs.getString("platform", "android");
        String defaultSys = Build.VERSION.RELEASE == null ? "14" : Build.VERSION.RELEASE;
        config.sysVersion = getOrDefault("sys_version", defaultSys);
        config.publicKey = getOrDefault("public_key", AppConfig.DEFAULT_PUBLIC_KEY);
        config.cipherKey = getOrDefault("cipher_key", AppConfig.DEFAULT_CIPHER_KEY);
        config.cipherKeyEncrypted = getOrDefault("cipher_key_encrypted", AppConfig.DEFAULT_CIPHER_KEY_ENCRYPTED);
        config.md5Key = getOrDefault("md5_key", AppConfig.DEFAULT_MD5_KEY);
        config.token = prefs.getString("token", "");
        config.deviceId = prefs.getString("device_id", "");
        config.deviceName = prefs.getString("device_name", "");
        config.uuid = prefs.getString("uuid", "");
        config.username = prefs.getString("username", "");
        config.password = prefs.getString("password", "");
        config.userType = prefs.getString("user_type", "1");
        config.runMode = normalizeRunMode(prefs.getString("run_mode", "DATA"));
        config.pickMode = prefs.getString("pick_mode", "RANDOM");
        config.driftEnabled = prefs.getBoolean("drift_enabled", false);
        config.selectedTask = prefs.getString("selected_task", "");
        config.draft = prefs.getBoolean("draft", true);

        config.legacyUuid = prefs.getBoolean("legacy_uuid", false);
        config.fixedEnvelope = prefs.getBoolean("fixed_envelope", false);
        config.strictFaceGate = prefs.getBoolean("strict_face_gate", true);
        config.strictIsStandard = prefs.getBoolean("strict_is_standard", true);
        config.realTimePacing = prefs.getBoolean("real_time_pacing", true);
        config.dryRunDefault = prefs.getBoolean("dry_run_default", true);
        config.faceCompareEnabled = prefs.getBoolean("face_compare_enabled", true);
        config.dryRunSimulateFace = prefs.getBoolean("dry_run_simulate_face", false);
        config.splitCountFallback = Math.max(2, prefs.getInt("split_count_fallback", 10));
        config.stridesFallback = Double.longBitsToDouble(
                prefs.getLong("strides_fallback_bits", Double.doubleToRawLongBits(0.8)));
        if (!Double.isFinite(config.stridesFallback) || config.stridesFallback <= 0.0) {
            config.stridesFallback = 0.8;
        }

        config.routeScheme = prefs.getString("route_scheme", "DEFORM");
        config.deformSeed = prefs.getLong("deform_seed", 31337L);
        config.sampleSeconds = Math.max(1, Math.min(5, prefs.getInt("sample_seconds", 2)));
        config.deformPreset = prefs.getString("deform_preset", "STANDARD");
        config.offsetPct = Math.max(0, Math.min(50, prefs.getInt("offset_pct", 10)));
        config.distanceMode = prefs.getString("distance_mode", "WINDOW");
        config.minDistanceM = prefs.getString("min_distance_m", "");
        config.maxDistanceM = prefs.getString("max_distance_m", "");
        config.exactDistanceM = prefs.getString("exact_distance_m", "");
        config.fenceName = prefs.getString("fence_name", "");
        config.fenceGeoJson = prefs.getString("fence_geojson", "");
        config.customProfileJson = prefs.getString("custom_profile_json", "");
        return config;
    }

    public File save(AppConfig config, boolean backup) throws Exception {
        File backupFile = null;
        if (backup) {
            backupFile = backupCurrent();
        }
        prefs.edit()
                .putString("school_id", nn(config.schoolId))
                .putString("school_name", nn(config.schoolName))
                .putString("school_host", nn(config.schoolHost))
                .putString("app_edition", nn(config.appEdition))
                .putString("platform", nn(config.platform))
                .putString("sys_version", nn(config.sysVersion))
                .putString("public_key", nn(config.publicKey))
                .putString("cipher_key", nn(config.cipherKey))
                .putString("cipher_key_encrypted", nn(config.cipherKeyEncrypted))
                .putString("md5_key", nn(config.md5Key))
                .putString("token", nn(config.token))
                .putString("device_id", nn(config.deviceId))
                .putString("device_name", nn(config.deviceName))
                .putString("uuid", nn(config.uuid))
                .putString("username", nn(config.username))
                .putString("password", nn(config.password))
                .putString("user_type", nn(config.userType))
                .putString("run_mode", normalizeRunMode(config.runMode))
                .putString("pick_mode", nn(config.pickMode))
                .putBoolean("drift_enabled", config.driftEnabled)
                .putString("selected_task", nn(config.selectedTask))
                .putBoolean("draft", config.draft)
                .putBoolean("legacy_uuid", config.legacyUuid)
                .putBoolean("fixed_envelope", config.fixedEnvelope)
                .putBoolean("strict_face_gate", config.strictFaceGate)
                .putBoolean("strict_is_standard", config.strictIsStandard)
                .putBoolean("real_time_pacing", config.realTimePacing)
                .putBoolean("dry_run_default", config.dryRunDefault)
                .putBoolean("face_compare_enabled", config.faceCompareEnabled)
                .putBoolean("dry_run_simulate_face", config.dryRunSimulateFace)
                .putInt("split_count_fallback", Math.max(2, config.splitCountFallback))
                .putLong("strides_fallback_bits", Double.doubleToRawLongBits(config.stridesFallback))
                .putString("route_scheme", nn(config.routeScheme))
                .putLong("deform_seed", config.deformSeed)
                .putInt("sample_seconds", Math.max(1, Math.min(5, config.sampleSeconds)))
                .putString("deform_preset", nn(config.deformPreset))
                .putInt("offset_pct", Math.max(0, Math.min(50, config.offsetPct)))
                .putString("distance_mode", nn(config.distanceMode))
                .putString("min_distance_m", nn(config.minDistanceM))
                .putString("max_distance_m", nn(config.maxDistanceM))
                .putString("exact_distance_m", nn(config.exactDistanceM))
                .putString("fence_name", nn(config.fenceName))
                .putString("fence_geojson", nn(config.fenceGeoJson))
                .putString("custom_profile_json", nn(config.customProfileJson))
                .apply();
        return backupFile;
    }

    public File backupCurrent() throws Exception {
        AppConfig current = load();
        String name = "config_backup_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".json";
        File file = new File(backupDir, name);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(toJson(current).getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    public void clearAll() {
        prefs.edit().clear().apply();
        deleteChildren(backupDir);
    }

    private String toJson(AppConfig c) {
        return "{\n" +
                "  \"school_id\": \"" + esc(c.schoolId) + "\",\n" +
                "  \"school_name\": \"" + esc(c.schoolName) + "\",\n" +
                "  \"school_host\": \"" + esc(c.schoolHost) + "\",\n" +
                "  \"app_edition\": \"" + esc(c.appEdition) + "\",\n" +
                "  \"platform\": \"" + esc(c.platform) + "\",\n" +
                "  \"sys_version\": \"" + esc(c.sysVersion) + "\",\n" +
                "  \"token\": \"" + esc(c.token) + "\",\n" +
                "  \"device_id\": \"" + esc(c.deviceId) + "\",\n" +
                "  \"device_name\": \"" + esc(c.deviceName) + "\",\n" +
                "  \"uuid\": \"" + esc(c.uuid) + "\",\n" +
                "  \"legacy_uuid\": " + c.legacyUuid + ",\n" +
                "  \"fixed_envelope\": " + c.fixedEnvelope + ",\n" +
                "  \"strict_face_gate\": " + c.strictFaceGate + ",\n" +
                "  \"strict_is_standard\": " + c.strictIsStandard + ",\n" +
                "  \"draft\": " + c.draft + "\n" +
                "}\n";
    }

    private static String esc(String value) {
        return nn(value).replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private String getOrDefault(String key, String defaultValue) {
        String value = prefs.getString(key, defaultValue);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        return value;
    }

    private static String maxEdition(String stored, String buildDefault) {
        if (stored == null || stored.trim().isEmpty()) return buildDefault;
        String a = stored.trim();
        String b = buildDefault == null ? "" : buildDefault.trim();
        if (b.isEmpty()) return a;
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = segment(pa, i);
            int vb = segment(pb, i);
            if (va < 0 || vb < 0) return b;
            if (va > vb) return a;
            if (va < vb) return b;
        }
        return b;
    }

    private static int segment(String[] parts, int index) {
        if (index >= parts.length) return 0;
        String p = parts[index].trim();
        if (p.isEmpty()) return 0;
        for (int i = 0; i < p.length(); i++) {
            if (!Character.isDigit(p.charAt(i))) return -1;
        }
        try {
            return Integer.parseInt(p);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String normalizeRunMode(String value) {
        if ("TABLE".equalsIgnoreCase(value) || "QUICK".equalsIgnoreCase(value)) {
            return "DATA";
        }
        return value == null || value.trim().isEmpty() ? "DATA" : value;
    }

    private static void deleteChildren(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isDirectory()) deleteChildren(file);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static String nn(String value) {
        return value == null ? "" : value;
    }
}
