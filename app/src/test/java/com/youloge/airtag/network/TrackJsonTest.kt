package com.youloge.airtag.network

import com.youloge.airtag.data.LocationPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class TrackJsonTest {
    private val point = LocationPoint(
        id = 7,
        lat = 39.9,
        lng = 116.4,
        alt = 50.0,
        speed = 1.5f,
        accuracy = 12f,
        located = 123L,
        source = "network",
        uploaded = 1,
    )

    @Test
    fun `encode wraps points with request id`() {
        val json = TrackJson.encode("req-1", listOf(point))
        assertTrue(json.startsWith("{\"id\":\"req-1\",\"points\":["))
        assertTrue(json.endsWith("]}"))
        assertTrue(json.contains("\"lat\":39.9"))
        assertTrue(json.contains("\"lng\":116.4"))
        assertTrue(json.contains("\"accuracy\":12.0"))
        val expected = LocalDateTime.ofInstant(Instant.ofEpochMilli(123L), ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT))
        assertTrue(json.contains("\"located\":\"$expected\""))
        assertTrue(json.contains("\"source\":\"network\""))
        assertFalse(json.contains("\"uploaded\""))
        assertFalse(json.contains("\"id\":7"))
    }

    @Test
    fun `encode writes null for absent optional fields`() {
        val json = TrackJson.encode("req-1", listOf(point.copy(alt = null, speed = null)))
        assertTrue(json.contains("\"alt\":null"))
        assertTrue(json.contains("\"speed\":null"))
    }

    @Test
    fun `encode escapes source string`() {
        val json = TrackJson.encode("req-1", listOf(point.copy(source = "a\"b\\c")))
        assertTrue(json.contains("a\\\"b\\\\c"))
    }

    @Test
    fun `located is formatted as yyyy-MM-dd HH-mm-ss`() {
        val json = TrackJson.encode("req-1", listOf(point.copy(located = 1_765_500_000_000L)))
        val match = Regex("\"located\":\"([^\"]+)\"").find(json)
            ?: throw AssertionError("located 字段缺失")
        assertTrue(
            match.groupValues[1].matches(
                Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"),
            ),
        )
    }

    @Test
    fun `response ok follows id error result convention`() {
        assertTrue(TrackJson.responseOk(""))
        assertTrue(TrackJson.responseOk("{\"id\":1,\"result\":{\"count\":50}}"))
        assertTrue(TrackJson.responseOk("{\"id\":1,\"error\":null,\"result\":[]}"))
        assertFalse(TrackJson.responseOk("{\"id\":1,\"error\":\"invalid key\"}"))
        assertFalse(TrackJson.responseOk("{\"id\":1,\"error\":{\"code\":500},\"result\":null}"))
        assertFalse(TrackJson.responseOk("{\"id\":1}"))
        assertFalse(TrackJson.responseOk("not json"))
        assertFalse(TrackJson.responseOk("{\"code\":0,\"msg\":\"ok\"}"))
    }

    @Test
    fun `nested error key and escaped quotes do not fool top level parsing`() {
        assertTrue(TrackJson.responseOk("{\"id\":\"a\\\"b\",\"result\":{\"note\":\"error\"}}"))
        assertTrue(TrackJson.responseOk("{\"result\":\"contains error word\"}"))
        assertFalse(TrackJson.responseOk("{\"error\":{\"message\":\"result\"},\"result\":null}"))
    }

    @Test
    fun `response id is extracted for display only`() {
        assertEquals("req-1", TrackJson.responseId("{\"id\":\"req-1\",\"result\":{}}"))
        assertEquals("", TrackJson.responseId("{\"result\":{}}"))
        assertEquals("", TrackJson.responseId("not json"))
    }
}
