package com.mihomo.tproxy.core

import com.mihomo.tproxy.model.Profile
import com.mihomo.tproxy.model.ProxySettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupManagerTest {

    private val sampleSettings = ProxySettings(
        themeMode = "dark",
        dynamicColor = false,
        mode = "global",
        rulePreset = "smart",
        dnsPreset = "google",
        ipv6 = true,
        tetherMode = "bypass",
        tunStack = "gvisor",
        mtu = 1500,
        perAppEnabled = true,
        perAppWhitelist = true,
        perAppPackages = setOf("org.telegram.messenger", "com.android.chrome"),
        adBlock = true,
        subUpdateHours = 12,
        autoFailover = false,
        customRulesTop = "DOMAIN-SUFFIX,openai.com,🚀 节点选择",
        allowLan = true,
        mixedPort = 7892,
        controllerPort = 9092,
        secret = "local-secret-must-not-leak"
    )

    private val sampleProfiles = listOf(
        Profile(
            id = "p1",
            name = "机场 A",
            kind = "url",
            url = "https://sub.example.com/token=secret123",
            content = "proxies:\n  - {name: HK1, type: ss, server: s, port: 443, cipher: aes-128-gcm, password: p}",
            updatedAt = 1700000000000L,
            nodeCount = 1
        )
    )

    @Test
    fun plainFullBackupRoundTripPreservesDataWithoutLeakingSecret() {
        val json = BackupManager.exportJson(
            settings = sampleSettings,
            profiles = sampleProfiles,
            activeId = "p1",
            includeProfiles = true,
            appVersion = "1.8.0"
        )
        assertFalse(BackupManager.isEncrypted(json))
        assertFalse(json.contains("local-secret-must-not-leak"))
        assertTrue(json.contains("sub.example.com"))

        val imported = BackupManager.importJson(json, keepSecret = "device-local-secret").getOrThrow()
        assertTrue(imported.includesProfiles)
        assertEquals("p1", imported.activeId)
        assertEquals(sampleProfiles, imported.profiles)
        assertEquals(sampleSettings.copy(secret = "device-local-secret"), imported.settings)
    }

    @Test
    fun desensitizedBackupExcludesSubscriptionsAndActiveId() {
        val json = BackupManager.exportJson(
            settings = sampleSettings,
            profiles = sampleProfiles,
            activeId = "p1",
            includeProfiles = false,
            appVersion = "1.8.0"
        )
        assertFalse(json.contains("sub.example.com"))
        assertFalse(json.contains("secret123"))

        val imported = BackupManager.importJson(json, keepSecret = "device-local-secret").getOrThrow()
        assertFalse(imported.includesProfiles)
        assertTrue(imported.profiles.isEmpty())
        assertEquals("", imported.activeId)
        assertEquals(sampleSettings.copy(secret = "device-local-secret"), imported.settings)
    }

    @Test
    fun encryptedBackupRoundTripAndWrongPasswordRejection() {
        val json = BackupManager.exportJson(
            settings = sampleSettings,
            profiles = sampleProfiles,
            activeId = "p1",
            includeProfiles = true,
            password = "MyStrongPassword!2026",
            appVersion = "1.8.0"
        )
        assertTrue(BackupManager.isEncrypted(json))
        assertFalse(json.contains("sub.example.com"))
        assertFalse(json.contains("openai.com"))

        val wrong = BackupManager.importJson(json, password = "wrong-password", keepSecret = "sec")
        assertTrue(wrong.isFailure)
        assertTrue(wrong.exceptionOrNull()?.message?.contains("密码错误") == true)

        val emptyPwd = BackupManager.importJson(json, password = "", keepSecret = "sec")
        assertTrue(emptyPwd.isFailure)

        val ok = BackupManager.importJson(json, password = "MyStrongPassword!2026", keepSecret = "sec").getOrThrow()
        assertEquals(sampleProfiles, ok.profiles)
        assertEquals(sampleSettings.copy(secret = "sec"), ok.settings)

        // Tampered ciphertext must fail GCM authentication tag check.
        val obj = JSONObject(json)
        val rawData = obj.getString("data")
        val flipped = (if (rawData.first() == 'A') 'B' else 'A') + rawData.substring(1)
        obj.put("data", flipped)
        val tampered = BackupManager.importJson(obj.toString(), password = "MyStrongPassword!2026", keepSecret = "sec")
        assertTrue(tampered.isFailure)
    }

    @Test
    fun rejectsMalformedOrUnsupportedBackups() {
        assertTrue(BackupManager.importJson("", keepSecret = "s").isFailure)
        assertTrue(BackupManager.importJson("not json", keepSecret = "s").isFailure)
        assertTrue(BackupManager.importJson("""{"app":"Other","schema":1,"settings":{}}""", keepSecret = "s").isFailure)
        assertTrue(BackupManager.importJson("""{"app":"TunClash","schema":99,"settings":{}}""", keepSecret = "s").isFailure)
        assertTrue(BackupManager.importJson("""{"app":"TunClash","schema":1}""", keepSecret = "s").isFailure)
    }
}
