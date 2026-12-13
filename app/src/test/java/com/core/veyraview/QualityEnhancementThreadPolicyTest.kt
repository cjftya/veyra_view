package com.core.veyraview

import android.os.PowerManager
import com.core.veyraview.ui.viewer.QualityEnhancementResources
import com.core.veyraview.ui.viewer.selectQualityEnhancementIntraOpThreads
import com.core.veyraview.ui.viewer.qualityEnhancementThreadCandidates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class QualityEnhancementThreadPolicyTest {
    private val mib = 1024L * 1024
    private val normal = QualityEnhancementResources(false, false, 768 * mib, 256 * mib, PowerManager.THERMAL_STATUS_NONE)

    @Test
    fun fastUsesOneThreadByDefault() {
        for (processors in listOf(-1, 0, 1, 2, 4, 6, 8)) {
            assertEquals(1, selectQualityEnhancementIntraOpThreads(processors, normal))
        }
    }

    @Test
    fun benchmarkOnlyUsesSupportedCountsWithinAvailableProcessors() {
        for (processors in qualityEnhancementThreadCandidates) {
            for (requested in qualityEnhancementThreadCandidates) {
                val expected = if (requested <= processors) requested else 1
                assertEquals(expected, selectQualityEnhancementIntraOpThreads(processors, normal, requested))
            }
        }
        for (invalid in listOf(-1, 0, 3, 5, 8)) {
            assertEquals(1, selectQualityEnhancementIntraOpThreads(8, normal, invalid))
        }
        assertEquals(1, selectQualityEnhancementIntraOpThreads(0, normal, 2))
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
            fun select(resources: QualityEnhancementResources) =
                selectQualityEnhancementIntraOpThreads(8, resources, benchmark)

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
