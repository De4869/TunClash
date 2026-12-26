package com.mihomo.tproxy.core

import com.mihomo.tproxy.data.SettingsRepository
import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxySettings
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Exports and imports TunClash configuration backups as plain or AES-256-GCM encrypted JSON.
 * Controller secrets are never exported; restoring always preserves the local controller secret.
 */
object BackupManager {

    const val APP_MARKER = "TunClash"
    const val SCHEMA_VERSION = 1
    private const val KDF_ALGO = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 65_536
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    data class BackupPayload(
        val settings: ProxySettings,
        val profiles: List<Profile>,
        val activeId: String,
        val includesProfiles: Boolean
    )

    fun exportJson(
        settings: ProxySettings,
        profiles: List<Profile>,
        activeId: String,
        includeProfiles: Boolean,
        password: String = "",
        appVersion: String = ""
    ): String {
        val now = System.currentTimeMillis()
        val exportedProfiles = if (includeProfiles) profiles else emptyList()
        val exportedActive = if (includeProfiles && exportedProfiles.any { it.id == activeId }) activeId else ""
        val plain = JSONObject().apply {
            put("app", APP_MARKER)
            put("schema", SCHEMA_VERSION)
            put("exportedAt", now)
            if (appVersion.isNotBlank()) put("appVersion", appVersion)
            put("encrypted", false)
            put("includesProfiles", includeProfiles)
            put("settings", JSONObject(SettingsRepository.encodeSettings(settings)))
            put("profiles", JSONArray(SettingsRepository.encodeProfiles(exportedProfiles)))
            put("activeId", exportedActive)
        }
        val pwd = password.trim()
        if (pwd.isEmpty()) {
            return plain.toString(2)
        }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val key = deriveKey(pwd, salt, KDF_ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plain.toString().toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return JSONObject().apply {
            put("app", APP_MARKER)
            put("schema", SCHEMA_VERSION)
            put("exportedAt", now)
            if (appVersion.isNotBlank()) put("appVersion", appVersion)
            put("encrypted", true)
            put("includesProfiles", includeProfiles)
            put("kdf", KDF_ALGO)
            put("iter", KDF_ITERATIONS)
            put("cipher", "AES/GCM/NoPadding")
            put("salt", enc.encodeToString(salt))
            put("iv", enc.encodeToString(iv))
            put("data", enc.encodeToString(ciphertext))
        }.toString(2)
    }

    fun isEncrypted(raw: String): Boolean = runCatching {
        val obj = JSONObject(raw.trim())
        obj.optString("app") == APP_MARKER && obj.optBoolean("encrypted", false)
    }.getOrDefault(false)

    fun importJson(
        raw: String,
        password: String = "",
        keepSecret: String
    ): Result<BackupPayload> = runCatching {
        val text = raw.trim().removePrefix("\uFEFF")
        require(text.isNotEmpty()) { "备份文件为空" }
        val root = runCatching { JSONObject(text) }.getOrElse {
            throw IllegalArgumentException("备份文件不是有效的 JSON 格式")
        }
        require(root.optString("app") == APP_MARKER) { "不是 TunClash 备份文件" }
        val schema = root.optInt("schema", -1)
        require(schema in 1..SCHEMA_VERSION) { "不支持的备份版本（schema=$schema）" }

        val plainObj = if (root.optBoolean("encrypted", false)) {
            val pwd = password.trim()
            require(pwd.isNotEmpty()) { "此备份已加密，请输入备份密码" }
            val iter = root.optInt("iter", KDF_ITERATIONS).coerceIn(10_000, 500_000)
            val dec = Base64.getDecoder()
            val salt = runCatching { dec.decode(root.getString("salt")) }.getOrElse {
                throw IllegalArgumentException("备份文件加密参数损坏")
            }
            val iv = runCatching { dec.decode(root.getString("iv")) }.getOrElse {
                throw IllegalArgumentException("备份文件加密参数损坏")
            }
            val data = runCatching { dec.decode(root.getString("data")) }.getOrElse {
                throw IllegalArgumentException("备份文件密文损坏")
            }
            val key = deriveKey(pwd, salt, iter)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plainBytes = try {
                cipher.doFinal(data)
            } catch (_: AEADBadTagException) {
                throw IllegalArgumentException("备份密码错误或文件已损坏")
            } catch (_: Exception) {
                throw IllegalArgumentException("备份解密失败，请检查密码或文件完整性")
            }
            JSONObject(String(plainBytes, Charsets.UTF_8))
        } else {
            root
        }

        require(plainObj.optString("app") == APP_MARKER) { "备份内容校验失败" }
        val settingsObj = plainObj.optJSONObject("settings")
            ?: throw IllegalArgumentException("备份缺少设置字段")
        val settings = SettingsRepository.decodeSettings(settingsObj.toString(), keepSecret)
        val includesProfiles = plainObj.optBoolean("includesProfiles", plainObj.has("profiles"))
        val profiles = if (includesProfiles) {
            val arr = plainObj.optJSONArray("profiles")
            if (arr != null) SettingsRepository.decodeProfiles(arr.toString()) else emptyList()
        } else {
            emptyList()
        }
        val rawActiveId = plainObj.optString("activeId", "")
        val activeId = if (includesProfiles && profiles.any { it.id == rawActiveId }) {
            rawActiveId
        } else {
            profiles.firstOrNull()?.id.orEmpty()
        }
        BackupPayload(
            settings = settings,
            profiles = profiles,
            activeId = activeId,
            includesProfiles = includesProfiles
        )
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGO)
            return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
