package com.mihomo.tproxy.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppInventoryTest {

    @Test
    fun parseUsersExtractsMainWorkAndDualAppSpaces() {
        val out = """
            Users:
            	UserInfo{0:Owner:c13} running
            	UserInfo{10:Work profile:30} running
            	UserInfo{11:CloneSpace:400010} running
            	UserInfo{999:XSpace:800010} running
        """.trimIndent()
        val users = AppInventory.parseUsers(out)
        assertEquals(listOf(0, 10, 11, 999), users.map { it.userId })
        assertEquals("", users[0].displayLabel)
        assertTrue(users[1].displayLabel.contains("10"))
        assertTrue(users[3].displayLabel.contains("999"))
    }

    @Test
    fun parsePackagesWithUidHandlesBothUidAndPlainFormats() {
        val out = """
            package:com.tencent.mm uid:99910234
            package:org.telegram.messenger uid:99910235
            package:com.example.legacy
        """.trimIndent()
        val map = AppInventory.parsePackagesWithUid(out, 999)
        assertEquals(99910234, map["com.tencent.mm"])
        assertEquals(99910235, map["org.telegram.messenger"])
        assertEquals(-1, map["com.example.legacy"])
    }

    @Test
    fun entryKeyPreservesBackwardsCompatibilityForUserZero() {
        assertEquals("com.tencent.mm", AppInventory.entryKey("com.tencent.mm", 0))
        assertEquals(0 to "com.tencent.mm", AppInventory.parseEntryKey("com.tencent.mm"))
        assertEquals("999:com.tencent.mm", AppInventory.entryKey("com.tencent.mm", 999))
        assertEquals(999 to "com.tencent.mm", AppInventory.parseEntryKey("999:com.tencent.mm"))
    }

    @Test
    fun proxyPrioritySortsSelectedThenOverseasThenDomesticThenSystem() {
        val wechat = AppInstance("com.tencent.mm", "com.tencent.mm", 0, "", "微信", 10100, false)
        val taobao = AppInstance("com.taobao.taobao", "com.taobao.taobao", 0, "", "淘宝", 10101, false)
        val notes = AppInstance("com.example.notes", "com.example.notes", 0, "", "Notes", 10102, false)
        val telegram = AppInstance("org.telegram.messenger", "org.telegram.messenger", 0, "", "Telegram", 10103, false)
        val telegramClone = AppInstance("999:org.telegram.messenger", "org.telegram.messenger", 999, "分身 · 999", "Telegram", 99910103, false)
        val via = AppInstance("mark.via", "mark.via", 0, "", "Via", 10440, false)
        val chatgpt = AppInstance("com.openai.chatgpt", "com.openai.chatgpt", 0, "", "ChatGPT", 10104, false)
        val sysApp = AppInstance("com.android.settings", "com.android.settings", 0, "", "设置", 1000, true)

        val sorted = listOf(wechat, sysApp, taobao, notes, telegramClone, via, telegram, chatgpt)
            .sortedWith(AppInventory.appPickerComparator(selected = setOf("mark.via")))

        assertEquals("mark.via", sorted[0].key)
        assertEquals("com.openai.chatgpt", sorted[1].key)
        assertEquals("org.telegram.messenger", sorted[2].key)
        assertEquals("999:org.telegram.messenger", sorted[3].key)
        assertEquals("com.example.notes", sorted[4].key)
        assertTrue(sorted.indexOf(wechat) > sorted.indexOf(notes))
        assertTrue(sorted.indexOf(taobao) > sorted.indexOf(notes))
        assertEquals("com.android.settings", sorted.last().key)
    }
}
