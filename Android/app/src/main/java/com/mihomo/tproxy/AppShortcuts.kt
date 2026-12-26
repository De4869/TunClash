package com.mihomo.tproxy

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

data class AppShortcutEvent(val seq: Long, val kind: AppShortcuts.Kind)

/**
 * Actions launched from the launcher icon long-press menu (static shortcuts.xml).
 *
 * Android does not allow a live widget to be embedded directly inside the icon
 * long-press popup; the closest supported flow is exposing quick actions plus a
 * "pin widget" shortcut that asks the system launcher to place the widget.
 */
object AppShortcuts {
    const val ACTION_TOGGLE = "com.mihomo.tproxy.shortcut.TOGGLE"
    const val ACTION_NODES = "com.mihomo.tproxy.shortcut.NODES"
    const val ACTION_SPEEDTEST = "com.mihomo.tproxy.shortcut.SPEEDTEST"
    const val ACTION_PIN_WIDGET = "com.mihomo.tproxy.shortcut.PIN_WIDGET"

    enum class Kind { TOGGLE, NODES, SPEEDTEST, PIN_WIDGET }

    fun parseAction(action: String?): Kind? = when (action) {
        ACTION_TOGGLE -> Kind.TOGGLE
        ACTION_NODES -> Kind.NODES
        ACTION_SPEEDTEST -> Kind.SPEEDTEST
        ACTION_PIN_WIDGET -> Kind.PIN_WIDGET
        else -> null
    }

    /**
     * Asks the current launcher to pin the TunClash widget. Returns false when the
     * launcher does not implement requestPinAppWidget so the caller can show a
     * manual "long-press home screen -> Widgets" fallback hint.
     */
    fun requestPinWidget(ctx: Context): Boolean {
        val appCtx = ctx.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx) ?: return false
        if (!mgr.isRequestPinAppWidgetSupported) return false
        val provider = ComponentName(appCtx, TunClashWidgetProvider::class.java)
        return runCatching { mgr.requestPinAppWidget(provider, null, null) }.getOrDefault(false)
    }
}
