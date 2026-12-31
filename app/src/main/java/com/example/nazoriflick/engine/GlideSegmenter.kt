package com.example.nazoriflick.engine

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * なぞりストロークのセグメンター（Android非依存の純Kotlin）。
 *
 * 方式（ア段離し方式）:
 * - キー中心への接近＋速度の谷/滞留/方向転換で「武装」する。
 * - 武装後の変位方向で母音を確定する（ラッチ: 母音確定まで他キーに乗り換えない。
 *   終点が隣キーと重なっても、子音キー訪問→フリック変位の順序で読む）。
 * - 武装したまま次のキーが武装されたら、前のキーはア段として確定する（滞留ア段）。
 * - 指を離した時点で武装中ならア段確定。
 * - 減速なしに中心近くを通っただけのキーは「弱い証拠」の文字として出し、
 *   候補生成側で辞書に覆される余地を残す（通過誤認対策）。
 * - 同方向連続（け→せ）は位置マイルストーンで切る弱い証拠として出す。
 */
class GlideSegmenter(
    private val centers: List<Vec>, // KanaLayout.keys と同じ順序
    private val pitch: Float,       // キー間隔(px)の目安
) {
    private val armRadius = pitch * 0.38f
    private val weakArmRadius = pitch * 0.24f
    private val flickThreshold = pitch * 0.32f

    fun segment(points: List<StrokePoint>): SegmentResult {
        if (points.isEmpty() || centers.isEmpty() || pitch <= 0f) {
            return SegmentResult(emptyList(), emptyList(), emptyList())
        }
        val speeds = computeSpeeds(points)
        val evidence = mutableListOf<EvidenceKana>()
        val armEvents = mutableListOf<ArmEvent>()
        val debug = mutableListOf<String>()

        var armedKey: Int? = null
        var armStrength = 0f
        var lastLockedKey: Int? = null
        var lastLockDirection: FlickDirection? = null
        var exitedLockedKey = true
        var milestoneKey: Int? = null

        fun applyDakutenToLast() {
            if (evidence.isNotEmpty()) {
                val last = evidence.removeAt(evidence.lastIndex)
                evidence.add(last.copy(kana = KanaLayout.applyDakuten(last.kana)))
                debug.add("゛小適用→${evidence.last().kana}")
            }
        }

        fun commitArmedAsADan() {
            val k = armedKey ?: return
            val def = KanaLayout.keys[k]
            if (def.isDakutenKey) {
                applyDakutenToLast()
            } else {
                def.center?.let {
                    evidence.add(EvidenceKana(it, armStrength, k))
                    debug.add("${def.label}ア段確定($it,${fmt(armStrength)})")
                }
            }
            armedKey = null
        }

        fun arm(keyIndex: Int, strength: Float, p: StrokePoint, reason: String) {
            armedKey = keyIndex
            armStrength = strength
            armEvents.add(ArmEvent(keyIndex, centers[keyIndex].x, centers[keyIndex].y, strength))
            debug.add("武装:${KanaLayout.keys[keyIndex].label}(${fmt(strength)},$reason)")
        }

        for (i in points.indices) {
            val p = points[i]

            // ロックしたキーから一度離れたか（ヒステリシス）
            val locked = lastLockedKey
            if (locked != null && centers[locked].distanceTo(p) > armRadius * 1.5f) {
                exitedLockedKey = true
            }

            val armed = armedKey
            if (armed != null) {
                val center = centers[armed]
                val dx = p.x - center.x
                val dy = p.y - center.y
                val dist = hypot(dx, dy)
                if (dist > flickThreshold) {
                    // 母音確定（ラッチ解除）
                    val def = KanaLayout.keys[armed]
                    if (def.isDakutenKey) {
                        applyDakutenToLast()
                        lastLockedKey = armed
                        lastLockDirection = null
                    } else {
                        val dir = directionOf(dx, dy)
                        val kana = def.kana(dir) ?: def.center ?: ""
                        if (kana.isNotEmpty()) {
                            evidence.add(EvidenceKana(kana, armStrength, armed))
                            debug.add("${def.label}${arrow(dir)}確定($kana,${fmt(armStrength)})")
                        }
                        lastLockedKey = armed
                        lastLockDirection = dir
                    }
                    exitedLockedKey = false
                    milestoneKey = null
                    armedKey = null
                    continue
                }
                // 別のキーが強く武装されたら、前のキーはア段として確定して乗り換える
                val other = strongArmCandidate(points, speeds, i, exclude = armed)
                if (other != null && centers[other.first].distanceTo(p) < dist) {
                    commitArmedAsADan()
                    arm(other.first, other.second, p, "乗換")
                    continue
                }
            } else {
                // 同方向連続のマイルストーン判定（け→せ等）
                val lockDir = lastLockDirection
                val mk = milestoneKey
                if (lockDir != null && mk != null) {
                    val c = centers[mk]
                    val along = when (lockDir) {
                        FlickDirection.LEFT -> c.x - p.x
                        FlickDirection.RIGHT -> p.x - c.x
                        FlickDirection.UP -> c.y - p.y
                        FlickDirection.DOWN -> p.y - c.y
                        FlickDirection.CENTER -> 0f
                    }
                    if (along > flickThreshold) {
                        val def = KanaLayout.keys[mk]
                        val kana = def.kana(lockDir)
                        if (!def.isDakutenKey && kana != null) {
                            evidence.add(EvidenceKana(kana, 0.45f, mk))
                            armEvents.add(ArmEvent(mk, c.x, c.y, 0.45f))
                            debug.add("同方向連続:${def.label}${arrow(lockDir)}($kana,0.45)")
                            lastLockedKey = mk
                            exitedLockedKey = false
                        }
                        milestoneKey = null
                        continue
                    }
                }
                if (lockDir != null && mk == null) {
                    val near = nearestKey(p)
                    if (near != null && near != lastLockedKey &&
                        centers[near].distanceTo(p) < weakArmRadius
                    ) {
                        milestoneKey = near
                    }
                }

                // 通常の武装判定
                val cand = armCandidate(points, speeds, i, lastLockedKey, exitedLockedKey)
                if (cand != null) {
                    arm(cand.first, cand.second, p, cand.third)
                    milestoneKey = null
                }
            }
        }

        // 指を離した時点で武装中ならア段確定
        if (armedKey != null) {
            commitArmedAsADan()
        }

        return SegmentResult(evidence, armEvents, debug)
    }

    /** 強い武装候補（減速の谷/滞留/方向転換/ストローク開始）。 */
    private fun strongArmCandidate(
        points: List<StrokePoint>,
        speeds: FloatArray,
        i: Int,
        exclude: Int,
    ): Pair<Int, Float>? {
        val cand = armCandidate(points, speeds, i, exclude, exitedLockedKey = true)
        return if (cand != null && cand.second >= 0.6f && cand.first != exclude) {
            cand.first to cand.second
        } else {
            null
        }
    }

    /**
     * 武装候補を返す。(keyIndex, strength, reason)
     * 強い武装: ストローク開始 / 速度の谷 / 滞留 / 方向転換。
     * 弱い武装: 減速なしに中心近くを通っただけ（通過候補）。
     */
    private fun armCandidate(
        points: List<StrokePoint>,
        speeds: FloatArray,
        i: Int,
        lastLockedKey: Int?,
        exitedLockedKey: Boolean,
    ): Triple<Int, Float, String>? {
        val p = points[i]
        val near = nearestKey(p) ?: return null
        val dist = centers[near].distanceTo(p)
        if (dist > armRadius) return null
        // ロック直後の同キー再武装は、離脱か強い信号があるまで抑える（ヒステリシス）
        val sameAsLocked = near == lastLockedKey && !exitedLockedKey

        val closeness = 1f - dist / armRadius
        val isStart = i <= 2
        val dip = isSpeedDip(points, speeds, i)
        val dwellMs = dwellTime(points, i, near)
        val turn = turnAngle(points, i) > 50f

        val strong = isStart || dip || dwellMs >= 45L || turn
        if (strong) {
            var strength = 0.55f + 0.2f * closeness
            if (dip) strength += 0.1f
            if (dwellMs >= 45L) strength += 0.1f
            if (turn) strength += 0.05f
            if (isStart) strength = max(strength, 0.8f)
            val reason = when {
                isStart -> "開始"
                dip -> "減速"
                dwellMs >= 45L -> "滞留"
                else -> "方向転換"
            }
            return Triple(near, min(strength, 0.98f), reason)
        }
        if (!sameAsLocked && dist < weakArmRadius) {
            // 通過候補: 弱い証拠として拾い、辞書に覆される余地を残す
            val strength = 0.25f + 0.2f * (1f - dist / weakArmRadius)
            return Triple(near, strength, "通過弱")
        }
        return null
    }

    private fun nearestKey(p: StrokePoint): Int? {
        var best: Int? = null
        var bestDist = Float.MAX_VALUE
        for (idx in centers.indices) {
            val d = centers[idx].distanceTo(p)
            if (d < bestDist) {
                bestDist = d
                best = idx
            }
        }
        return best
    }

    private fun computeSpeeds(points: List<StrokePoint>): FloatArray {
        val raw = FloatArray(points.size)
        for (i in 1 until points.size) {
            val dt = max(1L, points[i].t - points[i - 1].t)
            raw[i] = points[i].distanceTo(points[i - 1]) / dt.toFloat() // px/ms
        }
        if (points.size > 1) raw[0] = raw[1]
        // 移動平均で平滑化
        val smoothed = FloatArray(points.size)
        for (i in points.indices) {
            var sum = 0f
            var count = 0
            for (j in max(0, i - 1)..min(points.lastIndex, i + 1)) {
                sum += raw[j]
                count++
            }
            smoothed[i] = sum / count
        }
        return smoothed
    }

    /** 速度の谷: 直前200msのピークに対して十分落ちているか。 */
    private fun isSpeedDip(points: List<StrokePoint>, speeds: FloatArray, i: Int): Boolean {
        var peak = 0f
        var j = i - 1
        while (j >= 0 && points[i].t - points[j].t <= 200L) {
            peak = max(peak, speeds[j])
            j--
        }
        return peak > 0.25f && speeds[i] < peak * 0.55f
    }

    /** i以降、キー中心の武装半径内に留まる時間(ms)。 */
    private fun dwellTime(points: List<StrokePoint>, i: Int, keyIndex: Int): Long {
        var j = i
        while (j + 1 < points.size && centers[keyIndex].distanceTo(points[j + 1]) <= armRadius) {
            j++
        }
        return points[j].t - points[i].t
    }

    /** i付近での進行方向の変化角(度)。 */
    private fun turnAngle(points: List<StrokePoint>, i: Int): Float {
        val k = 2
        if (i - k < 0 || i + k > points.lastIndex) return 0f
        val ax = points[i].x - points[i - k].x
        val ay = points[i].y - points[i - k].y
        val bx = points[i + k].x - points[i].x
        val by = points[i + k].y - points[i].y
        if (hypot(ax, ay) < 4f || hypot(bx, by) < 4f) return 0f
        val angA = atan2(ay, ax)
        val angB = atan2(by, bx)
        var diff = abs(angB - angA)
        if (diff > Math.PI) diff = (2 * Math.PI - diff).toFloat()
        return Math.toDegrees(diff.toDouble()).toFloat()
    }

    private fun directionOf(dx: Float, dy: Float): FlickDirection {
        return if (abs(dx) > abs(dy)) {
            if (dx < 0) FlickDirection.LEFT else FlickDirection.RIGHT
        } else {
            if (dy < 0) FlickDirection.UP else FlickDirection.DOWN
        }
    }

    private fun arrow(dir: FlickDirection): String = when (dir) {
        FlickDirection.CENTER -> "・"
        FlickDirection.LEFT -> "←"
        FlickDirection.UP -> "↑"
        FlickDirection.RIGHT -> "→"
        FlickDirection.DOWN -> "↓"
    }

    private fun fmt(v: Float): String = String.format("%.2f", v)
}
