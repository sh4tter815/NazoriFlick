package com.example.nazoriflick.manager

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.nazoriflick.engine.KanaLayout

/** 入力単位（タップ/フリック1文字、またはなぞり1ストローク分）。 */
data class Segment(
    val text: String,
    val alternatives: List<String>,
)

/**
 * 確定テキストとセグメント列の管理だけをする。
 * 候補チップのタップで直前セグメントを置換できる。
 */
class ComposingManager {
    var segments by mutableStateOf<List<Segment>>(emptyList())
        private set

    val text: String get() = segments.joinToString("") { it.text }

    val lastAlternatives: List<String>
        get() = segments.lastOrNull()?.alternatives ?: emptyList()

    fun appendSegment(text: String, alternatives: List<String> = listOf(text)) {
        if (text.isEmpty()) return
        val alts = (listOf(text) + alternatives).distinct()
        segments = segments + Segment(text, alts)
    }

    /** 直前セグメントを候補で置換する。 */
    fun replaceLastSegment(reading: String) {
        val last = segments.lastOrNull() ?: return
        if (reading == last.text) return
        segments = segments.dropLast(1) + last.copy(text = reading)
    }

    /** 直前1文字を削除する。 */
    fun backspace() {
        val last = segments.lastOrNull() ?: return
        val trimmed = last.text.dropLast(1)
        segments = if (trimmed.isEmpty()) {
            segments.dropLast(1)
        } else {
            segments.dropLast(1) + Segment(trimmed, listOf(trimmed))
        }
    }

    fun clear() {
        segments = emptyList()
    }

    /** ゛小キー: 直前文字に濁点・半濁点・小書きを循環適用する。 */
    fun applyDakutenToLast() {
        val last = segments.lastOrNull() ?: return
        if (last.text.isEmpty()) return
        val lastChar = last.text.takeLast(1)
        val replaced = last.text.dropLast(1) + KanaLayout.applyDakuten(lastChar)
        segments = segments.dropLast(1) + Segment(replaced, listOf(replaced))
    }
}
