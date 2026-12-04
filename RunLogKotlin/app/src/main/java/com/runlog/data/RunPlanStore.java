package com.runlog.data;

import com.runlog.core.protocol.ProbeReport;
import com.runlog.core.route.RoutePreviewResult;

/**
 * Holds the single preview-locked execution plan so what is previewed on the map
 * is strictly identical to what is sent by the execution console.
 */
public final class RunPlanStore {

    public static final class LockedRunPlan {
        public final String scheme;
        public final String sourceFileName;
        public final String sourceTitle;
        public final RoutePreviewResult preview;
        public final String parameterSummary;
        public final long lockedAtMs;

        public LockedRunPlan(
                String scheme,
                String sourceFileName,
                String sourceTitle,
                RoutePreviewResult preview,
                String parameterSummary,
                long lockedAtMs
        ) {
            this.scheme = scheme;
            this.sourceFileName = sourceFileName;
            this.sourceTitle = sourceTitle;
            this.preview = preview;
            this.parameterSummary = parameterSummary;
            this.lockedAtMs = lockedAtMs;
        }
    }

    private static final RunPlanStore INSTANCE = new RunPlanStore();

    private LockedRunPlan lockedPlan;
    private ProbeReport probeReport;
    private long probedAtMs;
    private boolean probeDryRun;
    private String lastPreviewError = "";

    private RunPlanStore() {
    }

    public static RunPlanStore get() {
        return INSTANCE;
    }

    public synchronized void lockPlan(LockedRunPlan plan) {
        this.lockedPlan = plan;
        this.lastPreviewError = "";
        this.probeReport = null;
    }

    public synchronized void clearPlan(String errorReason) {
        this.lockedPlan = null;
        this.probeReport = null;
        this.lastPreviewError = errorReason == null ? "" : errorReason;
    }

    public synchronized LockedRunPlan getLockedPlan() {
        return lockedPlan;
    }

    public synchronized String getLastPreviewError() {
        return lastPreviewError;
    }

    public synchronized void setProbeReport(ProbeReport report, boolean dryRun) {
        this.probeReport = report;
        this.probeDryRun = dryRun;
        this.probedAtMs = System.currentTimeMillis();
    }

    public synchronized ProbeReport getProbeReport() {
        return probeReport;
    }

    public synchronized long getProbedAtMs() {
        return probedAtMs;
    }

    public synchronized boolean isProbeDryRun() {
        return probeDryRun;
    }
}
