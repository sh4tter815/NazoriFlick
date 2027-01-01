package com.example.nazoriflick.engine

import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.sqrt

/** GODANなぞりの判定結果。訪問キー列とローマ字列もデバッグ用に持つ。 */
data class GodanResult(
    val evidence: List<EvidenceKana>,
    val armEvents: List<ArmEvent>,
    val debug: List<String>,
    val romaji: String,
    val visits: String,
) {
    val reading: String get() = evidence.joinToString("") { it.kana }
}

/**
 * GODANなぞり判定（ルールベース）。
 * 軌道上のキー訪問列を、キー中心への接近＋滞留＋方向転換＋速度の谷で検出し、
 * ローマ字列（子音→母音の繰り返し）から仮名読みへ変換する。
 * 濁点・半濁点・小文字は清音のまま出して辞書補正（CandidateRanker）に任せる。
 */
class GodanSegmenter(
    private val centers: List<Vec>,
    private val pitch: Float,
) {
    private data class Visit(
        val key: GodanKeyDef,
        val strength: Float,
        val x: Float,
        val y: Float,
        val doubled: Boolean = false,
    )

    fun segment(points: List<StrokePoint>): GodanResult {
        if (points.isEmpty()) {
            return GodanResult(emptyList(), emptyList(), listOf("GODAN: 点なし"), "", "")
        }
        val visits = detectVisits(points)
        val letters = visits.map { it.key.letter!! to it.strength }
        val evidence = convertLetters(letters, visits.map { it.doubled })
        val romaji = visits.joinToString("") { it.key.letter.toString() }
        val visitText = visits.joinToString(" ") {
            it.key.letter.toString() + if (it.doubled) "×2" else ""
        }
        val debug = listOf(
            "GODAN訪問: $visitText",
            "ローマ字: $romaji",
            "読み: ${evidence.joinToString("") { it.kana }}",
        )
        return GodanResult(
            evidence = evidence,
            armEvents = visits.map { ArmEvent(it.key.index, it.x, it.y, it.strength) },
            debug = debug,
            romaji = romaji,
            visits = visitText,
        )
    }

    /**
     * キー訪問列の検出。
     * 各点を最近傍キーに割り当ててランに圧縮し、滞留時間・中心への接近・
     * 方向転換・速度の谷で「狙った訪問」と「通過」を分ける。
     * 始点・終点のキーは常に訪問として残す。
     */
    private fun detectVisits(points: List<StrokePoint>): List<Visit> {
        val letterKeys = GodanLayout.keys.filter { it.letter != null }
        val assigned = points.map { p ->
            letterKeys.minByOrNull { centers[it.index].distanceTo(p) }!!
        }
        // ラン圧縮
        data class Run(val key: GodanKeyDef, val start: Int, var end: Int)
        val runs = mutableListOf<Run>()
        for (i in points.indices) {
            val key = assigned[i]
            val last = runs.lastOrNull()
            if (last != null && last.key.index == key.index) {
                last.end = i
            } else {
                runs.add(Run(key, i, i))
            }
        }
        // 速度列（px/ms）
        val speeds = points.mapIndexed { i, p ->
            if (i == 0) 0f else {
                val dt = (p.t - points[i - 1].t).coerceAtLeast(1L).toFloat()
                p.distanceTo(points[i - 1]) / dt
            }
        }
        val maxSpeed = speeds.maxOrNull()?.coerceAtLeast(0.01f) ?: 0.01f

        val visits = mutableListOf<Visit>()
        for ((runIndex, run) in runs.withIndex()) {
            val center = centers[run.key.index]
            var closest = run.start
            var minDist = Float.MAX_VALUE
            for (i in run.start..run.end) {
                val d = center.distanceTo(points[i])
                if (d < minDist) {
                    minDist = d
                    closest = i
                }
            }
            val duration = points[run.end].t - points[run.start].t
            // 方向転換: 最接近点の前後ベクトルのなす角
            val before = points[maxOf(0, closest - 3)]
            val after = points[minOf(points.lastIndex, closest + 3)]
            val here = points[closest]
            val turnDeg = angleDeg(
                here.x - before.x, here.y - before.y,
                after.x - here.x, after.y - here.y,
            )
            val localSpeed = speeds.subList(
                maxOf(0, closest - 1),
                minOf(speeds.size, closest + 2),
            ).minOrNull() ?: maxSpeed
            val dip = 1f - (localSpeed / maxSpeed).coerceIn(0f, 1f)

            val closeness = (1f - minDist / (pitch * 0.75f)).coerceIn(0f, 1f)
            val dwellScore = (duration / 120f).coerceIn(0f, 1f)
            val turnScore = (turnDeg / 120f).coerceIn(0f, 1f)
            var strength = 0.45f * closeness + 0.25f * dwellScore +
                0.2f * turnScore + 0.1f * dip
            val isEdge = runIndex == 0 || runIndex == runs.lastIndex
            if (isEdge) strength = maxOf(strength, 0.8f)

            val keep = isEdge ||
                duration >= 35L ||
                (minDist < pitch * 0.32f && (turnDeg >= 50f || duration >= 20L)) ||
                strength >= 0.55f
            if (!keep) continue

            // 長い滞留の子音は促音（っ）として二重扱い
            val doubled = !run.key.isVowel && duration >= 200L
            val prev = visits.lastOrNull()
            if (prev != null && prev.key.index == run.key.index) {
                // 同じキーへの再接近は促音の合図として畳む
                visits[visits.lastIndex] = prev.copy(
                    strength = maxOf(prev.strength, strength),
                    doubled = prev.doubled || doubled || !run.key.isVowel,
                )
            } else {
                visits.add(
                    Visit(
                        key = run.key,
                        strength = strength.coerceIn(0.1f, 1f),
                        x = here.x,
                        y = here.y,
                        doubled = doubled,
                    ),
                )
            }
        }
        return visits
    }

    private fun angleDeg(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val la = hypot(ax, ay)
        val lb = hypot(bx, by)
        if (la < 1f || lb < 1f) return 0f
        val cos = ((ax * bx + ay * by) / (la * lb)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cos.toDouble())).toFloat()
    }

    companion object {
        /**
         * ローマ字列（文字＋証拠強さ）から仮名証拠列へ変換する。
         * - 母音単独 = あいうえお
         * - N+母音 = な行、N単独（次が子音/終端）= ん
         * - 子音+Y+母音 = 拗音（きゃ等）
         * - 同じ子音の連続 / doubled = っ
         * - 母音の来ない子音（終端等）は読みにしない
         * タップ入力のバッファ変換にも使う。
         */
        fun convertLetters(
            letters: List<Pair<Char, Float>>,
            doubled: List<Boolean> = List(letters.size) { false },
        ): List<EvidenceKana> {
            val out = mutableListOf<EvidenceKana>()
            fun emit(kana: String, strength: Float) {
                // CandidateRankerの母音バリアント生成がテンキーkeyIndexを
                // 前提にしているため、仮名の属するテンキー行を引いて渡す
                val first = kana.firstOrNull()?.toString()
                val keyIndex = KanaLayout.keys.firstOrNull { key ->
                    !key.isDakutenKey && FlickDirection.values().any {
                        key.kana(it) == first
                    }
                }?.index ?: 0
                out.add(
                    EvidenceKana(
                        kana = kana,
                        strength = strength.coerceIn(0.1f, 1f),
                        keyIndex = keyIndex,
                    ),
                )
            }
            var i = 0
            while (i < letters.size) {
                val (letter, strength) = letters[i]
                val next = letters.getOrNull(i + 1)
                val nextNext = letters.getOrNull(i + 2)
                when {
                    GodanLayout.isVowel(letter) -> {
                        GodanLayout.vowelKanaOf(letter)?.let { emit(it, strength) }
                        i++
                    }
                    letter == 'N' && (next == null || !GodanLayout.isVowel(next.first)) &&
                        !(next?.first == 'Y' && nextNext != null &&
                            GodanLayout.isVowel(nextNext.first)) -> {
                        emit("ん", strength)
                        i++
                    }
                    doubled.getOrElse(i) { false } -> {
                        emit("っ", strength)
                        // 子音自体は次の周回で通常処理する（doubledを消費）
                        val rest = letters.drop(i)
                        val restDoubled = doubled.drop(i).toMutableList()
                        if (restDoubled.isNotEmpty()) restDoubled[0] = false
                        out.addAll(convertLetters(rest, restDoubled))
                        return out
                    }
                    next?.first == 'Y' && nextNext != null &&
                        GodanLayout.isVowel(nextNext.first) &&
                        GodanLayout.yoonOf(letter, nextNext.first) != null -> {
                        val kana = GodanLayout.yoonOf(letter, nextNext.first)!!
                        emit(kana, minOf(strength, next.second, nextNext.second))
                        i += 3
                    }
                    next != null && GodanLayout.isVowel(next.first) -> {
                        val kana = GodanLayout.kanaOf(letter, next.first)
                        if (kana != null) {
                            emit(kana, minOf(strength, next.second))
                        }
                        i += 2
                    }
                    next?.first == letter -> {
                        // 子音重ね = 促音
                        emit("っ", strength)
                        i++
                    }
                    else -> {
                        // 母音の来ない子音は読みにしない
                        i++
                    }
                }
            }
            return out
        }

        /** 証拠強さの合成用（未使用でも将来の調整用に残す）。 */
        fun combineStrength(a: Float, b: Float): Float = sqrt(a * b)
    }
}
