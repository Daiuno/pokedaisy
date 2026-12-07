package com.pokedaisy.app.companion.ui

import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class MoveCellMeasurePolicyTest {

    private class FakePlaceable(width: Int, height: Int) : Placeable() {
        init {
            measuredSize = IntSize(width, height)
        }

        override fun get(alignmentLine: AlignmentLine): Int = AlignmentLine.Unspecified
        override fun placeAt(position: IntOffset, zIndex: Float, layerBlock: (GraphicsLayerScope.() -> Unit)?) = Unit
    }

    private class FakeMeasurable(
        private val minW: Int,
        private val maxW: Int,
        private val minH: Int,
        private val maxH: Int,
        private val measuredW: Int = maxW,
        private val measuredH: Int = minH,
    ) : Measurable {
        var measureCount = 0
        override val parentData: Any? = null
        override fun minIntrinsicWidth(height: Int): Int = minW
        override fun maxIntrinsicWidth(height: Int): Int = maxW
        override fun minIntrinsicHeight(width: Int): Int = minH
        override fun maxIntrinsicHeight(width: Int): Int = maxH
        override fun measure(constraints: Constraints): Placeable {
            measureCount++
            return FakePlaceable(
                measuredW.coerceIn(constraints.minWidth, constraints.maxWidth),
                measuredH.coerceIn(constraints.minHeight, constraints.maxHeight),
            )
        }
    }

    private fun scope(density: Float = 1f): MeasureScope = object : MeasureScope {
        override val density: Float = density
        override val fontScale: Float = 1f
        override val layoutDirection: LayoutDirection = LayoutDirection.Ltr
    }

    @Test
    fun intrinsicsDelegateToTwoLineChildWithoutThrowing() {
        val twoLine = FakeMeasurable(minW = 80, maxW = 140, minH = 44, maxH = 48)
        val oneLine = FakeMeasurable(minW = 60, maxW = 160, minH = 22, maxH = 24)
        val policy = moveCellMeasurePolicy(u = 2.dp)
        val measurables = listOf(twoLine, oneLine)

        with(policy) {
            with(scope()) {
                assertEquals(80, minIntrinsicWidth(measurables, 100))
                assertEquals(140, maxIntrinsicWidth(measurables, 100))
                assertEquals(44, minIntrinsicHeight(measurables, 200))
                assertEquals(48, maxIntrinsicHeight(measurables, 200))
            }
        }
    }

    @Test
    fun measuresTwoLineChildWhenHeightIsUnboundedOrFitsWithSnugness() {
        val twoLine = FakeMeasurable(minW = 80, maxW = 140, minH = 44, maxH = 48)
        val oneLine = FakeMeasurable(minW = 60, maxW = 160, minH = 22, maxH = 24)
        val policy = moveCellMeasurePolicy(u = 2.dp) // 6u = 12px at density 1
        val measurables = listOf(twoLine, oneLine)

        with(policy) {
            with(scope(density = 1f)) {
                val unbounded = measure(measurables, Constraints(maxWidth = 200, maxHeight = Constraints.Infinity))
                assertEquals(44, unbounded.height)
                assertEquals(1, twoLine.measureCount)
                assertEquals(0, oneLine.measureCount)

                // Exact snug boundary: natural (44) - 6u (12) = 32 <= maxHeight (32) -> still two-line
                val snug = measure(measurables, Constraints(maxWidth = 200, maxHeight = 32))
                assertEquals(32, snug.height)
                assertEquals(2, twoLine.measureCount)
                assertEquals(0, oneLine.measureCount)
            }
        }
    }

    @Test
    fun fallsBackToOneLineChildWhenBoundedHeightIsTooShort() {
        val twoLine = FakeMeasurable(minW = 80, maxW = 140, minH = 44, maxH = 48)
        val oneLine = FakeMeasurable(minW = 60, maxW = 160, minH = 22, maxH = 24)
        val policy = moveCellMeasurePolicy(u = 2.dp) // 6u = 12px at density 1
        val measurables = listOf(twoLine, oneLine)

        with(policy) {
            with(scope(density = 1f)) {
                // natural (44) - 6u (12) = 32 > maxHeight (31) -> falls back to one-line
                val short = measure(measurables, Constraints(maxWidth = 200, maxHeight = 31))
                assertEquals(22, short.height)
                assertEquals(0, twoLine.measureCount)
                assertEquals(1, oneLine.measureCount)
            }
        }
    }
}
