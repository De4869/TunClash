package com.mihomo.tproxy

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mihomo.tproxy.model.isUnexpectedCoreExit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoppedAlertTest {

    @Test
    fun onlyUnrequestedUnmarkedStopCountsAsCrash() {
        assertTrue(isUnexpectedCoreExit(wasRunning = true, running = false, expectingStop = false, cleanStop = false))
        assertFalse(isUnexpectedCoreExit(wasRunning = true, running = false, expectingStop = true, cleanStop = false))
        assertFalse(isUnexpectedCoreExit(wasRunning = true, running = false, expectingStop = false, cleanStop = true))
        assertFalse(isUnexpectedCoreExit(wasRunning = true, running = true, expectingStop = false, cleanStop = false))
        assertFalse(isUnexpectedCoreExit(wasRunning = false, running = false, expectingStop = false, cleanStop = false))
    }

    @Test
    fun crashAlertCanBeClearedWhenCoreIsRunningAgain() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadow = shadowOf(nm)

        assertTrue(HandoffNotifier.show(app, "内核异常退出 · 已恢复直连，可重新开启代理", critical = true))
        assertEquals(1, shadow.allNotifications.size)

        HandoffNotifier.clearStoppedAlert(app)
        assertTrue(shadow.allNotifications.isEmpty())
    }

    @Test
    fun normalHandoffChipNeverSaysProxyStopped() {
        assertEquals("已切 Wi-Fi", HandoffNotifier.shortChipText("已切换至 Wi-Fi · 已秒速重连", critical = false))
        assertEquals("代理已停", HandoffNotifier.shortChipText("内核异常退出 · 已恢复直连", critical = true))
    }
}
