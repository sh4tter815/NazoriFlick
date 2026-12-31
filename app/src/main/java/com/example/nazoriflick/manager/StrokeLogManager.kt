package com.example.nazoriflick.manager

import com.example.nazoriflick.engine.StrokePoint
import java.io.File

/** 1ストローク分のログ。軌跡再生・閾値調整用。 */
data class StrokeLogEntry(
    val timestampMs: Long,
    val type: String, // glide / flick
    val phrase: String?, // お題モード中ならお題
    val points: List<StrokePoint>,
    val debug: List<String>,
    val reading: String,
    val exactReading: String,
    val candidates: List<String>,
    val keyboardWidth: Float,
    val keyboardHeight: Float,
)

/**
 * 軌跡ログの保持とJSON書き出しだけをする。
 * アプリ内ファイル（filesDir/stroke-log.json）へ保存し、
 * 共有・コピー用にJSON文字列も返す。
 */
class StrokeLogManager(private val logDir: File?) {
    private val entries = mutableListOf<StrokeLogEntry>()

    val count: Int get() = entries.size

    fun add(entry: StrokeLogEntry) {
        entries.add(entry)
        saveToFile()
    }

    fun clear() {
        entries.clear()
        saveToFile()
    }

    private fun saveToFile() {
        val dir = logDir ?: return
        try {
            File(dir, "stroke-log.json").writeText(toJson())
        } catch (e: Exception) {
            // 保存失敗は試作では無視（共有・コピーはメモリから可能）
        }
    }

    fun toJson(): String {
        val sb = StringBuilder()
        sb.append("{\"app\":\"NazoriFlick\",\"version\":\"0.2\",\"entries\":[")
        entries.forEachIndexed { index, e ->
            if (index > 0) sb.append(",")
            sb.append("{")
            sb.append("\"timestampMs\":").append(e.timestampMs)
            sb.append(",\"type\":").append(jsonString(e.type))
            sb.append(",\"phrase\":").append(e.phrase?.let { jsonString(it) } ?: "null")
            sb.append(",\"keyboard\":{\"width\":").append(e.keyboardWidth)
                .append(",\"height\":").append(e.keyboardHeight).append("}")
            sb.append(",\"points\":[")
            e.points.forEachIndexed { i, p ->
                if (i > 0) sb.append(",")
                sb.append("[").append(p.x).append(",").append(p.y)
                    .append(",").append(p.t).append("]")
            }
            sb.append("]")
            sb.append(",\"debug\":[").append(e.debug.joinToString(",") { jsonString(it) }).append("]")
            sb.append(",\"reading\":").append(jsonString(e.reading))
            sb.append(",\"exactReading\":").append(jsonString(e.exactReading))
            sb.append(",\"candidates\":[")
                .append(e.candidates.joinToString(",") { jsonString(it) }).append("]")
            sb.append("}")
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun jsonString(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    sb.append(String.format("\\u%04x", c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append("\"")
        return sb.toString()
    }
}
