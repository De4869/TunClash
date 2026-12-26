package com.mihomo.tproxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppShortcutsTest {

    @Test
    fun parsesAllLauncherShortcutActions() {
        assertEquals(AppShortcuts.Kind.TOGGLE, AppShortcuts.parseAction(AppShortcuts.ACTION_TOGGLE))
        assertEquals(AppShortcuts.Kind.NODES, AppShortcuts.parseAction(AppShortcuts.ACTION_NODES))
        assertEquals(AppShortcuts.Kind.SPEEDTEST, AppShortcuts.parseAction(AppShortcuts.ACTION_SPEEDTEST))
        assertEquals(AppShortcuts.Kind.PIN_WIDGET, AppShortcuts.parseAction(AppShortcuts.ACTION_PIN_WIDGET))
    }

    @Test
    fun ignoresUnrelatedAndMissingActions() {
        assertNull(AppShortcuts.parseAction(null))
        assertNull(AppShortcuts.parseAction("android.intent.action.MAIN"))
        assertNull(AppShortcuts.parseAction("android.intent.action.VIEW"))
        assertNull(AppShortcuts.parseAction("com.mihomo.tproxy.action.AUTOMATION"))
    }
}
