package com.mihomo.tproxy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles widget button taps through an app-private, non-exported receiver.
 * The exported AppWidgetProvider only handles system APPWIDGET_UPDATE broadcasts,
 * so other installed apps cannot toggle the proxy or start speed tests.
 */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appCtx = context.applicationContext
        when (intent.action) {
            ACTION_TOGGLE -> {
                val pending = goAsync()
                TunClashWidgetProvider.runBounded(pending) { done ->
                    appCtx.appContainer.coreRepo.toggleProxy {
                        scope.launch {
                            try {
                                TunClashWidgetProvider.refreshAllWidgets(appCtx)
                            } finally {
                                done()
                            }
                        }
                    }
                }
            }
            ACTION_SPEEDTEST -> {
                val pending = goAsync()
                TunClashWidgetProvider.runBounded(pending) { done ->
                    scope.launch {
                        try {
                            appCtx.appContainer.coreRepo.speedTestAll()
                            TunClashWidgetProvider.refreshAllWidgets(appCtx)
                        } finally {
                            done()
                        }
                    }
                }
            }
            ACTION_REFRESH -> {
                val pending = goAsync()
                TunClashWidgetProvider.runBounded(pending) { done ->
                    scope.launch {
                        try {
                            TunClashWidgetProvider.refreshAllWidgets(appCtx)
                        } finally {
                            done()
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.mihomo.tproxy.widget.ACTION_TOGGLE"
        const val ACTION_SPEEDTEST = "com.mihomo.tproxy.widget.ACTION_SPEEDTEST"
        const val ACTION_REFRESH = "com.mihomo.tproxy.widget.ACTION_REFRESH"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
