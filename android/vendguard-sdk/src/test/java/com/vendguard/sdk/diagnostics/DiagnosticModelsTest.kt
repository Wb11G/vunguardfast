package com.vendguard.sdk.diagnostics

import org.junit.Assert.*
import org.junit.Test

class DiagnosticModelsTest {
    @Test
    fun coverageCountsOnlyNewCells() {
        val grid = TouchCoverage(2, 2)
        grid.mark(5f, 5f, 100f, 100f)
        grid.mark(10f, 10f, 100f, 100f)
        assertEquals(1, grid.count)
        assertFalse(grid.complete)
        grid.mark(99f, 1f, 100f, 100f)
        grid.mark(1f, 99f, 100f, 100f)
        grid.mark(99f, 99f, 100f, 100f)
        assertTrue(grid.complete)
        assertTrue(grid.isMarked(1, 1))
    }

    @Test
    fun coverageIgnoresCoordinatesOutsideView() {
        val grid = TouchCoverage(6, 10)
        grid.mark(Float.NaN, 0f, 100f, 200f)
        grid.mark(-1f, 5f, 100f, 200f)
        grid.mark(100f, 5f, 100f, 200f)
        grid.mark(5f, 200f, 100f, 200f)
        grid.mark(0f, 0f, 0f, 0f)
        assertEquals(0, grid.count)
    }

    @Test
    fun signalsRequireActualChanges() {
        assertFalse(DiagnosticSignals.lightChanged(40f, 42f))
        assertTrue(DiagnosticSignals.lightChanged(10f, 50f))
        assertFalse(DiagnosticSignals.motionChanged(floatArrayOf(9f, 0f, 0f)))
        assertTrue(DiagnosticSignals.motionChanged(floatArrayOf(9f, 10f, 0f)))
        assertFalse(DiagnosticSignals.rotationChanged(floatArrayOf(.1f, .2f, .3f)))
        assertTrue(DiagnosticSignals.rotationChanged(floatArrayOf(.1f, .9f, .3f)))
    }

    @Test
    fun batteryMeasurementNeverInventsDrainFromInvalidReadings() {
        assertEquals(3, DiagnosticSignals.batteryDrop(80, 77))
        assertEquals(0, DiagnosticSignals.batteryDrop(80, 80))
        assertNull(DiagnosticSignals.batteryDrop(80, 81))
        assertNull(DiagnosticSignals.batteryDrop(-1, 70))
    }
}
