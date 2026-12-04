package com.runlog.core.crypto

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.runlog.core.protocol.YunDecodeException
import com.runlog.core.protocol.YunException
import org.bouncycastle.asn1.gm.GMNamedCurves
import org.bouncycastle.crypto.engines.SM2Engine
import org.bouncycastle.crypto.engines.SM4Engine
import org.bouncycastle.crypto.paddings.PKCS7Padding
import org.bouncycastle.crypto.paddings.PaddedBufferedBlockCipher
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithRandom
import org.bouncycastle.util.encoders.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream

/**
 * Pure JVM cryptographic, gzip, envelope decode, and log redaction utilities.
 *
 * Uses BouncyCastle Base64 exclusively so Android minSdk 23 remains supported.
 */
object YunCrypto {
    private val GZIP_APK_HEADER = byteArrayOf(
        0x1f.toByte(), 0x8b.toByte(), 0x08, 0x00,
        0x00, 0x00, 0x00, 0x00, 0x00, 0xff.toByte()
    )

    private val SENSITIVE_KEYS = setOf(
        "token", "password", "appsecret", "cipherkey", "cipherkeyencrypted",
        "content", "facebasedata", "map_key", "md5key", "privatekey", "sign",
        "recordfacedata", "deviceid", "device_id", "uuid"
    )

    private val compactGson: Gson = GsonBuilder().disableHtmlEscaping().serializeNulls().create()

    private val sm2Domain: ECDomainParameters by lazy {
        val params = GMNamedCurves.getByName("sm2p256v1")
        ECDomainParameters(params.curve, params.g, params.n, params.h)
    }

    @JvmStatic
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(java.util.Locale.US, "%02x", b.toInt() and 0xff))
        }
        return sb.toString()
    }

    @JvmStatic
    fun base64NoWrap(bytes: ByteArray): String {
        return Base64.toBase64String(bytes)
    }

    @JvmStatic
    fun md5Lower(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(java.util.Locale.US, "%02x", b.toInt() and 0xff))
        }
        return sb.toString()
    }

    @JvmStatic
    fun requestSign(platform: String, utc: Long, uuid: String, md5Key: String): String {
        return md5Lower("platform=$platform&utc=$utc&uuid=$uuid&appsecret=$md5Key")
    }

    @JvmStatic
    @JvmOverloads
    fun generateSm4KeyBase64(rng: SecureRandom = SecureRandom()): String {
        val key = ByteArray(16)
        rng.nextBytes(key)
        return Base64.toBase64String(key)
    }

    @JvmStatic
    fun sm4EncryptBase64(plainText: String, keyBase64: String): String {
        return sm4EncryptBase64(plainText.toByteArray(StandardCharsets.UTF_8), keyBase64)
    }

    @JvmStatic
    fun sm4EncryptBase64(plainBytes: ByteArray, keyBase64: String): String {
        val key = decodeBase64(keyBase64)
        return Base64.toBase64String(sm4Crypt(true, key, plainBytes))
    }

    @JvmStatic
    fun sm4DecryptBase64(cipherBase64: String, keyBase64: String): ByteArray {
        val key = decodeBase64(keyBase64)
        val cipherBytes = decodeBase64(cipherBase64)
        return sm4Crypt(false, key, cipherBytes)
    }

    @JvmStatic
    fun sm4DecryptBase64ToString(cipherBase64: String, keyBase64: String): String {
        return String(sm4DecryptBase64(cipherBase64, keyBase64), StandardCharsets.UTF_8)
    }

    private fun sm4Crypt(encrypt: Boolean, key: ByteArray, input: ByteArray): ByteArray {
        if (key.size != 16) {
            throw YunException("SM4 密钥长度必须为 16 字节，实际 ${key.size}")
        }
        val cipher = PaddedBufferedBlockCipher(SM4Engine(), PKCS7Padding())
        cipher.init(encrypt, KeyParameter(key))
        val out = ByteArray(cipher.getOutputSize(input.size))
        var len = cipher.processBytes(input, 0, input.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOf(len)
    }

    /**
     * Encrypts UTF-8 text with SM2 public key (65-byte uncompressed 0x04||X||Y in Base64)
     * producing wire format Base64(0x04 || C1(64) || C3(32) || C2).
     */
    @JvmStatic
    @JvmOverloads
    fun sm2EncryptBase64(
        plainText: String,
        publicKeyBase64: String,
        random: SecureRandom = SecureRandom()
    ): String {
        val pubBytes = decodeBase64(publicKeyBase64)
        if (pubBytes.size != 65 || pubBytes[0] != 0x04.toByte()) {
            throw YunException("SM2 公钥必须为 65 字节未压缩格式，实际 ${pubBytes.size}")
        }
        val plainBytes = plainText.toByteArray(StandardCharsets.UTF_8)
        val point = sm2Domain.curve.decodePoint(pubBytes)
        val pubParams = ECPublicKeyParameters(point, sm2Domain)
        val engine = SM2Engine(SM2Engine.Mode.C1C3C2)
        engine.init(true, ParametersWithRandom(pubParams, random))
        val encrypted = engine.processBlock(plainBytes, 0, plainBytes.size)
        val expectedLen = 1 + 64 + 32 + plainBytes.size
        if (encrypted.isEmpty() || encrypted[0] != 0x04.toByte() || encrypted.size != expectedLen) {
            throw YunException("SM2 密文格式异常：len=${encrypted.size}, expected=$expectedLen")
        }
        return Base64.toBase64String(encrypted)
    }

    /**
     * Decrypts Base64(0x04 || C1 || C3 || C2) using raw 32-byte private key hex or Base64.
     */
    @JvmStatic
    fun sm2DecryptBase64(cipherBase64: String, privateKeyBase64OrHex: String): ByteArray {
        val cipherBytes = decodeBase64(cipherBase64)
        if (cipherBytes.size < 98 || cipherBytes[0] != 0x04.toByte()) {
            throw YunDecodeException("SM2 密文格式非法或过短")
        }
        val trimmed = privateKeyBase64OrHex.trim()
        val privBigInt = if (trimmed.length == 64 && trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            BigInteger(trimmed, 16)
        } else {
            BigInteger(1, decodeBase64(trimmed))
        }
        val privParams = ECPrivateKeyParameters(privBigInt, sm2Domain)
        val engine = SM2Engine(SM2Engine.Mode.C1C3C2)
        engine.init(false, privParams)
        return try {
            engine.processBlock(cipherBytes, 0, cipherBytes.size)
        } catch (e: Exception) {
            throw YunDecodeException("SM2 解密失败: ${e.message}", e)
        }
    }

    /**
     * Produces deterministic RFC-1952 gzip container matching Java/APK GZIPOutputStream header
     * (MTIME=0, XFL=0, OS=0xFF).
     */
    @JvmStatic
    fun gzipApk(rawBytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        val body = ByteArrayOutputStream()
        try {
            deflater.setInput(rawBytes)
            deflater.finish()
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count > 0) {
                    body.write(buf, 0, count)
                } else if (deflater.needsInput()) {
                    break
                }
            }
        } finally {
            deflater.end()
        }
        val crc = CRC32()
        crc.update(rawBytes)
        val trailer = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(crc.value.toInt())
            .putInt(rawBytes.size)
            .array()

        val out = ByteArrayOutputStream(GZIP_APK_HEADER.size + body.size() + 8)
        out.write(GZIP_APK_HEADER)
        body.writeTo(out)
        out.write(trailer)
        return out.toByteArray()
    }

    @JvmStatic
    fun ungzip(gzipBytes: ByteArray): ByteArray {
        return try {
            GZIPInputStream(ByteArrayInputStream(gzipBytes)).use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } catch (e: Exception) {
            throw YunDecodeException("gzip 解压失败: ${e.message}", e)
        }
    }

    /**
     * Unified three-form response decoder: plain JSON / SM4 Base64 / SM4 + gzip.
     */
    @JvmStatic
    fun decodeResponse(rawText: String?, sm4KeyBase64: String): String {
        var trimmed = rawText?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            throw YunDecodeException("空响应")
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return trimmed
        }
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            trimmed = unquoteJsonString(trimmed)
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return trimmed
        }
        val decrypted = try {
            sm4DecryptBase64(trimmed, sm4KeyBase64)
        } catch (e: Exception) {
            throw YunDecodeException("SM4 解密失败: ${e.message}", e)
        }
        val finalBytes = if (decrypted.size >= 2 &&
            decrypted[0] == 0x1f.toByte() &&
            decrypted[1] == 0x8b.toByte()
        ) {
            ungzip(decrypted)
        } else {
            decrypted
        }
        return String(finalBytes, StandardCharsets.UTF_8)
    }

    @JvmStatic
    @JvmOverloads
    fun maskSecret(value: String?, keepHead: Int = 4): String {
        val s = value ?: ""
        if (s.isEmpty()) return "<empty>"
        if (s.length <= keepHead + 2) return "***"
        return s.take(keepHead) + "***" + s.takeLast(2)
    }

    @JvmStatic
    @JvmOverloads
    fun safeSnippet(text: String?, limit: Int = 220): String {
        val s = text?.trim().orEmpty()
        if (s.isEmpty()) return "<empty>"
        if (s.startsWith("{") || s.startsWith("[")) {
            val redacted = redactJson(s)
            return if (redacted.length > limit) redacted.take(limit) + "..." else redacted
        }
        val bytes = s.toByteArray(StandardCharsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = StringBuilder()
        for (i in 0 until minOf(4, digest.size)) {
            hex.append(String.format(java.util.Locale.US, "%02x", digest[i].toInt() and 0xff))
        }
        return "<非 JSON 响应 ${bytes.size}B sha256:$hex>"
    }

    @JvmStatic
    fun redactJson(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return ""
        if (!text.startsWith("{") && !text.startsWith("[")) {
            return redactInlineSecrets(text)
        }
        return try {
            val el = JsonParser.parseString(text)
            compactGson.toJson(redactElement(el))
        } catch (_: Exception) {
            redactInlineSecrets(text)
        }
    }

    private fun redactElement(el: JsonElement): JsonElement {
        if (el.isJsonObject) {
            val obj = JsonObject()
            for ((k, v) in el.asJsonObject.entrySet()) {
                if (k.lowercase() in SENSITIVE_KEYS) {
                    val str = if (v.isJsonPrimitive) v.asString else v.toString()
                    obj.addProperty(k, maskSecret(str))
                } else {
                    obj.add(k, redactElement(v))
                }
            }
            return obj
        }
        if (el.isJsonArray) {
            val arr = JsonArray()
            for (item in el.asJsonArray) {
                arr.add(redactElement(item))
            }
            return arr
        }
        return el
    }

    private fun redactInlineSecrets(text: String): String {
        return text.replace(
            Regex("""(?i)\b(token|password|cipherKey|cipherKeyEncrypted|md5key|privatekey|sign|faceBaseData)\s*([=:])\s*([^\s,;]+)""")
        ) { m ->
            "${m.groupValues[1]}${m.groupValues[2]}${maskSecret(m.groupValues[3])}"
        }
    }

    private fun decodeBase64(b64: String): ByteArray {
        val cleaned = b64.replace("\\s+".toRegex(), "")
        if (cleaned.isEmpty()) return ByteArray(0)
        return Base64.decode(cleaned)
    }

    private fun unquoteJsonString(value: String): String {
        val body = value.substring(1, value.length - 1)
        return body
            .replace("\\\"", "\"")
            .replace("\\/", "/")
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
            .replace("\\\\", "\\")
    }
}
