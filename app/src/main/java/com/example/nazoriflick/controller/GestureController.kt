package com.example.nazoriflick.controller

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.nazoriflick.engine.ArmEvent
import com.example.nazoriflick.engine.CandidateRanker
import com.example.nazoriflick.engine.FlickDirection
import com.example.nazoriflick.engine.GlideSegmenter
import com.example.nazoriflick.engine.GodanLayout
import com.example.nazoriflick.engine.GodanSegmenter
import com.example.nazoriflick.engine.KanaCandidate
import com.example.nazoriflick.engine.KanaLayout
import com.example.nazoriflick.engine.ReadingDictionary
import com.example.nazoriflick.engine.WordList
import com.example.nazoriflick.engine.SegmenterParams
import com.example.nazoriflick.engine.StrokePoint
import com.example.nazoriflick.engine.Vec
import com.example.nazoriflick.manager.AiGlideManager
import com.example.nazoriflick.manager.ComposingManager
import com.example.nazoriflick.manager.StrokeLogEntry
import com.example.nazoriflick.manager.StrokeLogManager
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/**
 * ポインタ操作の調停役。
 * - 指1本・短い動き: タップ/フリック
 * - 指1本・長い軌跡: なぞりストローク（GlideSegmenterへ）
 * - 指2本が重なる: 両手フリック（ロールオーバー、タッチダウン順に確定）
 * 判定ロジック自体は engine 側に置き、ここは振り分けと状態保持だけをする。
 */
class GestureController(logDir: File? = null) {
    val composing = ComposingManager()
    val testMode = TestModeController()
    val strokeLog = StrokeLogManager(logDir)

    /** 調整可能パラメータ（スライダーから変更、即時反映）。 */
    var params by mutableStateOf(SegmenterParams())
        private set
    var showSettings by mutableStateOf(false)
        private set
    /** AI解析（ONNXモデル）を使うか。デフォルトOFF＝ルールベース（ユーザー決定）。 */
    var useAi by mutableStateOf(false)
        private set
    /**
     * 区切りキー（旧゛小キー）の役割。true=単語区切り（SKKのシフト的役割、
     * デフォルト）、false=従来の濁点・半濁点・小文字変換。
     */
    var dakutenKeyAsSeparator by mutableStateOf(true)
        private set
    /** GODANなぞりモードか。false=従来テンキー。 */
    var godanMode by mutableStateOf(false)
        private set
    /** GODANで武装中のキーindex（表示用）。 */
    var armedGodanIndex by mutableStateOf<Int?>(null)
        private set
    /** GODANタップ入力のローマ字バッファ（単語単位で候補を出す）。 */
    private var godanTapLetters = mutableListOf<Char>()
    var logCount by mutableStateOf(0)
        private set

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
        var maxDisp = 0f
        var flickMode = false
        var isGlide = false
        /** 区切りで確定済みの点列の次位置（現在の単語の開始index）。 */
        var segmentStartIndex = 0
        var insideSeparator = false
    }

    private var lastLiveUpdateMs = 0L

    private val tracks = mutableMapOf<Long, PointerTrack>()
    private var nextSeq = 0
    private var nextFlushSeq = 0
    private val pending = mutableMapOf<Int, () -> Unit>()

    fun setKeyboardSize(width: Float, height: Float) {
        keyboardWidth = width
        keyboardHeight = height
    }

    // 5列レイアウト: 左列=機能、中央3列=仮名/GODAN、右列=機能
    // テンキーは4段、GODANは5段。
    private val rowCount: Int get() = if (godanMode) 5 else 4
    private val colWidth: Float get() = if (keyboardWidth > 0) keyboardWidth / 5f else 1f
    private val rowHeight: Float get() = if (keyboardHeight > 0) keyboardHeight / rowCount else 1f
    private val pitch: Float get() = (colWidth + rowHeight) / 2f

    private fun centers(): List<Vec> = KanaLayout.keys.map { key ->
        // 仮名キーは左の機能列の分だけ1列右にずれる
        Vec((key.col + 1.5f) * colWidth, (key.row + 0.5f) * rowHeight)
    }

    private fun godanCenters(): List<Vec> = GodanLayout.keys.map { key ->
        Vec((key.col + 1.5f) * colWidth, (key.row + 0.5f) * rowHeight)
    }

    /** 区切キーの格子位置（列,行）。テンキー=区切(1,3)、GODAN=右下(3,4)。 */
    private fun separatorCell(): Pair<Int, Int> = if (godanMode) 3 to 4 else 1 to 3

    private fun colOf(x: Float): Int = (x / colWidth).toInt().coerceIn(0, 4)
    private fun rowOf(y: Float): Int = (y / rowHeight).toInt().coerceIn(0, rowCount - 1)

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
        armedKeyIndex = if (!godanMode && track.startCol in 1..3) {
            KanaLayout.keyAt(track.startCol - 1, track.startRow)?.index
        } else {
            null
        }
        armedGodanIndex = if (godanMode && track.startCol in 1..3) {
            GodanLayout.keyAt(track.startCol - 1, track.startRow)?.index
        } else {
            null
        }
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
        track.maxDisp = maxOf(track.maxDisp, point.distanceTo(track.startPoint))
        if (tracks.size == 1) {
            trailPoints = track.points.toList()
            // 短時間・小変位のタップは、軌跡長が伸びてもなぞりにしない
            // （ア段タップがフリック化する誤読対策）
            val isTapLike = t - track.startPoint.t <= 350L &&
                track.maxDisp < pitch * 0.7f
            if (!track.flickMode && !isTapLike && track.pathLength > pitch * 1.1f) {
                track.isGlide = true
                modeText = "片手なぞり"
                // 区切りキー: なぞり中に区切キーへ入ったら、直前までの
                // 最有力候補を確定して文章バッファへ積み、新しい単語を始める。
                // 区切り自体は文字を出さない。
                if (dakutenKeyAsSeparator) {
                    val (sepCol, sepRow) = separatorCell()
                    val inSeparator = colOf(x) == sepCol && rowOf(y) == sepRow
                    if (inSeparator && !track.insideSeparator &&
                        track.points.lastIndex - track.segmentStartIndex >= 3
                    ) {
                        val wordPoints = track.points.subList(
                            track.segmentStartIndex,
                            track.points.lastIndex,
                        ).toList()
                        commitGlide(track, wordPoints)
                        debugText = "区切り: 直前の単語を確定 / $debugText"
                        track.segmentStartIndex = track.points.lastIndex
                        liveCandidates = emptyList()
                        liveReading = ""
                    }
                    track.insideSeparator = inSeparator
                }
                // ライブ候補は80ms間隔にデバウンス（辞書照合で固まらないため）
                if (t - lastLiveUpdateMs >= 80L) {
                    lastLiveUpdateMs = t
                    updateLiveGlide(track)
                }
            }
        }
    }

    fun onPointerUp(id: Long, x: Float, y: Float, t: Long) {
        val track = tracks.remove(id) ?: return
        track.points.add(StrokePoint(x, y, t))
        armedKeyIndex = null
        armedGodanIndex = null
        when {
            track.startCol == 0 || track.startCol == 4 ->
                complete(track.seq) { doFunctionKey(track.startCol, track.startRow) }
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
        val wordPoints = track.points.subList(track.segmentStartIndex, track.points.size)
        if (wordPoints.size < 2) {
            liveCandidates = emptyList()
            liveReading = ""
            return
        }
        if (godanMode) {
            val result = GodanSegmenter(godanCenters(), pitch).segment(wordPoints.toList())
            liveCandidates = CandidateRanker.rank(result.evidence)
            liveReading = liveCandidates.firstOrNull()?.reading ?: result.reading
            armDots = result.armEvents
            armedGodanIndex = result.armEvents.lastOrNull()?.keyIndex
            debugText = result.debug.joinToString(" / ")
            return
        }
        val result = GlideSegmenter(centers(), pitch, params).segment(wordPoints)
        liveCandidates = CandidateRanker.rank(result.evidence, result.weak)
        liveReading = liveCandidates.firstOrNull()?.reading ?: result.reading
        armDots = result.armEvents
        armedKeyIndex = result.armEvents.lastOrNull()?.keyIndex
        debugText = result.debug.takeLast(6).joinToString(" / ")
    }

    private fun commitGlide(
        track: PointerTrack,
        points: List<StrokePoint> =
            track.points.subList(track.segmentStartIndex, track.points.size),
    ) {
        // 区切りで終わったストロークの残り（区切キー内だけ等）は確定しない
        if (points.size < 3 && track.segmentStartIndex > 0) {
            debugText = "区切り: 確定済み"
            return
        }
        if (godanMode) {
            commitGodanGlide(points)
            return
        }
        val result = GlideSegmenter(centers(), pitch, params).segment(points)
        val ruleCandidates = CandidateRanker.rank(result.evidence, result.weak)
        // AI解析: 成功したらAI候補を先頭に、ルール候補を後ろに併記する
        // （濁点未対応モデルの補完と、候補が空にならないため）。
        val ai = if (useAi) {
            AiGlideManager.decode(points, colWidth, rowHeight)
        } else {
            null
        }
        val merged = if (ai != null) {
            val seen = ai.candidates.map { it.reading }.toMutableSet()
            ai.candidates + ruleCandidates.filter { seen.add(it.reading) }
        } else {
            ruleCandidates
        }
        // 文章文脈: 直前の確定テキスト末尾と繋げて辞書語になる候補を
        // 2位以下で優先する（先頭はAI最有力読みの固定を崩さない）。
        val prevTail = composing.text.takeLast(4)
        val candidates = if (prevTail.isEmpty() || merged.size < 3) {
            merged
        } else {
            val head = merged.first()
            val rest = merged.drop(1).sortedByDescending { cand ->
                val joined = (1..prevTail.length).any { n ->
                    val w = prevTail.takeLast(n) + cand.reading
                    WordList.contains(w) || ReadingDictionary.contains(w)
                }
                (if (joined) 100f else 0f) + cand.score
            }
            listOf(head) + rest
        }
        val aiDebug = when {
            !useAi -> "AI:OFF"
            ai != null -> "AI:${ai.reading}(${ai.inferenceMs}ms)"
            else -> "AI:失敗/未読込"
        }
        strokeLog.add(
            StrokeLogEntry(
                timestampMs = System.currentTimeMillis(),
                type = "glide",
                phrase = testMode.currentPhrase,
                points = points.toList(),
                debug = result.debug + aiDebug,
                reading = result.reading,
                exactReading = result.exactReading,
                candidates = candidates.map { it.reading },
                keyboardWidth = keyboardWidth,
                keyboardHeight = keyboardHeight,
            ),
        )
        logCount = strokeLog.count
        armDots = result.armEvents
        trailPoints = points.toList()
        if (candidates.isNotEmpty()) {
            composing.appendSegment(
                candidates.first().reading,
                candidates.map { it.reading },
            )
        }
        debugText = aiDebug + " / なぞり: " + result.debug.joinToString(" / ")
    }

    /** GODANなぞりの確定。候補・文章バッファ・ログは既存仕組みを流用する。 */
    private fun commitGodanGlide(points: List<StrokePoint>) {
        godanTapLetters.clear()
        val result = GodanSegmenter(godanCenters(), pitch).segment(points)
        val candidates = CandidateRanker.rank(result.evidence)
        strokeLog.add(
            StrokeLogEntry(
                timestampMs = System.currentTimeMillis(),
                type = "godan-glide",
                phrase = testMode.currentPhrase,
                points = points.toList(),
                debug = result.debug,
                reading = result.reading,
                exactReading = result.reading,
                candidates = candidates.map { it.reading },
                keyboardWidth = keyboardWidth,
                keyboardHeight = keyboardHeight,
            ),
        )
        logCount = strokeLog.count
        armDots = result.armEvents
        trailPoints = points.toList()
        if (candidates.isNotEmpty()) {
            composing.appendSegment(
                candidates.first().reading,
                candidates.map { it.reading },
            )
        }
        debugText = "GODANなぞり: " + result.debug.joinToString(" / ")
    }

    /** GODANタップ: 子音→母音で1仮名。単語バッファで候補を更新する。 */
    private fun commitGodanTap(track: PointerTrack) {
        val key = GodanLayout.keyAt(track.startCol - 1, track.startRow) ?: return
        if (key.isSeparator) {
            godanTapLetters.clear()
            composing.confirmLastSegment()
            debugText = "区切り: 直前の単語を確定"
            strokeLog.add(
                StrokeLogEntry(
                    timestampMs = System.currentTimeMillis(),
                    type = "separator",
                    phrase = testMode.currentPhrase,
                    points = track.points.toList(),
                    debug = listOf(debugText),
                    reading = "",
                    exactReading = "",
                    candidates = emptyList(),
                    keyboardWidth = keyboardWidth,
                    keyboardHeight = keyboardHeight,
                ),
            )
            logCount = strokeLog.count
            return
        }
        val letter = key.letter ?: return
        godanTapLetters.add(letter)
        val evidence = GodanSegmenter.convertLetters(
            godanTapLetters.map { it to 0.9f },
        )
        val reading = evidence.joinToString("") { it.kana }
        val candidates = CandidateRanker.rank(evidence)
        if (reading.isNotEmpty()) {
            val top = candidates.firstOrNull()?.reading ?: reading
            val alts = candidates.map { it.reading }.ifEmpty { listOf(reading) }
            if (godanTapLetters.size == 1 || composing.lastAlternatives.isEmpty()) {
                composing.appendSegment(top, alts)
            } else {
                composing.updateLastSegment(top, alts)
            }
        }
        debugText = "GODANタップ: ${godanTapLetters.joinToString("")} → $reading"
        strokeLog.add(
            StrokeLogEntry(
                timestampMs = System.currentTimeMillis(),
                type = "godan-tap",
                phrase = testMode.currentPhrase,
                points = track.points.toList(),
                debug = listOf(debugText),
                reading = reading,
                exactReading = reading,
                candidates = candidates.map { it.reading },
                keyboardWidth = keyboardWidth,
                keyboardHeight = keyboardHeight,
            ),
        )
        logCount = strokeLog.count
    }

    private fun commitFlick(track: PointerTrack) {
        if (godanMode) {
            commitGodanTap(track)
            return
        }
        val key = KanaLayout.keyAt(track.startCol - 1, track.startRow) ?: return
        if (key.isDakutenKey) {
            if (dakutenKeyAsSeparator) {
                // 区切り: 直前セグメントを確定するだけ。文字は出さない
                composing.confirmLastSegment()
                debugText = "区切り: 直前の単語を確定"
                strokeLog.add(
                    StrokeLogEntry(
                        timestampMs = System.currentTimeMillis(),
                        type = "separator",
                        phrase = testMode.currentPhrase,
                        points = track.points.toList(),
                        debug = listOf(debugText),
                        reading = "",
                        exactReading = "",
                        candidates = emptyList(),
                        keyboardWidth = keyboardWidth,
                        keyboardHeight = keyboardHeight,
                    ),
                )
                logCount = strokeLog.count
            } else {
                composing.applyDakutenToLast()
                debugText = "゛小適用"
            }
            return
        }
        val end = track.points.last()
        val dx = end.x - track.startPoint.x
        val dy = end.y - track.startPoint.y
        val dist = hypot(dx, dy)
        // 離指位置がキー中心近傍、または変位が小さい場合は確実にア段。
        // 開始直後の指の滑り・離指ドリフトをフリックと読まない。
        val center = centers()[key.index]
        val endNearCenter = hypot(end.x - center.x, end.y - center.y) < pitch * 0.42f
        val direction = if (dist < pitch * 0.4f || endNearCenter) {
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
        strokeLog.add(
            StrokeLogEntry(
                timestampMs = System.currentTimeMillis(),
                type = "flick",
                phrase = testMode.currentPhrase,
                points = track.points.toList(),
                debug = listOf(debugText),
                reading = kana,
                exactReading = kana,
                candidates = alternatives,
                keyboardWidth = keyboardWidth,
                keyboardHeight = keyboardHeight,
            ),
        )
        logCount = strokeLog.count
    }

    private fun doFunctionKey(col: Int, row: Int) {
        godanTapLetters.clear()
        if (godanMode) {
            // GODAN機能列: 左=↩/◀/記/空白/かな切替、右=削除/▶/、。/改行/空白
            if (col == 0) {
                when (row) {
                    0 -> { composing.undo(); debugText = "取り消し" }
                    1 -> { composing.cursorLeft(); debugText = "カーソル左" }
                    2 -> { toggleSettings(); debugText = "設定" }
                    3 -> { composing.appendSegment(" "); debugText = "空白" }
                    4 -> updateGodanMode(false)
                }
            } else {
                when (row) {
                    0 -> { composing.backspace(); debugText = "削除" }
                    1 -> { composing.cursorRight(); debugText = "カーソル右" }
                    2 -> { composing.appendSegment("、"); debugText = "、" }
                    3 -> { composing.appendSegment("\n"); debugText = "改行" }
                    4 -> { composing.appendSegment(" "); debugText = "空白" }
                }
            }
            return
        }
        if (col == 0) {
            // 左列: ↩ / ◀ / 記 / あa1
            when (row) {
                0 -> { composing.undo(); debugText = "取り消し" }
                1 -> { composing.cursorLeft(); debugText = "カーソル左" }
                2 -> { toggleSettings(); debugText = "設定" }
                3 -> updateGodanMode(true)
            }
        } else {
            // 右列: 削除 / ▶ / 空白 / 改行
            when (row) {
                0 -> { composing.backspace(); debugText = "削除" }
                1 -> { composing.cursorRight(); debugText = "カーソル右" }
                2 -> { composing.appendSegment(" "); debugText = "空白" }
                3 -> { composing.appendSegment("\n"); debugText = "改行" }
            }
        }
    }

    fun clearText() {
        composing.clear()
        debugText = "クリア"
    }

    /** 候補チップのタップ。なぞり中（ライブ候補）は確定前なので無視する。 */
    fun onCandidateTap(reading: String) {
        if (liveCandidates.isNotEmpty()) return
        composing.replaceLastSegment(reading)
        debugText = "候補置換: $reading"
    }

    fun updateUseAi(value: Boolean) {
        useAi = value
        debugText = if (value) "AI解析: ON" else "AI解析: OFF（ルールベース）"
    }

    fun updateGodanMode(value: Boolean) {
        godanMode = value
        godanTapLetters.clear()
        liveCandidates = emptyList()
        liveReading = ""
        trailPoints = emptyList()
        armDots = emptyList()
        debugText = if (value) {
            "GODANなぞり: 子音→母音となぞる（例 K→O→N→N→I→T→I→H→A）"
        } else {
            "テンキーなぞり"
        }
    }

    fun updateDakutenKeyAsSeparator(value: Boolean) {
        dakutenKeyAsSeparator = value
        debugText = if (value) "区切キー: 単語区切り" else "区切キー: 濁点・小文字変換"
    }

    fun toggleSettings() {
        showSettings = !showSettings
    }

    fun updateParams(newParams: SegmenterParams) {
        params = newParams
    }

    fun startTestMode() {
        composing.clear()
        testMode.start()
        debugText = "お題モード開始"
    }

    fun stopTestMode() {
        testMode.stop()
        debugText = "お題モード終了"
    }

    /** お題判定: 現在の入力テキストを照合して記録し、入力をクリアして次へ。 */
    fun judgeTest() {
        if (!testMode.active) return
        testMode.judge(composing.text)
        composing.clear()
        debugText = testMode.lastJudgeText
    }

    fun skipTest() {
        if (!testMode.active) return
        testMode.skip()
        composing.clear()
        debugText = testMode.lastJudgeText
    }

    fun logJson(): String = strokeLog.toJson()

    fun clearLog() {
        strokeLog.clear()
        logCount = 0
        debugText = "ログをクリア"
    }
}
