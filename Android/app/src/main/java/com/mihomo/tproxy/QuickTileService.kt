package com.mihomo.tproxy

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Quick Settings tile: one tap to start, pause, or resume transparent proxying without opening the app.
 * Uses the zero-su loopback HTTP probe first so pulling down Quick Settings responds immediately.
 */
class QuickTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        refreshTile()
    }

    override fun onClick() {
        val container = applicationContext.appContainer
        container.coreRepo.toggleProxy {
            refreshTile()
        }
    }

    private fun refreshTile() {
        scope.launch {
            val container = applicationContext.appContainer
            val running = runCatching {
                container.coreRepo.api.version() != null || container.coreRepo.core.status()
            }.getOrDefault(false)
            val liveMode = if (running) runCatching {
                container.coreRepo.api.configs()?.optString("mode")
            }.getOrNull().orEmpty() else ""
            val paused = running && liveMode == "direct" &&
                (container.settingsRepo.paused.value || container.coreRepo.core.pauseFlagState() == true)
            if (running && container.coreRepo.proxiesState.value.groups.isEmpty()) {
                runCatching { container.coreRepo.refreshProxies() }
            }
            val (_, activeLeaf, _) = container.coreRepo.activeNodeSummary()
            val modeLabel = when (liveMode) {
                "global" -> "全局"
                "direct" -> "直连"
                else -> "规则"
            }
            withContext(Dispatchers.Main) {
                qsTile?.let { tile ->
                    tile.state = if (running && !paused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    tile.label = "TunClash"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        tile.subtitle = when {
                            !running -> "未运行"
                            paused -> "已暂停"
                            activeLeaf.isNotBlank() -> "$modeLabel · ${activeLeaf.take(16)}"
                            else -> "已连接 · $modeLabel"
                        }
                    }
                    tile.updateTile()
                }
            }
        }
    }
}
