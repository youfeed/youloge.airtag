package com.youloge.airtag.network

import com.youloge.airtag.data.LocationPoint
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 上报载荷编解码。手动拼接避免依赖 org.json 的 Android stub，便于 JVM 单测。
 * 明文 JSON 对象 {id, points}；points 内只放业务字段，不含本地 id 和 uploaded 标记。
 * located 按设备本地时区输出 Y-m-d H:i:s 字符串，库内仍保留毫秒时间戳。
 */
object TrackJson {
    private val TIME_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    fun encode(id: String, points: List<LocationPoint>): String = buildString {
        append("{\"id\":\"").append(escape(id)).append("\",\"points\":[")
        points.forEachIndexed { index, point ->
            if (index > 0) append(',')
            append("{\"lat\":").append(point.lat)
            append(",\"lng\":").append(point.lng)
            append(",\"alt\":").append(point.alt?.toString() ?: "null")
            append(",\"speed\":").append(point.speed?.toString() ?: "null")
            append(",\"accuracy\":").append(point.accuracy)
            append(",\"located\":\"").append(formatLocated(point.located)).append("\"")
            append(",\"source\":\"").append(escape(point.source)).append("\"")
            append('}')
        }
        append("]}")
    }

    /**
     * 服务端返回 {id, error|result}：
     * error 存在且非 null/空 → 失败；result 存在且非 null → 成功。
     * 空 body 的 2xx 仍按成功处理。
     */
    fun responseOk(body: String): Boolean {
        if (body.isBlank()) return true
        val error = rawField(body, "error")
        if (error != null && error != "null" && error != "\"\"" && error != "0") return false
        val result = rawField(body, "result")
        return result != null && result != "null"
    }

    /** 提取服务端原路返回的 id，仅用于界面展示，不参与成功判断。 */
    fun responseId(body: String): String =
        rawField(body, "id")?.removeSurrounding("\"") ?: ""

    /**
     * 手写扫描顶层字段，不依赖正则：Android 的 ICU 正则与 JVM 行为不一致，
     * 之前用的正则在真机上抛了 PatternSyntaxException 并导致后台线程崩溃。
     */
    private fun rawField(body: String, name: String): String? {
        val target = "\"$name\""
        var depth = 0
        var i = 0
        while (i < body.length) {
            when (body[i]) {
                '"' -> {
                    val end = stringEnd(body, i) ?: return null
                    if (depth == 1 && body.substring(i, end + 1) == target) {
                        var p = end + 1
                        while (p < body.length && body[p].isWhitespace()) p++
                        if (p < body.length && body[p] == ':') {
                            p++
                            while (p < body.length && body[p].isWhitespace()) p++
                            return readValue(body, p)?.trim()
                        }
                    }
                    i = end + 1
                }

                '{', '[' -> {
                    depth++
                    i++
                }

                '}', ']' -> {
                    depth--
                    i++
                }

                else -> i++
            }
        }
        return null
    }

    private fun stringEnd(body: String, start: Int): Int? {
        var i = start + 1
        var escaped = false
        while (i < body.length) {
            val c = body[i]
            if (escaped) escaped = false
            else if (c == '\\') escaped = true
            else if (c == '"') return i
            i++
        }
        return null
    }

    private fun readValue(body: String, start: Int): String? {
        if (start >= body.length) return null
        return when (body[start]) {
            '"' -> {
                val end = stringEnd(body, start) ?: return null
                body.substring(start, end + 1)
            }

            '{' -> balanced(body, start, '{', '}')
            '[' -> balanced(body, start, '[', ']')

            else -> {
                var i = start
                while (i < body.length && body[i] != ',' && body[i] != '}' &&
                    body[i] != ']' && !body[i].isWhitespace()
                ) i++
                body.substring(start, i)
            }
        }
    }

    private fun balanced(body: String, start: Int, open: Char, close: Char): String? {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until body.length) {
            val c = body[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return body.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun formatLocated(timestampMs: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(timestampMs), ZoneId.systemDefault())
            .format(TIME_FORMATTER)

    private fun escape(value: String): String = buildString {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch < ' ') {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
        }
    }
}
