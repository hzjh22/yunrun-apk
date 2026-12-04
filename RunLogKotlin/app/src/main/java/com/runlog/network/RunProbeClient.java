package com.runlog.network;

import com.runlog.core.protocol.HomeTaskRule;
import com.runlog.core.protocol.ProbeEvaluator;
import com.runlog.core.protocol.ProbeReport;
import com.runlog.data.AppConfig;
import com.runlog.data.RunPlanStore;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Read-only pre-run admission probe (run/getHomeRunInfo + run/getRlStatus).
 * Never calls run/start, split, or finish.
 */
public class RunProbeClient {
    private final AppConfig config;
    private final ApiClient api;

    public RunProbeClient(AppConfig config) {
        this(config, new HttpApiTransport());
    }

    public RunProbeClient(AppConfig config, ApiTransport transport) {
        this.config = config;
        this.api = new ApiClient(config, transport);
    }

    public ProbeReport probe(RunPlanStore.LockedRunPlan lockedPlan) throws Exception {
        return probe(lockedPlan, false);
    }

    public ProbeReport probe(RunPlanStore.LockedRunPlan lockedPlan, boolean facePipelineReady) throws Exception {
        JSONObject homeObj = api.postJsonChecked("run/getHomeRunInfo", "", false, config.fixedEnvelope);
        HomeTaskRule rule = ProbeEvaluator.parseHomeTaskRule(homeObj.toString());

        String stuStatus = "";
        if (rule != null && !rule.raRunArea.isEmpty()) {
            try {
                String req = new JSONObject().put("raRunArea", rule.raRunArea).toString();
                JSONObject rlObj = api.postJsonChecked("run/getRlStatus", req, false, config.fixedEnvelope);
                stuStatus = ProbeEvaluator.parseFaceStudentStatus(rlObj.toString());
            } catch (Exception ignored) {
                // Keep home probe usable even if getRlStatus fails on some school servers
            }
        }
        String nowHHmm = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
        return ProbeEvaluator.evaluateProbe(
                rule,
                stuStatus,
                lockedPlan == null ? null : lockedPlan.preview,
                nowHHmm,
                facePipelineReady
        );
    }
}
