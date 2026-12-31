package com.example.nazoriflick.controller

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.nazoriflick.engine.ArmEvent
import com.example.nazoriflick.engine.CandidateRanker
import com.example.nazoriflick.engine.FlickDirection
import com.example.nazoriflick.engine.GlideSegmenter
import com.example.nazoriflick.engine.KanaCandidate
import com.example.nazoriflick.engine.KanaLayout
import com.example.nazoriflick.engine.StrokePoint
import com.example.nazoriflick.engine.Vec
import com.example.nazoriflick.manager.ComposingManager
import kotlin.math.abs
import kotlin.math.hypot

/**
 * ポインタ操作の調停役。
 * - 指1本・短い動き: タップ/フリック
 * - 指1本・長い軌跡: なぞりストローク（GlideSegmenterへ）
 * - 指2本が重なる: 両手フリック（ロールオーバー、タッチダウン順に確定）
 * 判定ロジック自体は engine 側に置き、ここは振り分けと状態保持だけをする。
 */
class GestureController {
    val composing = ComposingManager()

    var trailPoints by mutableStateOf<List<StrokePoint>>(emptyList())
        private set
    var armDots by mutableStateOf<List<ArmEvent>>(emptyList())
        private set
    var liveCandidates by mutableStateOf<List<KanaCandidate>>(emptyList())
        private set
    var liveReading by mutableStateOf("")
        private set
    var debugText by mutableStateOf("なぞるか、フリックしてみて")
        private set
    var armedKeyIndex by mutableStateOf<Int?>(null)
        private set
    var modeText by mutableStateOf("待機中")
        private set

    private var keyboardWidth = 0f
    private var keyboardHeight = 0f

    private class PointerTrack(
        val id: Long,
        val seq: Int,
        val startCol: Int,
        val startRow: Int,
        val startPoint: StrokePoint,
    ) {
        val points = mutableListOf(startPoint)
        var pathLength = 0f
        var flickMode = false
        var isGlide = false
    }

    private val tracks = mutableMapOf<Long, PointerTrack>()
    private var nextSeq = 0
    private var nextFlushSeq = 0
    private val pending = mutableMapOf<Int, () -> Unit>()

    fun setKeyboardSize(width: Float, height: Float) {
        keyboardWidth = width
        keyboardHeight = height
    }

    private val colWidth: Float get() = if (keyboardWidth > 0) keyboardWidth / 4f else 1f
    private val rowHeight: Float get() = if (keyboardHeight > 0) keyboardHeight / 4f else 1f
    private val pitch: Float get() = (colWidth + rowHeight) / 2f

    private fun centers(): List<Vec> = KanaLayout.keys.map { key ->
        Vec((key.col + 0.5f) * colWidth, (key.row + 0.5f) * rowHeight)
    }

    private fun colOf(x: Float): Int = (x / colWidth).toInt().coerceIn(0, 3)
    private fun rowOf(y: Float): Int = (y / rowHeight).toInt().coerceIn(0, 3)

    fun onPointerDown(id: Long, x: Float, y: Float, t: Long) {
        // なぞり中に2本目が触れたら、ストロークを確定して両手フリックへ移行する
        val existing = tracks.values.firstOrNull()
        if (existing != null && existing.isGlide) {
            tracks.remove(existing.id)
            complete(existing.seq) { commitGlide(existing) }
        }
        val track = PointerTrack(id, nextSeq++, colOf(x), rowOf(y), StrokePoint(x, y, t))
        tracks[id] = track
        if (tracks.size >= 2) {
            tracks.values.forEach { it.flickMode = true }
            modeText = "両手フリック"
            liveCandidates = emptyList()
            liveReading = ""
        } else {
            modeText = "片手（フリック/なぞり判定中）"
            trailPoints = listOf(track.startPoint)
            armDots = emptyList()
        }
        armedKeyIndex = KanaLayout.keyAt(track.startCol, track.startRow)?.index
    }

    fun onPointerMove(id: Long, x: Float, y: Float, t: Long) {
        val track = tracks[id] ?: return
        val point = StrokePoint(x, y, t)
        val last = track.points.lastOrNull()
        if (last != null) {
            val d = point.distanceTo(last)
            if (d < 2f) return
            track.pathLength += d
        }
        track.points.add(point)
        if (tracks.size == 1) {
            trailPoints = track.points.toList()
            if (!track.flickMode && track.pathLength > pitch * 1.1f) {
                track.isGlide = true
                modeText = "片手なぞり"
                updateLiveGlide(track)
            }
        }
    }

    fun onPointerUp(id: Long, x: Float, y: Float, t: Long) {
        val track = tracks.remove(id) ?: return
        track.points.add(StrokePoint(x, y, t))
        armedKeyIndex = null
        when {
            track.startCol == 3 -> complete(track.seq) { doFunctionKey(track.startRow) }
            track.isGlide -> complete(track.seq) { commitGlide(track) }
            else -> complete(track.seq) { commitFlick(track) }
        }
        if (tracks.isEmpty()) {
            modeText = "待機中"
            liveCandidates = emptyList()
            liveReading = ""
        }
    }

    /** タッチダウン順に確定を流す（両手ロールオーバー）。 */
    private fun complete(seq: Int, action: () -> Unit) {
        pending[seq] = action
        while (true) {
            val next = pending.remove(nextFlushSeq) ?: break
            next()
            nextFlushSeq++
        }
    }

    private fun updateLiveGlide(track: PointerTrack) {
        val result = GlideSegmenter(centers(), pitch).segment(track.points)
        liveCandidates = CandidateRanker.rank(result.evidence)
        liveReading = liveCandidates.firstOrNull()?.reading ?: result.reading
        armDots = result.armEvents
        armedKeyIndex = result.armEvents.lastOrNull()?.keyIndex
        debugText = result.debug.takeLast(6).joinToString(" / ")
    }

    private fun commitGlide(track: PointerTrack) {
        val result = GlideSegmenter(centers(), pitch).segment(track.points)
        val candidates = CandidateRanker.rank(result.evidence)
        armDots = result.armEvents
        trailPoints = track.points.toList()
        if (candidates.isNotEmpty()) {
            composing.appendSegment(
                candidates.first().reading,
                candidates.map { it.reading },
            )
        }
        debugText = "なぞり: " + result.debug.joinToString(" / ")
    }

    private fun commitFlick(track: PointerTrack) {
        val key = KanaLayout.keyAt(track.startCol, track.startRow) ?: return
        if (key.isDakutenKey) {
            composing.applyDakutenToLast()
            debugText = "゛小適用"
            return
        }
        val end = track.points.last()
        val dx = end.x - track.startPoint.x
        val dy = end.y - track.startPoint.y
        val dist = hypot(dx, dy)
        val direction = if (dist < pitch * 0.28f) {
            FlickDirection.CENTER
        } else if (abs(dx) > abs(dy)) {
            if (dx < 0) FlickDirection.LEFT else FlickDirection.RIGHT
        } else {
            if (dy < 0) FlickDirection.UP else FlickDirection.DOWN
        }
        val kana = key.kana(direction) ?: key.center ?: return
        val alternatives = listOfNotNull(kana, KanaLayout.dakutenVariant(kana))
        composing.appendSegment(kana, alternatives)
        debugText = "フリック: ${key.label}→$kana"
    }

    private fun doFunctionKey(row: Int) {
        when (row) {
            0 -> { composing.backspace(); debugText = "削除" }
            1 -> { composing.appendSegment(" "); debugText = "空白" }
            2 -> { composing.appendSegment("\n"); debugText = "改行" }
            3 -> { composing.clear(); debugText = "クリア" }
        }
    }

    /** 候補チップのタップ。なぞり中（ライブ候補）は確定前なので無視する。 */
    fun onCandidateTap(reading: String) {
        if (liveCandidates.isNotEmpty()) return
        composing.replaceLastSegment(reading)
        debugText = "候補置換: $reading"
    }
}
