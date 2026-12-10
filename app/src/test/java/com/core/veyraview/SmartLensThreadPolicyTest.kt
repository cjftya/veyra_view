package com.core.veyraview

import android.os.PowerManager
import com.core.veyraview.ui.viewer.SmartLensResources
import com.core.veyraview.ui.viewer.selectSmartLensIntraOpThreads
import com.core.veyraview.ui.viewer.smartLensThreadCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class SmartLensThreadPolicyTest {
    private val mib = 1024L * 1024
    private val normal = SmartLensResources(false, false, 768 * mib, 256 * mib, PowerManager.THERMAL_STATUS_NONE)

    @Test
    fun fastUsesOneThreadByDefault() {
        for (processors in listOf(-1, 0, 1, 2, 4, 6, 8)) {
            assertEquals(1, selectSmartLensIntraOpThreads(processors, normal))
        }
    }

    @Test
    fun benchmarkOnlyUsesSupportedCountsWithinAvailableProcessors() {
        for (processors in smartLensThreadCandidates) {
            for (requested in smartLensThreadCandidates) {
                val expected = if (requested <= processors) requested else 1
                assertEquals(expected, selectSmartLensIntraOpThreads(processors, normal, requested))
            }
        }
        for (invalid in listOf(-1, 0, 3, 5, 8)) {
            assertEquals(1, selectSmartLensIntraOpThreads(8, normal, invalid))
        }
        assertEquals(1, selectSmartLensIntraOpThreads(0, normal, 2))
    }

    @Test
    fun idleSessionsRequireFiveHundredTwelveMibAndLightThermalStatus() {
        assertTrue(normal.allowsIdleSession)
        assertTrue(normal.copy(thermalStatus = PowerManager.THERMAL_STATUS_LIGHT).allowsIdleSession)
        assertFalse(normal.copy(availableBytes = normal.availableBytes - 1).allowsIdleSession)
        assertFalse(normal.copy(thermalStatus = PowerManager.THERMAL_STATUS_MODERATE).allowsIdleSession)
        assertFalse(normal.copy(lowMemory = true).allowsIdleSession)
    }

    @Test
    fun memoryAndThermalWarningsRestrictThreadsWithoutChangingHardLimits() {
        for (benchmark in listOf(null, 4)) {
            fun select(resources: SmartLensResources) =
                selectSmartLensIntraOpThreads(8, resources, benchmark)

            val expected = benchmark ?: 1
            assertEquals(expected, select(normal))
            assertEquals(expected, select(normal.copy(thermalStatus = PowerManager.THERMAL_STATUS_LIGHT)))
            assertEquals(1, select(normal.copy(availableBytes = normal.availableBytes - 1)))
            assertEquals(1, select(normal.copy(availableBytes = normal.thresholdBytes + 256 * mib)))
            assertEquals(1, select(normal.copy(thermalStatus = PowerManager.THERMAL_STATUS_MODERATE)))
            assertNull(select(normal.copy(availableBytes = normal.thresholdBytes + 256 * mib - 1)))
            assertNull(select(normal.copy(thermalStatus = PowerManager.THERMAL_STATUS_SEVERE)))
            assertNull(select(normal.copy(lowRam = true)))
            assertNull(select(normal.copy(lowMemory = true)))
        }
    }
}
