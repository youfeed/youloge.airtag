package com.youloge.airtag.location

import org.junit.Assert.assertEquals
import org.junit.Test

class PointFilterTest {
    private fun sample(
        lat: Double = 0.0,
        lng: Double = 0.0,
        accuracy: Float = 10f,
        time: Long = 1_000L,
    ) = PointSample(
        lat = lat,
        lng = lng,
        accuracy = accuracy,
        located = time,
        source = "gps",
    )

    @Test
    fun `accuracy greater than 100 meters is discarded even with long interval`() {
        val result = PointFilter.evaluate(
            sample(accuracy = 100.01f, time = 1_000_000L),
            LastPoint(0.0, 0.0, 0L),
        )
        assertEquals(FilterResult.REJECT_ACCURACY, result)
    }

    @Test
    fun `accuracy exactly 100 meters is kept`() {
        assertEquals(FilterResult.ACCEPT, PointFilter.evaluate(sample(accuracy = 100f), null))
    }

    @Test
    fun `first valid point is always kept`() {
        assertEquals(FilterResult.ACCEPT, PointFilter.evaluate(sample(), null))
    }

    @Test
    fun `close point within 90 seconds is discarded`() {
        val result = PointFilter.evaluate(
            sample(lng = 0.00017, time = 89_999L),
            LastPoint(0.0, 0.0, 0L),
        )
        assertEquals(FilterResult.REJECT_DUPLICATE, result)
    }

    @Test
    fun `point 20 meters away is kept`() {
        val result = PointFilter.evaluate(
            sample(lng = 0.0002, time = 1_000L),
            LastPoint(0.0, 0.0, 0L),
        )
        assertEquals(FilterResult.ACCEPT, result)
    }

    @Test
    fun `close point after 90 seconds is force-kept`() {
        val result = PointFilter.evaluate(
            sample(lng = 0.00001, time = 90_000L),
            LastPoint(0.0, 0.0, 0L),
        )
        assertEquals(FilterResult.ACCEPT, result)
    }

    @Test
    fun `distance calculation is symmetric`() {
        val forward = PointFilter.distanceMeters(39.9042, 116.4074, 31.2304, 121.4737)
        val backward = PointFilter.distanceMeters(31.2304, 121.4737, 39.9042, 116.4074)
        assertEquals(forward, backward, 0.001)
    }
}
