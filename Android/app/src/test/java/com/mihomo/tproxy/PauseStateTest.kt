package com.mihomo.tproxy

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.mihomo.tproxy.data.SettingsRepository
import com.mihomo.tproxy.model.resolvePauseState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PauseStateTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun globalDirectIsNotMisclassifiedAsPaused() {
        val (paused, mode) = resolvePauseState(
            running = true,
            coreMode = "direct",
            savedMode = "direct",
            savedPaused = false
        )
        assertFalse(paused)
        assertEquals("direct", mode)
    }

    @Test
    fun explicitPauseStaysPausedAndRemembersPreviousMode() {
        for (savedMode in listOf("rule", "global", "direct")) {
            val (paused, displayMode) = resolvePauseState(
                running = true,
                coreMode = "direct",
                savedMode = savedMode,
                savedPaused = true
            )
            assertTrue(paused)
            assertEquals(savedMode, displayMode)
        }
    }

    @Test
    fun externalModeSwitchOrStoppedCoreClearsPausedFlag() {
        val (pausedWhenSwitched, modeWhenSwitched) = resolvePauseState(
            running = true,
            coreMode = "global",
            savedMode = "rule",
            savedPaused = true
        )
        assertFalse(pausedWhenSwitched)
        assertEquals("global", modeWhenSwitched)

        val (pausedWhenStopped, modeWhenStopped) = resolvePauseState(
            running = false,
            coreMode = "direct",
            savedMode = "direct",
            savedPaused = true
        )
        assertFalse(pausedWhenStopped)
        assertEquals("direct", modeWhenStopped)
    }

    @Test
    fun storePersistsPausedIndependentlyOfSettingsMode() = runBlocking {
        val dsFile = File(tmp.newFolder(), "pause.preferences_pb")
        val ds = PreferenceDataStoreFactory.create(produceFile = { dsFile })
        val repo = SettingsRepository(ds, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        repo.updateSettings(repo.settings.value.copy(mode = "direct"))
        assertFalse(repo.paused.value)

        repo.setPaused(true)
        assertTrue(repo.paused.value)
        assertEquals("direct", repo.settings.value.mode)

        repo.setPaused(false)
        assertFalse(repo.paused.value)
        assertEquals("direct", repo.settings.value.mode)
        repo.flushWrites()
    }

    @Test
    fun storePersistsTrafficTotalsAndCachesSettings() = runBlocking {
        val dsFile = File(tmp.newFolder(), "traffic.preferences_pb")
        val ds = PreferenceDataStoreFactory.create(produceFile = { dsFile })
        val writeJob = SupervisorJob()
        val repo = SettingsRepository(ds, CoroutineScope(writeJob + Dispatchers.IO))
        repo.saveTrafficTotals(123456L, 789012L)
        assertEquals(123456L to 789012L, repo.trafficTotals.value)
        writeJob.children.toList().forEach { it.join() }
        repo.flushWrites()

        // Fresh SettingsRepository instance reads persisted totals
        val reloadJob = SupervisorJob()
        val reloaded = SettingsRepository(ds, CoroutineScope(reloadJob + Dispatchers.IO))
        assertEquals(123456L to 789012L, reloaded.trafficTotals.value)

        reloaded.resetTrafficTotals()
        assertEquals(0L to 0L, reloaded.trafficTotals.value)
        reloadJob.children.toList().forEach { it.join() }
        reloaded.flushWrites()
    }
}
