package com.runlog.network;

import com.runlog.core.crypto.YunCrypto;
import com.runlog.core.face.FaceConstants;

import org.bouncycastle.asn1.gm.GMNamedCurves;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.crypto.generators.ECKeyPairGenerator;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.crypto.params.ECKeyGenerationParameters;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.crypto.params.ECPublicKeyParameters;
import org.bouncycastle.util.encoders.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Offline dry-run fake transport.
 *
 * Decrypts incoming SM2+SM4(+gzip) envelopes using a generated paired SM2 keypair,
 * validates 3.6.7 wire payload invariants, and returns encrypted responses using the
 * request's exact SM4 key. Performs zero network I/O.
 */
public class FakeApiTransport implements ApiTransport {

    public static final class CallRecord {
        public final String path;
        public final boolean envelopeVerified;
        public final String requestSnippet;

        public CallRecord(String path, boolean envelopeVerified, String requestSnippet) {
            this.path = path;
            this.envelopeVerified = envelopeVerified;
            this.requestSnippet = requestSnippet;
        }
    }

    private final String testPublicKeyB64;
    private final String testPrivateHex;
    private final String fixedCipherKeyEncrypted;
    private final String fixedSm4KeyB64;
    private final int homeDislikes;
    private final String homeFaceStatus;
    private final List<Double> dryFaceWindowsKm;
    private final String dryFaceCompareStatus;
    private final List<CallRecord> records = new ArrayList<>();

    public FakeApiTransport(
            String fixedCipherKeyEncrypted,
            String fixedSm4KeyB64,
            int homeDislikes,
            String homeFaceStatus
    ) {
        this(fixedCipherKeyEncrypted, fixedSm4KeyB64, homeDislikes, homeFaceStatus, Collections.emptyList(), "Y");
    }

    public FakeApiTransport(
            String fixedCipherKeyEncrypted,
            String fixedSm4KeyB64,
            int homeDislikes,
            String homeFaceStatus,
            List<Double> dryFaceWindowsKm,
            String dryFaceCompareStatus
    ) {
        this.fixedCipherKeyEncrypted = fixedCipherKeyEncrypted == null ? "" : fixedCipherKeyEncrypted;
        this.fixedSm4KeyB64 = fixedSm4KeyB64 == null ? "" : fixedSm4KeyB64;
        this.homeDislikes = Math.max(0, homeDislikes);
        this.homeFaceStatus = (homeFaceStatus == null || homeFaceStatus.isEmpty()) ? "N" : homeFaceStatus;
        this.dryFaceWindowsKm = dryFaceWindowsKm == null ? Collections.emptyList() : new ArrayList<>(dryFaceWindowsKm);
        this.dryFaceCompareStatus = (dryFaceCompareStatus == null || dryFaceCompareStatus.isEmpty()) ? "Y" : dryFaceCompareStatus;

        X9ECParameters params = GMNamedCurves.getByName("sm2p256v1");
        ECDomainParameters domain = new ECDomainParameters(params.getCurve(), params.getG(), params.getN(), params.getH());
        ECKeyPairGenerator kpg = new ECKeyPairGenerator();
        kpg.init(new ECKeyGenerationParameters(domain, new SecureRandom()));
        AsymmetricCipherKeyPair kp = kpg.generateKeyPair();
        this.testPublicKeyB64 = Base64.toBase64String(((ECPublicKeyParameters) kp.getPublic()).getQ().getEncoded(false));
        String hex = ((ECPrivateKeyParameters) kp.getPrivate()).getD().toString(16);
        while (hex.length() < 64) hex = "0" + hex;
        this.testPrivateHex = hex;
    }

    public String getTestPublicKeyB64() {
        return testPublicKeyB64;
    }

    public synchronized List<CallRecord> getRecords() {
        return Collections.unmodifiableList(new ArrayList<>(records));
    }

    @Override
    public synchronized TransportResponse execute(
            String url,
            String body,
            Map<String, String> headers,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws Exception {
        String path = URI.create(url).getPath();
        if (path == null) path = url;

        JSONObject env = new JSONObject(body);
        String cipherKey = env.optString("cipherKey", "");
        String content = env.optString("content", "");

        String sm4KeyB64;
        boolean verified;
        if (!fixedCipherKeyEncrypted.isEmpty() && fixedCipherKeyEncrypted.equals(cipherKey)) {
            sm4KeyB64 = fixedSm4KeyB64;
            verified = true;
        } else {
            byte[] keyBytes = YunCrypto.sm2DecryptBase64(cipherKey, testPrivateHex);
            sm4KeyB64 = new String(keyBytes, java.nio.charset.StandardCharsets.UTF_8);
            verified = true;
        }

        String decodedPayload = content.isEmpty() ? "" : YunCrypto.decodeResponse(content, sm4KeyB64);
        validateWireInvariants(path, decodedPayload);
        records.add(new CallRecord(path, verified, YunCrypto.safeSnippet(decodedPayload, 140)));

        JSONObject response = respond(path);
        String encryptedResponse = YunCrypto.sm4EncryptBase64(response.toString(), sm4KeyB64);
        return new TransportResponse(200, encryptedResponse);
    }

    private void validateWireInvariants(String path, String payload) throws Exception {
        if (path.endsWith("/run/splitPointCheating") || path.endsWith("/run/splitPoints")) {
            JSONObject obj = new JSONObject(payload);
            if (!obj.has("times") || obj.has("time")) {
                throw new IllegalStateException("Dry-Run 自检拦截：split 报文缺少 times 或仍含错误键 time");
            }
            if (!obj.has("b") || !obj.has("c")) {
                throw new IllegalStateException("Dry-Run 自检拦截：split 报文缺少显式 null 字段 b/c");
            }
            JSONArray pts = obj.optJSONArray("cardPointList");
            if (pts == null || pts.length() < 2) {
                throw new IllegalStateException("Dry-Run 自检拦截：cardPointList 点数不足 2");
            }
            JSONObject p0 = pts.getJSONObject(0);
            if (!p0.has("isRunMock") || p0.has("isMock")) {
                throw new IllegalStateException("Dry-Run 自检拦截：3.6.7 UpPointModel 必须使用 isRunMock 而非 isMock");
            }
        } else if (path.endsWith("/run/isStandard") || path.endsWith("/run/finish")) {
            JSONObject obj = new JSONObject(payload);
            if (!"0|{}".equals(obj.optString("remake"))) {
                throw new IllegalStateException("Dry-Run 自检拦截：finish/isStandard 报文 remake 应为 0|{}");
            }
            if (!obj.optString("sysEdition").startsWith("Android_")) {
                throw new IllegalStateException("Dry-Run 自检拦截：sysEdition 缺少 Android_ 前缀");
            }
        } else if (path.endsWith("/run/appFace/runFaceInfoComparison")) {
            JSONObject obj = new JSONObject(payload);
            if (obj.length() != 2 || !obj.has("faceBaseData") || !obj.has("recordId")) {
                throw new IllegalStateException("Dry-Run 自检拦截：人脸比对报文必须且仅含 faceBaseData 与 recordId 两个键");
            }
            String rec = obj.optString("recordId", "").trim();
            String b64 = obj.optString("faceBaseData", "");
            if (rec.isEmpty() || b64.isEmpty()) {
                throw new IllegalStateException("Dry-Run 自检拦截：recordId 或 faceBaseData 为空");
            }
            if (b64.startsWith("data:image") || b64.contains("\n") || b64.contains("\r")) {
                throw new IllegalStateException("Dry-Run 自检拦截：faceBaseData 必须为 NO_WRAP Base64 且不含 data:image 前缀");
            }
            byte[] jpeg = Base64.decode(b64);
            if (jpeg.length < 4 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8) {
                throw new IllegalStateException("Dry-Run 自检拦截：faceBaseData 解码后不是有效 JPEG 头 (0xFF 0xD8)");
            }
            if (jpeg.length > FaceConstants.MAX_BYTES) {
                throw new IllegalStateException("Dry-Run 自检拦截：人脸 JPEG 体积 " + jpeg.length + "B 超过 153600B");
            }
        }
    }

    private JSONObject respond(String path) throws Exception {
        JSONObject root = new JSONObject();
        root.put("code", 200);
        root.put("msg", "dry-run");
        if (path.endsWith("/run/getHomeRunInfo")) {
            JSONObject item = new JSONObject();
            item.put("id", "900001");
            item.put("raName", "离线演练跑步任务");
            item.put("raType", "T1");
            item.put("raRunArea", "DRY_AREA");
            item.put("schoolId", "000");
            item.put("raDislikes", homeDislikes);
            item.put("raSingleMileageMin", 0.5);
            item.put("raSingleMileageMax", 25.0);
            item.put("raCadenceMin", 90);
            item.put("raCadenceMax", 260);
            item.put("passPointNum", 10);
            item.put("runFaceStatus", homeFaceStatus);
            item.put("dayStartTime", "00:00");
            item.put("dayEndTime", "23:59");
            item.put("raTargetNum", 40);
            item.put("points", "");
            JSONArray cralist = new JSONArray().put(item);
            JSONObject data = new JSONObject().put("cralist", cralist).put("raTargetNum", 40);
            root.put("data", data);
        } else if (path.endsWith("/run/getRlStatus")) {
            root.put("data", new JSONObject().put("runFaceStudentStatus", "Y"));
        } else if (path.endsWith("/run/start")) {
            JSONObject data = new JSONObject();
            data.put("recordStartTime", "2026-12-04 12:00:00");
            data.put("id", "DRY_REC_900001");
            data.put("studentId", "DRYRUN001");
            if ("Y".equalsIgnoreCase(homeFaceStatus) && !dryFaceWindowsKm.isEmpty()) {
                data.put("faceTime", 15);
                data.put("randomList", new JSONArray(dryFaceWindowsKm));
            } else {
                data.put("faceTime", 0);
                data.put("randomList", new JSONArray());
            }
            data.put("canSport", "Y");
            root.put("data", data);
        } else if (path.endsWith("/run/appFace/runFaceInfoComparison")) {
            JSONObject data = new JSONObject();
            data.put("status", dryFaceCompareStatus);
            data.put("msg", "Y".equalsIgnoreCase(dryFaceCompareStatus) ? "dry-run 人脸比对通过" : "dry-run 模拟比对未通过");
            root.put("data", data);
        } else if (path.endsWith("/run/isStandard")) {
            JSONObject data = new JSONObject();
            data.put("isStandard", "Y");
            data.put("isCheat", "N");
            data.put("msg", "dry-run 校验通过");
            data.put("url", JSONObject.NULL);
            data.put("list", new JSONArray());
            root.put("data", data);
        } else {
            root.put("data", JSONObject.NULL);
        }
        return root;
    }
}
