package com.mihomo.tproxy

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Material You 4x1 home screen widget displaying connection state, mode, active node + latency,
 * plus one-tap speed test and proxy power toggle.
 */
class TunClashWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pending = goAsync()
        runBounded(pending) { done ->
            scope.launch {
                try {
                    pushSnapshot(context.applicationContext, appWidgetManager, appWidgetIds)
                } finally {
                    done()
                }
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        internal fun runBounded(pending: PendingResult, block: (done: () -> Unit) -> Unit) {
            val finished = AtomicBoolean(false)
            val mainHandler = Handler(Looper.getMainLooper())
            val timeout = Runnable {
                if (finished.compareAndSet(false, true)) pending.finish()
            }
            mainHandler.postDelayed(timeout, 8_500L)
            val done = {
                mainHandler.removeCallbacks(timeout)
                if (finished.compareAndSet(false, true)) pending.finish()
            }
            block(done)
        }

        fun requestUpdate(context: Context) {
            val appCtx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(appCtx)
            val ids = mgr.getAppWidgetIds(ComponentName(appCtx, TunClashWidgetProvider::class.java))
            if (ids.isEmpty()) return
            scope.launch {
                runCatching { pushSnapshot(appCtx, mgr, ids) }
            }
        }

        internal fun refreshAllWidgets(appCtx: Context) {
            val mgr = AppWidgetManager.getInstance(appCtx)
            val ids = mgr.getAppWidgetIds(ComponentName(appCtx, TunClashWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                runCatching { pushSnapshot(appCtx, mgr, ids) }
            }
        }

        private fun pushSnapshot(
            appCtx: Context,
            mgr: AppWidgetManager,
            ids: IntArray
        ) {
            val container = appCtx.appContainer
            val repo = container.coreRepo
            val state = repo.coreState.value
            val running = state.coreRunning || runCatching { repo.api.version() != null }.getOrDefault(false)
            val liveMode = if (running) {
                runCatching { repo.api.configs()?.optString("mode") }.getOrNull().orEmpty().ifBlank { state.mode }
            } else {
                container.settingsRepo.settings.value.mode
            }
            val paused = running && liveMode == "direct" && (state.paused || container.settingsRepo.paused.value)
            val connected = running && !paused
            val (_, nodeName, delayMs) = repo.activeNodeSummary()

            val modeLabel = when (liveMode) {
                "global" -> "全局"
                "direct" -> "直连"
                else -> "规则"
            }
            val statusText = when {
                !running -> "TunClash · 未运行"
                paused -> "TunClash · 已暂停"
                else -> "已连接 · $modeLabel"
            }
            val nodeText = when {
                !running && nodeName.isNotBlank() -> "预选：$nodeName"
                !running -> "点击右侧按钮开启代理"
                paused -> "当前直连 · 点击恢复代理"
                nodeName.isNotBlank() && delayMs > 0 -> "$nodeName · ${delayMs}ms"
                nodeName.isNotBlank() -> nodeName
                else -> "透明代理运行中"
            }
            val dotColor = ContextCompat.getColor(
                appCtx,
                when {
                    connected -> R.color.widget_dot_ok
                    paused -> R.color.widget_dot_warn
                    else -> R.color.widget_dot_idle
                }
            )
            val powerBg = if (connected) R.drawable.bg_widget_btn_active else R.drawable.bg_widget_btn_tonal
            val powerTint = ContextCompat.getColor(
                appCtx,
                if (connected) R.color.widget_on_primary else R.color.widget_on_secondary_container
            )

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val openAppIntent = PendingIntent.getActivity(
                appCtx,
                1001,
                Intent(appCtx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                flags
            )
            val toggleIntent = PendingIntent.getBroadcast(
                appCtx,
                1002,
                Intent(appCtx, WidgetActionReceiver::class.java).setAction(WidgetActionReceiver.ACTION_TOGGLE),
                flags
            )
            val speedIntent = PendingIntent.getBroadcast(
                appCtx,
                1003,
                Intent(appCtx, WidgetActionReceiver::class.java).setAction(WidgetActionReceiver.ACTION_SPEEDTEST),
                flags
            )

            for (id in ids) {
                val rv = RemoteViews(appCtx.packageName, R.layout.widget_tunclash)
                rv.setTextViewText(R.id.widget_status, statusText)
                rv.setTextViewText(R.id.widget_node, nodeText)
                rv.setTextColor(R.id.widget_dot, dotColor)
                rv.setInt(R.id.widget_btn_toggle, "setBackgroundResource", powerBg)
                rv.setInt(R.id.widget_btn_toggle, "setColorFilter", powerTint)
                rv.setOnClickPendingIntent(R.id.widget_info_area, openAppIntent)
                rv.setOnClickPendingIntent(R.id.widget_btn_toggle, toggleIntent)
                rv.setOnClickPendingIntent(R.id.widget_btn_speedtest, speedIntent)
                mgr.updateAppWidget(id, rv)
            }
        }
    }
}
