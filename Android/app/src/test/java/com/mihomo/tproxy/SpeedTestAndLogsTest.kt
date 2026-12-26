package com.mihomo.tproxy

import com.mihomo.tproxy.data.CoreRepository
import com.mihomo.tproxy.model.GroupInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestAndLogsTest {

    @Test
    fun oneClickSpeedTestPreservesSelectedUrlTestGroup() {
        val groups = listOf(
            GroupInfo(name = "节点选择", type = "Selector", now = "自动选择", nodes = listOf("自动选择", "Node A", "Node B")),
            GroupInfo(name = "自动选择", type = "URLTest", now = "Node A", nodes = listOf("Node A", "Node B"))
        )
        val plan = CoreRepository.resolveSpeedTestPlan(groups)
        assertNotNull(plan)
        assertEquals("自动选择", plan!!.probeGroup)
        assertEquals("自动选择", plan.refreshUrlTestGroup)
        assertFalse(plan.autoSelectBest)
    }

    @Test
    fun oneClickSpeedTestAutoSelectsFastestWhenManualNodeSelected() {
        val groups = listOf(
            GroupInfo(name = "节点选择", type = "Selector", now = "Node A", nodes = listOf("自动选择", "Node A", "Node B")),
            GroupInfo(name = "自动选择", type = "URLTest", now = "Node A", nodes = listOf("Node A", "Node B"))
        )
        val plan = CoreRepository.resolveSpeedTestPlan(groups)
        assertNotNull(plan)
        assertEquals("节点选择", plan!!.probeGroup)
        assertNull(plan.refreshUrlTestGroup)
        assertTrue(plan.autoSelectBest)
    }

    @Test
    fun oneClickSpeedTestSupportsTopLevelUrlTestOnlyConfig() {
        val groups = listOf(
            GroupInfo(name = "自动选择", type = "URLTest", now = "Node A", nodes = listOf("Node A", "Node B"))
        )
        val plan = CoreRepository.resolveSpeedTestPlan(groups)
        assertNotNull(plan)
        assertEquals("自动选择", plan!!.probeGroup)
        assertEquals("自动选择", plan.refreshUrlTestGroup)
        assertFalse(plan.autoSelectBest)
    }

    @Test
    fun persistedLogLineParsesMihomoLogfmtAndPlainLines() {
        val logfmt = """time="2026-12-26T10:15:32+08:00" level=error msg="[preflight] port 7890 (com.follow.clash) occupied""""
        assertEquals(
            "10:15:32|error|[preflight] port 7890 (com.follow.clash) occupied",
            CoreRepository.parsePersistedLogLine(logfmt)
        )
        val simple = """level=warning msg="Mihomo shutting down""""
        assertEquals(
            "--:--:--|warning|Mihomo shutting down",
            CoreRepository.parsePersistedLogLine(simple)
        )
        assertEquals(
            "--:--:--|info|plain diagnostic output",
            CoreRepository.parsePersistedLogLine("plain diagnostic output")
        )
    }
}
