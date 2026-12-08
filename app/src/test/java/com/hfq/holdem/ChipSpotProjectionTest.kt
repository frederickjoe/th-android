package com.hfq.holdem

import com.hfq.holdem.ui.projectSideSpot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChipSpotProjectionTest {

    private val radius = 100f
    private val half = 0.15f
    private val eps = 0.01f

    @Test
    fun frontFacingSpotIsWidestAtTheCenter() {
        val span = projectSideSpot(radius, PI.toFloat() / 2f, half)!!
        val width = span.endInclusive - span.start
        // 正对观察者时没有额外透视压缩：宽度 = 2R·sin(half)。
        assertEquals(2f * radius * sin(half), width, eps)
        assertEquals(-width / 2f, span.start, eps)
        assertEquals(width / 2f, span.endInclusive, eps)
    }

    @Test
    fun projectedWidthUsesCosineEndpoints() {
        val angle = 0.8f
        val span = projectSideSpot(radius, angle, half)!!
        val expected = radius * (cos(angle - half) - cos(angle + half))
        assertEquals(expected, span.endInclusive - span.start, eps)
    }

    @Test
    fun spotNearSilhouetteIsASliver() {
        val span = projectSideSpot(radius, 0f, half)!!
        val expected = radius * (1f - cos(half))
        assertEquals(expected, span.endInclusive - span.start, eps)
        assertEquals(radius, span.endInclusive, eps)
    }

    @Test
    fun spotWrappingPastTwoPiProjectsNearZero() {
        val center = (2f * PI.toFloat()) - 0.05f
        val span = projectSideSpot(radius, center, half)!!
        val expected = radius * (1f - cos(0.10f))
        assertEquals(expected, span.endInclusive - span.start, eps)
        assertEquals(radius, span.endInclusive, eps)
    }

    @Test
    fun backFacingSpotIsNotVisible() {
        assertNull(projectSideSpot(radius, (3f * PI.toFloat()) / 2f, half))
    }

    @Test
    fun allVisibleSpotsStayInsideTheChipSilhouette() {
        val step = (2f * PI.toFloat()) / 8f
        for (phase in 0 until 8) {
            val span = projectSideSpot(radius, phase * step + half, half) ?: continue
            assertTrue(span.start >= -radius - eps)
            assertTrue(span.endInclusive <= radius + eps)
        }
    }
}
