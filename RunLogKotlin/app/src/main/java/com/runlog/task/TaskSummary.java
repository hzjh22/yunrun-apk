package com.runlog.task;

public class TaskSummary {
    public String fileName;
    public String sourceDir;
    public double distanceKm;
    public int durationSeconds;
    public double pace;
    public int pointsCount;
    public int manageCount;
    public int duplicateCount = 1;
    public int useCount = 0;
    public String fingerprint = "";
    public long updatedAt = 0L;

    public String distanceText() {
        return String.format(java.util.Locale.US, "%.2f km", distanceKm);
    }

    public String durationText() {
        return (durationSeconds / 60) + "分" + (durationSeconds % 60) + "秒";
    }

    public String paceText() {
        return pace > 0 ? String.format(java.util.Locale.US, "%.2f", pace) : "-";
    }

    public String estimatedCadenceText() {
        if (distanceKm <= 0 || durationSeconds <= 0) return "-";
        double spm = (distanceKm * 1000.0 / 0.8) / (durationSeconds / 60.0);
        return String.format(java.util.Locale.US, "%.0f spm", spm);
    }
}
