package com.runlog.selftest

import com.google.gson.JsonParser
import com.runlog.core.AppConfig
import com.runlog.core.ConfigValidator
import com.runlog.core.DefaultSchoolHost
import com.runlog.core.Masking
import com.runlog.core.PcapTextParser
import com.runlog.core.SignUtils
import com.runlog.core.TaskSummaryParser
import com.runlog.core.crypto.YunCrypto
import com.runlog.core.face.BindApply
import com.runlog.core.face.DetectionBundle
import com.runlog.core.face.FaceBox
import com.runlog.core.face.FaceBundleCodec
import com.runlog.core.face.FaceConstants
import com.runlog.core.face.FaceDetection
import com.runlog.core.face.FaceOutcome
import com.runlog.core.face.FacePoint
import com.runlog.core.face.FaceQualityGate
import com.runlog.core.face.FaceVerifier
import com.runlog.core.face.FaceWindowScheduler
import com.runlog.core.face.VerifierConfig
import com.runlog.core.face.WindowTrigger
import com.runlog.core.protocol.ProbeEvaluator
import com.runlog.core.protocol.WirePayloadProjector
import com.runlog.core.protocol.YunBusinessException
import com.runlog.core.protocol.YunFaceInputException
import com.runlog.core.route.DeformConfig
import com.runlog.core.route.DeformProfile
import com.runlog.core.route.DeformRouteEngine
import com.runlog.core.route.GeoPoint
import com.runlog.core.route.ManagePointItem
import com.runlog.core.route.RouteFenceValidator
import com.runlog.core.route.RoutePointRow
import org.bouncycastle.asn1.gm.GMNamedCurves
import org.bouncycastle.crypto.generators.ECKeyPairGenerator
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECKeyGenerationParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.util.encoders.Base64
import java.security.SecureRandom
import kotlin.math.abs

fun main() {
    testLegacyCore()
    testCryptoAndCodec()
    testFenceValidator()
    testDeformEngine()
    testWireProjector()
    testProbeAndIsStandard()
    testEndToEndDryRunWireChain()
    testFaceQualityGate()
    testFaceBundleCodec()
    testFaceWindowScheduler()
    testFaceVerifier()
    testProbeFaceReady()
    testEndToEndFaceDryRunWireChain()
    println("RunLog Kotlin selftest passed")
}

private fun testLegacyCore() {
    val samplePcap = """
        POST /api/login/appLogin HTTP/1.1
        Host: sports.aiyyd.com:9011
        token: 1234567890abcdef
        deviceid: abcdef1234567890abcdef1234567890
        devicename: vivo(V2359A)
        version: 3.6.7
        platform: android
        uuid: BE4F7B9D-BA79-4046-A116-96B25CB95C43
        utc: 1781953823
        sign: abcdef

    """.trimIndent()

    val parsed = PcapTextParser.parse(samplePcap)
    check(parsed.candidates.size == 1) { "candidate count failed" }
    check(parsed.best.fields.schoolHost == DefaultSchoolHost) { "gateway host was not normalized" }
    check(parsed.best.fields.token == "1234567890abcdef") { "token extraction failed" }

    val validation = ConfigValidator.validateCandidate(parsed.best.fields)
    check(validation.valid) { "candidate should pass base validation: ${validation.summary}" }

    val bad = ConfigValidator.validate(AppConfig())
    check(!bad.valid && "token" in bad.missingFields) { "missing token should fail validation" }

    val masked = Masking.value("token", "1234567890abcdef")
    check(masked == "123456...cdef") { "masking failed: $masked" }

    val sign = SignUtils.requestSign("android", 1781953823, "ABC", "secret")
    check(sign.length == 32) { "md5 sign length failed" }

    val task = TaskSummaryParser.parse(
        "tasklist_0.json",
        "tasks_else",
        """{"data":{"recordMileage":2.84,"recodePace":5.61,"duration":956,"pointsList":[{"point":"1,2"},{"point":"3,4"}],"manageList":[{"point":"5,6"}]}}"""
    )
    check(task.distanceKm == 2.84) { "task distance failed" }
    check(task.durationSeconds == 956) { "task duration failed" }
    check(task.pointsCount == 2) { "task points failed: ${task.pointsCount}" }
    check(task.manageCount == 1) { "task manage count failed: ${task.manageCount}" }

    // Bare object without `data` wrapper + manageList BEFORE pointsList + quoted numbers
    val bareReordered = """{"manageList":[{"point":"5,6"}],"recodePace":"5.50","recordMileage":"2.20","duration":"726","pointsList":[{"point":"1,2"},{"point":"3,4"},{"point":"5,6"}]}"""
    val taskBare = TaskSummaryParser.parse("bare.json", "import", bareReordered)
    check(taskBare.distanceKm == 2.20 && taskBare.durationSeconds == 726 && taskBare.pace == 5.50) {
        "quoted numeric parsing failed: $taskBare"
    }
    check(taskBare.pointsCount == 3 && taskBare.manageCount == 1) {
        "manageList-before-pointsList parsing failed: $taskBare"
    }
}

private fun testCryptoAndCodec() {
    val sm4Key = YunCrypto.generateSm4KeyBase64()
    check(Base64.decode(sm4Key).size == 16) { "SM4 key must be 16 bytes" }

    val samplePlain = """{"code":200,"msg":"ok","token":"secret_token_999"}"""
    val sm4Cipher = YunCrypto.sm4EncryptBase64(samplePlain, sm4Key)
    check(YunCrypto.sm4DecryptBase64ToString(sm4Cipher, sm4Key) == samplePlain) { "SM4 roundtrip failed" }

    val gzBytes = YunCrypto.gzipApk(samplePlain.toByteArray(Charsets.UTF_8))
    check(gzBytes.size >= 18) { "gzip output too short" }
    check(gzBytes[0] == 0x1f.toByte() && gzBytes[1] == 0x8b.toByte() && gzBytes[9] == 0xff.toByte()) {
        "APK gzip header mismatch"
    }
    check(String(YunCrypto.ungzip(gzBytes), Charsets.UTF_8) == samplePlain) { "gzip roundtrip failed" }

    // Unified 3-form decodeResponse
    check(YunCrypto.decodeResponse(samplePlain, sm4Key) == samplePlain) { "plain decode failed" }
    check(YunCrypto.decodeResponse("\"" + sm4Cipher + "\"", sm4Key) == samplePlain) { "SM4 quoted decode failed" }
    val sm4Gz = YunCrypto.sm4EncryptBase64(gzBytes, sm4Key)
    check(YunCrypto.decodeResponse(sm4Gz, sm4Key) == samplePlain) { "SM4+gzip decode failed" }

    // SM2 keypair roundtrip & wire prefix 0x04 || C1(64) || C3(32) || C2
    val params = GMNamedCurves.getByName("sm2p256v1")
    val domain = ECDomainParameters(params.curve, params.g, params.n, params.h)
    val kpg = ECKeyPairGenerator()
    kpg.init(ECKeyGenerationParameters(domain, SecureRandom()))
    val kp = kpg.generateKeyPair()
    val pubB64 = Base64.toBase64String((kp.public as ECPublicKeyParameters).q.getEncoded(false))
    val privHex = (kp.private as ECPrivateKeyParameters).d.toString(16).padStart(64, '0')
    val sm2Cipher = YunCrypto.sm2EncryptBase64(sm4Key, pubB64)
    val decryptedSm4 = String(YunCrypto.sm2DecryptBase64(sm2Cipher, privHex), Charsets.UTF_8)
    check(decryptedSm4 == sm4Key) { "SM2 roundtrip mismatch: $decryptedSm4 vs $sm4Key" }

    // Also ensure production public key encrypts cleanly to expected wire length
    val prodPub = "BDdKFsuBf51UObke1pEgfER17biBg/5r8slqE4s8oOa8lVesWgIUxsRc+AmZ72GcuJ56f7avnyJe3CJY4n00LU4="
    val prodEnc = YunCrypto.sm2EncryptBase64(sm4Key, prodPub)
    val prodRaw = Base64.decode(prodEnc)
    check(prodRaw[0] == 0x04.toByte() && prodRaw.size == 1 + 64 + 32 + sm4Key.length) {
        "Production SM2 wire format check failed"
    }

    val redacted = YunCrypto.redactJson(samplePlain)
    check(!redacted.contains("secret_token_999")) { "redactJson leaked token: $redacted" }
}

private fun testFenceValidator() {
    val fenceJson = """
        {
          "type": "FeatureCollection",
          "features": [{
            "type": "Feature",
            "geometry": {
              "type": "Polygon",
              "coordinates": [[[117.2000, 31.8000], [117.2100, 31.8000], [117.2100, 31.8100], [117.2000, 31.8100], [117.2000, 31.8000]]]
            }
          }]
        }
    """.trimIndent()
    val ring = RouteFenceValidator.parsePolygonRing(fenceJson)
    check(ring.size == 4) { "fence ring size expected 4, got ${ring.size}" }
    RouteFenceValidator.validateRouteInside(
        listOf(GeoPoint(117.202, 31.802), GeoPoint(117.208, 31.808)),
        ring
    )

    var threwOutside = false
    try {
        RouteFenceValidator.validateRouteInside(
            listOf(GeoPoint(117.205, 31.805), GeoPoint(117.215, 31.805)),
            ring
        )
    } catch (_: IllegalArgumentException) {
        threwOutside = true
    }
    check(threwOutside) { "Expected fence violation exception" }

    // Self-intersecting bowtie must fail
    var threwSelfIntersect = false
    try {
        RouteFenceValidator.parsePolygonRing(
            """{"type":"Polygon","coordinates":[[[117.20,31.80],[117.21,31.81],[117.21,31.80],[117.20,31.81],[117.20,31.80]]]}"""
        )
    } catch (_: IllegalArgumentException) {
        threwSelfIntersect = true
    }
    check(threwSelfIntersect) { "Expected self-intersecting polygon rejection" }
}

private fun makeSyntheticTasklistJson(pointsCount: Int = 80, bogusCadence: Boolean = false): String {
    val pts = (0 until pointsCount).map { i ->
        val frac = i.toDouble() / (pointsCount - 1)
        GeoPoint(
            117.2000 + 0.0055 * kotlin.math.cos(frac * 2 * Math.PI),
            31.8000 + 0.0042 * kotlin.math.sin(frac * 2 * Math.PI)
        )
    }
    val cum = DeformRouteEngine.cumulativeMeters(pts)
    val totalDist = cum.last()
    val duration = (totalDist / 1000.0 * 360.0).toInt()
    val pace = (duration / 60.0) / (totalDist / 1000.0)
    val sb = StringBuilder()
    sb.append("""{"code":200,"data":{"manageList":[{"point":"${pts[0].lon},${pts[0].lat}","marked":"Y","index":0}],"pointsList":[""")
    for (i in 0 until pointsCount) {
        val m = cum[i]
        val t = (duration * (m / totalDist)).toInt()
        val step = if (bogusCadence) (t * 489.0 / 60.0).toInt() else (t * 165.0 / 60.0).toInt()
        if (i > 0) sb.append(",")
        sb.append(
            """{"point":"${pts[i].lon},${pts[i].lat}","runMileage":$m,"runTime":$t,"runStep":$step,"speed":"6.00","runStatus":"1","isFence":"Y"}"""
        )
    }
    sb.append("""],"duration":$duration,"recordMileage":${totalDist / 1000.0},"recodePace":$pace,"recodeCadence":${if (bogusCadence) 489 else 165},"recodeDislikes":1}}""")
    return sb.toString()
}

private fun testDeformEngine() {
    val taskJson = makeSyntheticTasklistJson()
    val src = DeformRouteEngine.extractSource(taskJson)
    check(src.points.size >= 8) { "extractSource failed" }
    val cad = src.cadenceSpm
    check(cad != null && cad in 160.0..170.0) { "expected ~165 spm, got $cad" }

    // Cadence sanity gate (489 spm rejected -> null)
    val bogusSrc = DeformRouteEngine.extractSource(makeSyntheticTasklistJson(bogusCadence = true))
    check(bogusSrc.cadenceSpm == null) { "cadence gate should reject 489 spm" }

    // GeoJSON & bare coordinates equivalence
    val coordsJson = src.points.joinToString(",", "[", "]") { "[${it.lon},${it.lat}]" }
    val geoJson = """{"type":"LineString","coordinates":$coordsJson}"""
    check(DeformRouteEngine.extractSource(coordsJson).points.size == src.points.size)
    check(DeformRouteEngine.extractSource(geoJson).points.size == src.points.size)

    // Determinism & seed divergence
    val cfg1 = DeformConfig(seed = 31337L, sampleSeconds = 2, profile = DeformProfile.STANDARD)
    val r1 = DeformRouteEngine.generateDeformRoute(taskJson, "test.json", cfg1)
    val r1Again = DeformRouteEngine.generateDeformRoute(taskJson, "test.json", cfg1)
    val r2 = DeformRouteEngine.generateDeformRoute(taskJson, "test.json", cfg1.copy(seed = 31338L))
    check(r1.fingerprint == r1Again.fingerprint) { "same seed must be deterministic" }
    check(r1.fingerprint != r2.fingerprint) { "different seeds must diverge" }
    check(r1.rows.all { it.isRunMock == "0" }) { "all deform rows must carry isRunMock=0" }
    check(r1.durationSeconds == (r1.rows.size - 1) * cfg1.sampleSeconds) { "duration inconsistency" }

    // Exact distance mode
    val exactCfg = DeformConfig(seed = 42L, sampleSeconds = 2, exactDistanceM = 2850.0)
    val rExact = DeformRouteEngine.generateDeformRoute(taskJson, "test.json", exactCfg)
    check(abs(rExact.sendLengthKm - 2.85) < 1e-6) { "exactDistanceM not honored: ${rExact.sendLengthKm}" }

    // Impossible window fails after 5 attempts with informative error
    var failedWindow = false
    try {
        DeformRouteEngine.generateDeformRoute(
            taskJson,
            "test.json",
            DeformConfig(seed = 31337L, sampleSeconds = 2, minDistanceM = 4800.0, maxDistanceM = 4900.0)
        )
    } catch (e: IllegalArgumentException) {
        failedWindow = e.message?.contains("连续 5 次重抽") == true
    }
    check(failedWindow) { "impossible distance window should fail after 5 attempts" }

    val replay = DeformRouteEngine.buildReplayRoute(taskJson, "replay.json")
    check(replay.scheme == "REPLAY" && replay.managePoints.size == 1) { "replay preview failed" }

    // Wrapped vs bare historical task equivalence in DeformRouteEngine
    val unwrappedDataJson = JsonParser.parseString(taskJson).asJsonObject.getAsJsonObject("data").toString()
    val srcFromWrapped = DeformRouteEngine.extractSource(taskJson)
    val srcFromBare = DeformRouteEngine.extractSource(unwrappedDataJson)
    check(srcFromWrapped.points.size == srcFromBare.points.size && abs(srcFromWrapped.lengthM - srcFromBare.lengthM) < 1e-6) {
        "wrapped vs bare extractSource mismatch"
    }
    val replayFromBare = DeformRouteEngine.buildReplayRoute(unwrappedDataJson, "bare_replay.json")
    check(replayFromBare.rows.size == replay.rows.size && abs(replayFromBare.sendLengthKm - replay.sendLengthKm) < 1e-6) {
        "wrapped vs bare buildReplayRoute mismatch"
    }
}

private fun testWireProjector() {
    val rows = listOf(
        RoutePointRow("117.2000,31.8000", 117.2000, 31.8000, 0.0, 0L, 0, "0.0", "1", "Y", "0", "1700000000"),
        RoutePointRow("117.2010,31.8000", 117.2010, 31.8000, 100.0, 30L, 0, "5.00", "1", "Y", "0", "1700000030"),
        RoutePointRow("117.2020,31.8000", 117.2020, 31.8000, 200.0, 60L, 0, "5.00", "1", "Y", "0", "1700000060")
    )
    val splitJson = WirePayloadProjector.buildSplitJson("REC_1", "STU_1", "113", rows, fallbackStrides = 0.8)
    val splitObj = JsonParser.parseString(splitJson).asJsonObject
    val expectedKeys = listOf(
        "StepNumber", "a", "b", "c", "cardPointList", "crsRunRecordId",
        "mileage", "orientationNum", "runSteps", "schoolId",
        "simulateNum", "speeds", "strides", "times", "userName"
    )
    check(splitObj.keySet().toList() == expectedKeys) { "split key order mismatch: ${splitObj.keySet()}" }
    check(!splitObj.has("time")) { "singular 'time' key must NEVER appear" }
    check(splitObj.get("times").asLong == 60L) { "times must be 60" }
    check(splitObj.get("b").isJsonNull && splitObj.get("c").isJsonNull) { "b and c must be explicit JSON null" }
    check(splitObj.get("StepNumber").asInt == 250) { "StepNumber mismatch: ${splitObj.get("StepNumber")}" }

    val ptObj = splitObj.getAsJsonArray("cardPointList")[0].asJsonObject
    val expectedPtKeys = listOf("isFence", "isRunMock", "point", "runMileage", "runStatus", "runStep", "runTime", "speed", "ts")
    check(ptObj.keySet().toList() == expectedPtKeys) { "point key order mismatch: ${ptObj.keySet()}" }
    check(ptObj.get("isRunMock").asString == "0") { "isRunMock must be '0'" }

    // finish body: empty manageList omitted; non-empty included; sysEdition prefixed; remake="0|{}"
    val finishEmpty = WirePayloadProjector.buildFinishJson(
        3.0, 165.0, 6.0, 0, emptyList(), "area", "195", "T3", "REC_1", 1080,
        "2026-12-04 10:00:00", "Pixel", "14", "3.6.7"
    )
    val feObj = JsonParser.parseString(finishEmpty).asJsonObject
    check(!feObj.has("manageList")) { "empty manageList must be omitted" }
    check(feObj.get("sysEdition").asString == "Android_14") { "sysEdition prefix missing" }
    check(feObj.get("remake").asString == "0|{}") { "remake mismatch" }

    val finishWithManage = WirePayloadProjector.buildFinishJson(
        3.0, 165.0, 6.0, 1, listOf(ManagePointItem("117.2,31.8", "Y", 0)),
        "area", "195", "T3", "REC_1", 1080, "2026-12-04 10:00:00", "Pixel", "Android_14", "3.6.7"
    )
    val fmObj = JsonParser.parseString(finishWithManage).asJsonObject
    check(fmObj.has("manageList") && fmObj.get("sysEdition").asString == "Android_14") {
        "manageList or double-prefix check failed"
    }

    check(WirePayloadProjector.computeUploadBatchSize(null, 10) == 10)
    check(WirePayloadProjector.computeUploadBatchSize(5, 10) == 61)
    check(WirePayloadProjector.computeUploadBatchSize(25, 10) == 26)

    val capped = WirePayloadProjector.capPointAtMileage(
        RoutePointRow("117.2020,31.8000", 117.2020, 31.8000, 220.0, 60L, 250, "5.00"),
        RoutePointRow("117.2000,31.8000", 117.2000, 31.8000, 180.0, 50L, 200, "5.00"),
        200.0
    )
    check(capped.reachedCap && abs(capped.point.runMileage - 200.0) < 1e-6 && abs(capped.point.lon - 117.2010) < 1e-6) {
        "capPointAtMileage failed"
    }
}

private fun testProbeAndIsStandard() {
    val schools = ProbeEvaluator.parseSchoolDirectory(
        """{"code":200,"data":[{"schoolId":113,"schoolName":"测试大学","schoolUrl":"https://sports.aiyyd.com:8000/"}]}"""
    )
    check(schools.size == 1 && schools[0].schoolId == "113" && schools[0].schoolUrl == "https://sports.aiyyd.com:8000")

    val homeJsonFaceY = """
        {"code":200,"data":{"raTargetNum":40,"cralist":[{
          "id":"193","raName":"大一跑","raType":"T3","raRunArea":"area1","schoolId":"113",
          "raSingleMileageMin":2.0,"raSingleMileageMax":5.0,"raCadenceMin":120,"raCadenceMax":210,
          "raDislikes":0,"passPointNum":5,"runFaceStatus":"Y","dayStartTime":"06:30","dayEndTime":"22:00"
        }]}}
    """.trimIndent()
    val rule = ProbeEvaluator.parseHomeTaskRule(homeJsonFaceY)!!
    val report = ProbeEvaluator.evaluateProbe(rule, "Y", null, "14:00")
    check(report.faceGateLevel == "BLOCKED_FACE_REQUIRED" && !report.canProceedStrict) {
        "face gate Y must block in strict mode"
    }
    check(report.inTimeWindow && report.timeWindowText == "06:30 ~ 22:00")

    val vCheat = ProbeEvaluator.evaluateIsStandard("""{"code":200,"data":{"isStandard":"Y","isCheat":"Y","msg":"cheat","url":"http://img","list":[{}]}}""")
    check(!vCheat.approved) { "isCheat=Y must reject even when isStandard=Y" }

    val vOk = ProbeEvaluator.evaluateIsStandard("""{"code":200,"data":{"isStandard":"Y","isCheat":"N","msg":"ok","url":"http://img","list":[{"isStandard":"Y"}]}}""")
    check(vOk.approved && vOk.listCount == 1) { "valid isStandard=Y with non-empty url/list must pass" }
}

private fun testEndToEndDryRunWireChain() {
    val taskJson = makeSyntheticTasklistJson(pointsCount = 90)
    val preview = DeformRouteEngine.generateDeformRoute(
        taskJson,
        "e2e_source.json",
        DeformConfig(seed = 20261204L, sampleSeconds = 2, exactDistanceM = 2400.0)
    )
    check(preview.rows.size > 70) { "expected > 70 points for 2400m route, got ${preview.rows.size}" }

    val params = GMNamedCurves.getByName("sm2p256v1")
    val domain = ECDomainParameters(params.curve, params.g, params.n, params.h)
    val kpg = ECKeyPairGenerator()
    kpg.init(ECKeyGenerationParameters(domain, SecureRandom()))
    val kp = kpg.generateKeyPair()
    val pubB64 = Base64.toBase64String((kp.public as ECPublicKeyParameters).q.getEncoded(false))
    val privHex = (kp.private as ECPrivateKeyParameters).d.toString(16).padStart(64, '0')

    fun roundTripServer(plainReqBytes: ByteArray, mockRespJson: String, onPlainDecoded: (String) -> Unit): String {
        val sm4Key = YunCrypto.generateSm4KeyBase64()
        val cipherKey = YunCrypto.sm2EncryptBase64(sm4Key, pubB64)
        val content = YunCrypto.sm4EncryptBase64(plainReqBytes, sm4Key)
        // Server side decrypt
        val serverKey = String(YunCrypto.sm2DecryptBase64(cipherKey, privHex), Charsets.UTF_8)
        check(serverKey == sm4Key) { "server SM2 decrypt key mismatch" }
        val decodedReq = YunCrypto.decodeResponse(content, serverKey)
        onPlainDecoded(decodedReq)
        val respEnc = YunCrypto.sm4EncryptBase64(mockRespJson, serverKey)
        return YunCrypto.decodeResponse(respEnc, sm4Key)
    }

    // Stage 1: getHomeRunInfo + getRlStatus
    val homeResp = roundTripServer(
        ByteArray(0),
        """{"code":200,"data":{"raTargetNum":40,"cralist":[{"id":"195","raName":"模拟无脸跑","raType":"T3","raRunArea":"AREA_1","schoolId":"113","raSingleMileageMin":1.0,"raSingleMileageMax":5.0,"raCadenceMin":110,"raCadenceMax":230,"raDislikes":0,"passPointNum":5,"runFaceStatus":"N","dayStartTime":"06:30","dayEndTime":"22:00"}]}}"""
    ) {}
    val rule = ProbeEvaluator.parseHomeTaskRule(homeResp)!!
    val batchSize = WirePayloadProjector.computeUploadBatchSize(rule.passPointNum, 10)
    check(batchSize == 61) { "expected passPointNum=5 -> batchSize=61, got $batchSize" }

    val rlResp = roundTripServer("""{"raRunArea":"AREA_1"}""".toByteArray(), """{"code":200,"data":{"runFaceStudentStatus":"Y"}}""") { req ->
        check(JsonParser.parseString(req).asJsonObject.get("raRunArea").asString == "AREA_1")
    }
    check(ProbeEvaluator.parseFaceStudentStatus(rlResp) == "Y")

    // Stage 2: run/start
    val startReq = WirePayloadProjector.buildStartJson(rule.raRunArea, rule.raType, rule.id)
    val startResp = roundTripServer(
        startReq.toByteArray(),
        """{"code":200,"data":{"id":"REC_E2E_1","recordStartTime":"2026-12-04 16:00:00","studentId":"STU_E2E","canSport":"Y","faceTime":0,"randomList":[]}}"""
    ) { req ->
        val obj = JsonParser.parseString(req).asJsonObject
        check(obj.get("raId").asString == "195" && obj.get("raType").asString == "T3")
    }
    val startData = JsonParser.parseString(startResp).asJsonObject.getAsJsonObject("data")
    val recId = startData.get("id").asString

    // Stage 3 & 5: split batches (with gzipApk) + tail batch
    val rows = preview.rows
    val splitBatch = rows.subList(0, batchSize)
    val splitJson = WirePayloadProjector.buildSplitJson(recId, "STU_E2E", "113", splitBatch, 0.8)
    roundTripServer(YunCrypto.gzipApk(splitJson.toByteArray()), """{"code":200,"msg":"ok","data":null}""") { req ->
        val obj = JsonParser.parseString(req).asJsonObject
        check(obj.has("times") && !obj.has("time")) { "split must use times and not time" }
        check(obj.has("b") && obj.get("b").isJsonNull && obj.has("c") && obj.get("c").isJsonNull)
        val pt = obj.getAsJsonArray("cardPointList")[0].asJsonObject
        check(pt.get("isRunMock").asString == "0" && !pt.has("isMock"))
    }

    // Stage 4 & 6: isStandard -> tail -> finish
    val p1Json = WirePayloadProjector.buildFinishJson(
        preview.sendLengthKm, preview.sendCadenceSpm, preview.sendPaceMinKm, 0,
        emptyList(), rule.raRunArea, rule.id, rule.raType, recId, preview.durationSeconds,
        "2026-12-04 16:00:00", "Pixel(8)", "15", "3.6.7"
    )
    val stdResp = roundTripServer(
        p1Json.toByteArray(),
        """{"code":200,"data":{"isStandard":"Y","isCheat":"N","msg":"达标","url":null,"list":[]}}"""
    ) { req ->
        val obj = JsonParser.parseString(req).asJsonObject
        check(obj.get("remake").asString == "0|{}" && obj.get("sysEdition").asString == "Android_15")
        check(!obj.has("manageList"))
    }
    check(ProbeEvaluator.evaluateIsStandard(stdResp).approved)

    val tailBatch = rows.subList(batchSize, rows.size)
    if (tailBatch.size >= 2) {
        val tailJson = WirePayloadProjector.buildSplitJson(recId, "STU_E2E", "113", tailBatch, 0.8)
        roundTripServer(YunCrypto.gzipApk(tailJson.toByteArray()), """{"code":200,"msg":"ok","data":null}""") { req ->
            check(JsonParser.parseString(req).asJsonObject.get("times").asLong > 0)
        }
    }

    val finishResp = roundTripServer(p1Json.toByteArray(), """{"code":200,"msg":"操作成功","data":null}""") { req ->
        check(JsonParser.parseString(req).asJsonObject.get("remake").asString == "0|{}")
    }
    check(JsonParser.parseString(finishResp).asJsonObject.get("code").asInt == 200)
}

private fun samplePassBox() = FaceBox(100.0, 120.0, 260.0, 360.0)
private fun samplePassPoints() = listOf(
    FacePoint(130.0, 180.0),
    FacePoint(230.0, 180.0),
    FacePoint(180.0, 240.0),
    FacePoint(140.0, 300.0),
    FacePoint(220.0, 300.0)
)

private fun testFaceQualityGate() {
    val pw = 400
    val ph = 500
    val pass = FaceQualityGate.checkFraming(samplePassBox(), samplePassPoints(), pw, ph)
    check(pass.ok && pass.reason == "准备就绪") { "baseline gate must pass: ${pass.reason}" }

    // Exact width bounds 0.4W .. 0.65W
    check(FaceQualityGate.checkFraming(FaceBox(100.0, 120.0, 260.0, 360.0), samplePassPoints(), pw, ph).ok)
    val tooFar = FaceQualityGate.checkFraming(FaceBox(100.0, 120.0, 259.9, 360.0), samplePassPoints(), pw, ph)
    check(!tooFar.ok && tooFar.reason.contains("过远")) { "tooFar check failed: ${tooFar.reason}" }
    check(FaceQualityGate.checkFraming(FaceBox(100.0, 120.0, 360.0, 340.0), samplePassPoints(), pw, ph).ok)
    val tooClose = FaceQualityGate.checkFraming(FaceBox(100.0, 120.0, 361.0, 340.0), samplePassPoints(), pw, ph)
    check(!tooClose.ok && tooClose.reason.contains("过近")) { "tooClose check failed: ${tooClose.reason}" }

    // Margin bounds
    check(!FaceQualityGate.checkFraming(FaceBox(100.0, 99.0, 260.0, 339.0), samplePassPoints(), pw, ph).ok)
    check(!FaceQualityGate.checkFraming(FaceBox(100.0, 140.0, 260.0, 401.0), samplePassPoints(), pw, ph).ok)
    check(!FaceQualityGate.checkFraming(FaceBox(39.0, 120.0, 199.0, 360.0), samplePassPoints(), pw, ph).ok)
    check(!FaceQualityGate.checkFraming(FaceBox(141.0, 120.0, 361.0, 360.0), samplePassPoints(), pw, ph).ok)
    check(!FaceQualityGate.checkFraming(FaceBox(-1.0, 120.0, 159.0, 360.0), samplePassPoints(), pw, ph).ok)

    // Yaw NaN (0/0) passes vs Inf (x/0) fails
    val nanPts = listOf(FacePoint(130.0, 180.0), FacePoint(130.0, 180.0), FacePoint(130.0, 240.0), FacePoint(140.0, 300.0), FacePoint(120.0, 300.0))
    val nanRes = FaceQualityGate.checkFraming(samplePassBox(), nanPts, pw, ph)
    check(nanRes.ok && nanRes.yaw.isNaN()) { "0/0 yaw should produce NaN and pass: ${nanRes.yaw}" }
    val infPts = listOf(FacePoint(130.0, 180.0), FacePoint(130.0, 180.0), FacePoint(180.0, 240.0), FacePoint(140.0, 300.0), FacePoint(120.0, 300.0))
    val infRes = FaceQualityGate.checkFraming(samplePassBox(), infPts, pw, ph)
    check(!infRes.ok && infRes.yaw.isInfinite()) { "x/0 yaw should produce Inf and fail" }

    // Pitch and roll bounds
    val lowPitchPts = listOf(FacePoint(130.0, 180.0), FacePoint(230.0, 180.0), FacePoint(180.0, 200.0), FacePoint(140.0, 300.0), FacePoint(220.0, 300.0))
    check(!FaceQualityGate.checkFraming(samplePassBox(), lowPitchPts, pw, ph).ok)
    val highPitchPts = listOf(FacePoint(130.0, 180.0), FacePoint(230.0, 180.0), FacePoint(180.0, 290.0), FacePoint(140.0, 300.0), FacePoint(220.0, 300.0))
    check(!FaceQualityGate.checkFraming(samplePassBox(), highPitchPts, pw, ph).ok)
    val tiltedPts = listOf(FacePoint(130.0, 160.0), FacePoint(230.0, 200.0), FacePoint(180.0, 240.0), FacePoint(140.0, 300.0), FacePoint(220.0, 300.0))
    check(!FaceQualityGate.checkFraming(samplePassBox(), tiltedPts, pw, ph).ok)

    // Score gate
    val lowScoreDet = FaceDetection(samplePassBox(), samplePassPoints(), score = 0.59, space = "image")
    check(!FaceQualityGate.evaluate(lowScoreDet, pw, ph).ok)

    // model640 letterbox coordinate mapping: symmetric 400x500 -> letterbox=(64, 0), scale=640/500=1.28
    val offX = 64.0
    val ox = 64.0
    val oy = 0.0
    val sx = (640.0 - 2.0 * ox) / pw.toDouble()
    val sy = (640.0 - 2.0 * oy) / ph.toDouble()
    val m640Box = FaceBox(
        samplePassBox().x1 * sx + ox,
        samplePassBox().y1 * sy + oy,
        samplePassBox().x2 * sx + ox,
        samplePassBox().y2 * sy + oy
    )
    val m640Pts = samplePassPoints().map { FacePoint(it.x * sx + ox, it.y * sy + oy) }
    val m640Det = FaceDetection(m640Box, m640Pts, score = 0.95, space = "model640", letterboxX = offX, letterboxY = oy)
    check(FaceQualityGate.evaluate(m640Det, pw, ph).ok) { "model640 mapping should pass" }

    // Manual landmarks normalization + suggest box
    val reversedOrder = listOf(
        FacePoint(230.0, 180.0), FacePoint(130.0, 180.0),
        FacePoint(180.0, 240.0),
        FacePoint(220.0, 300.0), FacePoint(140.0, 300.0)
    )
    val normalized = FaceQualityGate.normalizeManualLandmarks(reversedOrder)
    check(normalized[0].x < normalized[1].x && normalized[3].x < normalized[4].x)
    val autoBox = FaceQualityGate.suggestBoxFromLandmarks(normalized, pw, ph)
    check(FaceQualityGate.evaluate(FaceDetection(autoBox, normalized, 1.0, "image"), pw, ph).ok) {
        "suggested box from normal frontal points must pass K()"
    }
}

private fun testFaceBundleCodec() {
    val fakePhotoBytes = "FAKE_JPEG_PHOTO_BYTES_V21".toByteArray(Charsets.UTF_8)
    val sha = YunCrypto.sha256Hex(fakePhotoBytes)
    val det = FaceDetection(samplePassBox(), samplePassPoints(), 0.95, "image")
    val bundle = DetectionBundle(det, sha, "selfie.jpg", BindApply(afterExif = true, mirrored = false))
    val json = FaceBundleCodec.toJson(bundle)
    val parsed = FaceBundleCodec.parseBundle(json)
    FaceBundleCodec.verifyPhotoBinding(parsed, fakePhotoBytes, false)

    // Legacy single-detection format parse
    val legacyJson = """{"box":[100,120,260,360],"points":[[130,180],[230,180],[180,240],[140,300],[220,300]],"score":0.9,"space":"image","source_sha256":"$sha","bind_apply":{"after_exif":true,"mirrored":false}}"""
    val legacyParsed = FaceBundleCodec.parseBundle(legacyJson)
    FaceBundleCodec.verifyPhotoBinding(legacyParsed, fakePhotoBytes, false)

    // Rejections: missing sha / wrong sha / after_exif=false / mirrored mismatch
    var rejected = 0
    fun expectReject(block: () -> Unit) {
        try {
            block()
        } catch (_: YunFaceInputException) {
            rejected++
        }
    }
    expectReject { FaceBundleCodec.verifyPhotoBinding(bundle.copy(sourceSha256 = null), fakePhotoBytes, false) }
    expectReject { FaceBundleCodec.verifyPhotoBinding(bundle.copy(sourceSha256 = "0".repeat(64)), fakePhotoBytes, false) }
    expectReject { FaceBundleCodec.verifyPhotoBinding(bundle.copy(bindApply = BindApply(false, false)), fakePhotoBytes, false) }
    expectReject { FaceBundleCodec.verifyPhotoBinding(bundle, fakePhotoBytes, true) }
    check(rejected == 4) { "expected 4 binding rejections, got $rejected" }
}

private fun testFaceWindowScheduler() {
    val wins = FaceWindowScheduler.windowsFromRandomList("REC1", listOf(0.5, 1.2, 2.0))
    check(wins.size == 3 && wins[0].idStr == "REC10" && wins[1].windowM == 1200.0)
    val trigger = WindowTrigger(wins)

    // Baseline 0 first event crossing + inFlight blocking
    val w1 = trigger.onDistance(0.5) // exact boundary 500m == 500m
    check(w1 != null && w1.idStr == "REC10" && trigger.inFlight)
    check(trigger.onDistance(1.25) == null) { "while inFlight, second window must not pop" }
    // Non-monotonic ignored
    check(trigger.onDistance(1.1) == null)
    // Negative throws
    var negThrew = false
    try {
        trigger.onDistance(-0.1)
    } catch (_: YunFaceInputException) {
        negThrew = true
    }
    check(negThrew)

    w1!!.compareSuccess = "Y"
    trigger.inFlight = false
    // w2 (1200m) was skipped while inFlight; trigger checks incompleteWithin
    val incomplete = trigger.incompleteWithin(1500)
    check(incomplete.size == 1 && incomplete[0].idStr == "REC11") { "incompleteWithin should catch skipped window" }
}

private fun testFaceVerifier() {
    val payload = FaceVerifier.buildCompareBody("REC_88", "BASE64_NO_WRAP_ABC")
    val bodyObj = JsonParser.parseString(payload).asJsonObject
    check(bodyObj.keySet().toList() == listOf("faceBaseData", "recordId"))
    val redacted = YunCrypto.redactJson(payload)
    check(!redacted.contains("BASE64_NO_WRAP_ABC")) { "redactJson must mask faceBaseData" }

    // Response parsing
    check(FaceVerifier.parseCompareResponse("""{"code":200,"data":{"status":"Y","msg":"ok"}}""").isSuccess)
    check(FaceVerifier.parseCompareResponse("""{"code":200,"data":{"status":"N","msg":"mismatch"}}""").state == "compare_failed")
    check(FaceVerifier.parseCompareResponse("""{"code":500,"msg":"err"}""").state == "transport_failed")

    // Immediate retry x2 then success
    var clock = 1000L
    var calls = 0
    val verifierOk = FaceVerifier(
        cfg = VerifierConfig(3, 1000L, 30000L, 3000L),
        attemptFn = { _, _ ->
            calls++
            if (calls <= 2) FaceOutcome("transport_failed", detail = "net") else FaceOutcome("success")
        },
        clockMs = { clock },
        sleepMs = { ms -> clock += ms },
        deadlineMs = 15000L
    )
    val res1 = verifierOk.run(byteArrayOf(1, 2, 3))
    check(res1.isSuccess && res1.attempts == 3) { "expected success after 2 retries, got $res1" }

    // Terminal compare_failed -> 1 attempt only
    var cfCalls = 0
    val verifierCf = FaceVerifier(
        attemptFn = { _, _ -> cfCalls++; FaceOutcome("compare_failed", msg = "不匹配") },
        clockMs = { 0L },
        sleepMs = { }
    )
    check(verifierCf.run(byteArrayOf(1)).state == "compare_failed" && cfCalls == 1)

    // Pending phase exhaustion -> 识别超时(3004)
    var pClock = 0L
    var pCalls = 0
    val verifierTimeout = FaceVerifier(
        cfg = VerifierConfig(2, 100L, 600L, 200L),
        attemptFn = { _, _ -> pCalls++; FaceOutcome("transport_failed") },
        clockMs = { pClock },
        sleepMs = { ms -> pClock += ms }
    )
    val resTo = verifierTimeout.run(byteArrayOf(1))
    check(resTo.state == "transport_failed" && resTo.msg.contains("3004") && pCalls > 3)

    // Late success dropped when deadline passes during attempt
    var dlClock = 0L
    val verifierLate = FaceVerifier(
        attemptFn = { _, _ ->
            dlClock += 2000L
            FaceOutcome("success")
        },
        clockMs = { dlClock },
        sleepMs = { ms -> dlClock += ms },
        deadlineMs = 1500L
    )
    check(verifierLate.run(byteArrayOf(1)).state == "expired")

    // Session terminated drops late callback
    var terminated = false
    val verifierTerm = FaceVerifier(
        attemptFn = { _, _ ->
            terminated = true
            FaceOutcome("success")
        },
        clockMs = { 0L },
        sleepMs = { },
        stopSignal = { terminated }
    )
    check(verifierTerm.run(byteArrayOf(1)).state == "session_terminated")
}

private fun testProbeFaceReady() {
    val homeJsonFaceY = """
        {"code":200,"data":{"raTargetNum":40,"cralist":[{
          "id":"193","raName":"大一跑","raType":"T3","raRunArea":"area1","schoolId":"113",
          "raSingleMileageMin":2.0,"raSingleMileageMax":5.0,"raCadenceMin":120,"raCadenceMax":210,
          "raDislikes":0,"passPointNum":5,"runFaceStatus":"Y","dayStartTime":"06:30","dayEndTime":"22:00"
        }]}}
    """.trimIndent()
    val rule = ProbeEvaluator.parseHomeTaskRule(homeJsonFaceY)!!
    val rReady = ProbeEvaluator.evaluateProbe(rule, "Y", null, "14:00", facePipelineReady = true)
    check(rReady.faceGateLevel == "FACE_PIPELINE_READY" && rReady.canProceedStrict) {
        "facePipelineReady should unblock when stu=Y: $rReady"
    }
    val rN = ProbeEvaluator.evaluateProbe(rule, "N", null, "14:00", facePipelineReady = true)
    check(rN.faceGateLevel == "BLOCKED_STUDENT_STATUS" && !rN.canProceedStrict) {
        "stu=N must still block even if local photo is ready"
    }
    val rN1 = ProbeEvaluator.evaluateProbe(rule, "N1", null, "14:00", facePipelineReady = true)
    check(rN1.faceGateLevel == "BLOCKED_STUDENT_STATUS" && !rN1.canProceedStrict) {
        "stu=N1 must always block"
    }

    // runFaceStatus = null should evaluate as CLEAR (OK, no face upload triggered)
    val homeJsonFaceNull = """
        {"code":200,"data":{"raTargetNum":40,"cralist":[{
          "id":"201","raName":"大二男生跑","raType":"T3","raRunArea":"area2","schoolId":"113",
          "raSingleMileageMin":2.0,"raSingleMileageMax":5.0,"raCadenceMin":120,"raCadenceMax":210,
          "raDislikes":0,"passPointNum":5,"runFaceStatus":null,"dayStartTime":"06:30","dayEndTime":"22:00"
        }]}}
    """.trimIndent()
    val nullRule = ProbeEvaluator.parseHomeTaskRule(homeJsonFaceNull)!!
    val rNull = ProbeEvaluator.evaluateProbe(nullRule, "N", null, "14:00", facePipelineReady = false)
    check(rNull.faceGateLevel == "CLEAR" && rNull.canProceedStrict) {
        "runFaceStatus=null should be CLEAR and allowed: $rNull"
    }
    check(rNull.checks.firstOrNull()?.severity == "OK") {
        "runFaceStatus=null check severity must be OK"
    }
}

private fun testEndToEndFaceDryRunWireChain() {
    val taskJson = makeSyntheticTasklistJson(pointsCount = 90)
    val preview = DeformRouteEngine.generateDeformRoute(
        taskJson,
        "e2e_face_source.json",
        DeformConfig(seed = 20261204L, sampleSeconds = 2, exactDistanceM = 2000.0)
    )
    val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
    val b64 = YunCrypto.base64NoWrap(fakeJpeg)

    val params = GMNamedCurves.getByName("sm2p256v1")
    val domain = ECDomainParameters(params.curve, params.g, params.n, params.h)
    val kpg = ECKeyPairGenerator()
    kpg.init(ECKeyGenerationParameters(domain, SecureRandom()))
    val kp = kpg.generateKeyPair()
    val pubB64 = Base64.toBase64String((kp.public as ECPublicKeyParameters).q.getEncoded(false))
    val privHex = (kp.private as ECPrivateKeyParameters).d.toString(16).padStart(64, '0')

    fun roundTripServer(plainReqBytes: ByteArray, mockRespJson: String, verify: (String) -> Unit): String {
        val sm4Key = YunCrypto.generateSm4KeyBase64()
        val cipherKey = YunCrypto.sm2EncryptBase64(sm4Key, pubB64)
        val content = YunCrypto.sm4EncryptBase64(plainReqBytes, sm4Key)
        val serverKey = String(YunCrypto.sm2DecryptBase64(cipherKey, privHex), Charsets.UTF_8)
        val decoded = YunCrypto.decodeResponse(content, serverKey)
        verify(decoded)
        val respEnc = YunCrypto.sm4EncryptBase64(mockRespJson, serverKey)
        return YunCrypto.decodeResponse(respEnc, sm4Key)
    }

    val recId = "REC_FACE_E2E"
    val windows = FaceWindowScheduler.windowsFromRandomList(recId, listOf(0.6, 1.5))
    val trigger = WindowTrigger(windows)
    var maxM = 0
    var faceUploads = 0

    for (row in preview.rows) {
        maxM = maxOf(maxM, row.runMileage.toInt())
        val w = trigger.onDistance(row.runMileage / 1000.0)
        if (w != null) {
            val outcome = FaceVerifier(
                cfg = VerifierConfig(1, 0L, 0L, 0L),
                attemptFn = { bytes, _ ->
                    val reqBody = FaceVerifier.buildCompareBody(recId, YunCrypto.base64NoWrap(bytes))
                    val resp = roundTripServer(
                        reqBody.toByteArray(Charsets.UTF_8),
                        """{"code":200,"msg":"ok","data":{"status":"Y","msg":"passed"}}"""
                    ) { decoded ->
                        val o = JsonParser.parseString(decoded).asJsonObject
                        check(o.keySet().toList() == listOf("faceBaseData", "recordId"))
                        check(o.get("recordId").asString == recId)
                        check(o.get("faceBaseData").asString == b64)
                    }
                    faceUploads++
                    FaceVerifier.parseCompareResponse(resp)
                },
                clockMs = { 1000L },
                sleepMs = { },
                deadlineMs = 20000L
            ).run(fakeJpeg)
            trigger.inFlight = false
            check(outcome.isSuccess)
            w.uploadSuccess = "Y"
            w.compareSuccess = "Y"
        }
    }
    check(faceUploads == 2) { "expected 2 face uploads across 2000m route, got $faceUploads" }
    check(trigger.incompleteWithin(maxM).isEmpty()) { "all windows within 2000m must be completed" }
    check(FaceConstants.COMPARE_PATH == "run/appFace/runFaceInfoComparison")
}
