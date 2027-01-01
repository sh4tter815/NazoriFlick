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
 * ↩（直前セグメント取り消し）用の履歴と、◀▶用のカーソル位置を持つ。
 */
class ComposingManager {
    var segments by mutableStateOf<List<Segment>>(emptyList())
        private set

    /** カーソル位置（文字数）。null は末尾。 */
    var cursor by mutableStateOf<Int?>(null)
        private set

    private val history = mutableListOf<List<Segment>>()

    val text: String get() = segments.joinToString("") { it.text }

    val cursorPos: Int get() = (cursor ?: text.length).coerceIn(0, text.length)

    val lastAlternatives: List<String>
        get() = segments.lastOrNull()?.alternatives ?: emptyList()

    private fun snapshot() {
        history.add(segments)
        if (history.size > 50) history.removeAt(0)
    }

    fun appendSegment(text: String, alternatives: List<String> = listOf(text)) {
        if (text.isEmpty()) return
        snapshot()
        val alts = (listOf(text) + alternatives).distinct()
        val pos = cursorPos
        if (pos >= this.text.length) {
            segments = segments + Segment(text, alts)
            cursor = null
        } else {
            val before = this.text.substring(0, pos)
            val after = this.text.substring(pos)
            segments = listOfNotNull(
                if (before.isNotEmpty()) Segment(before, listOf(before)) else null,
                Segment(text, alts),
                if (after.isNotEmpty()) Segment(after, listOf(after)) else null,
            )
            cursor = pos + text.length
        }
    }

    /**
     * 直前セグメントを候補で置換して確定する（文章入力）。
     * 確定後は候補バーを空にし、そのまま次の単語をなぞれる状態にする。
     * 候補を選ばず次のストロークを始めても、セグメントは積み上がる。
     */
    fun replaceLastSegment(reading: String) {
        val last = segments.lastOrNull() ?: return
        snapshot()
        segments = segments.dropLast(1) + Segment(reading, emptyList())
        cursor = null
    }

    /** 直前セグメントのテキストと候補を更新する（GODANタップの単語バッファ用）。 */
    fun updateLastSegment(text: String, alternatives: List<String>) {
        if (segments.isEmpty() || text.isEmpty()) return
        val alts = (listOf(text) + alternatives).distinct()
        segments = segments.dropLast(1) + Segment(text, alts)
        cursor = null
    }

    /**
     * 区切りキー: 直前セグメントを最有力候補のまま確定する（文字は出さない）。
     * 候補バーを空にして次の単語の入力を開始できる状態にする。
     */
    fun confirmLastSegment() {
        val last = segments.lastOrNull() ?: return
        if (last.alternatives.isEmpty()) return
        snapshot()
        segments = segments.dropLast(1) + Segment(last.text, emptyList())
        cursor = null
    }

    /** カーソル直前1文字を削除する。 */
    fun backspace() {
        val pos = cursorPos
        if (pos == 0) return
        snapshot()
        val newText = text.removeRange(pos - 1, pos)
        segments = if (newText.isEmpty()) emptyList() else listOf(Segment(newText, listOf(newText)))
        cursor = if (pos - 1 >= newText.length) null else pos - 1
    }

    fun clear() {
        if (segments.isEmpty()) return
        snapshot()
        segments = emptyList()
        cursor = null
    }

    /** ↩: 直前の入力操作を取り消す。 */
    fun undo() {
        val prev = history.removeLastOrNull() ?: return
        segments = prev
        cursor = null
    }

    fun cursorLeft() {
        cursor = (cursorPos - 1).coerceAtLeast(0)
    }

    fun cursorRight() {
        val pos = cursorPos + 1
        cursor = if (pos >= text.length) null else pos
    }

    /** ゛小キー: 直前文字に濁点・半濁点・小書きを循環適用する。 */
    fun applyDakutenToLast() {
        val pos = cursorPos
        if (pos == 0) return
        snapshot()
        val lastChar = text.substring(pos - 1, pos)
        val newText = text.substring(0, pos - 1) +
            KanaLayout.applyDakuten(lastChar) + text.substring(pos)
        segments = listOf(Segment(newText, listOf(newText)))
        cursor = if (pos >= newText.length) null else pos
    }
}
