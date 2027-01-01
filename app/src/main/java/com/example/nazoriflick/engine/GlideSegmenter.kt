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
 * - 武装後の変位が閾値（既定0.35ピッチ）に達したら母音を早期ロックし、
 *   以降は次キーへの移動として扱う（ラッチ: ロックまで他キーに乗り換えない。
 *   終点が隣キーと重なっても、子音キー訪問→フリック変位の順序で読む）。
 * - 方向判定は武装点から次の武装点／離指点までの変位ベクトルで決める
 *   （初速重視だと→移動が↓と読まれる実機報告があったため）。
 * - 武装キーから2キー以上離れたキーまで移動したら通過ではなく意図的な
 *   移動として新しいセグメントを武装し、離指位置のキーは必ず確定する。
 * - 武装したまま次のキーが強く武装されたら、前のキーはア段として確定する（滞留ア段）。
 * - 指を離した時点で武装中ならア段確定。
 * - 減速なしに中心近くを通っただけのキーは「弱い証拠」として本線から外し、
 *   候補生成の挿入代替としてのみ保持する（通過誤認対策）。
 * - 確定直後の不応期の間は弱い通過武装を拾わない（二重カウント防止）。
 * - 同方向連続（け→せ）は位置マイルストーンで切る。
 * - ゛小キーはなぞり中も武装し、直前仮名に濁点・半濁点・小書きを
 *   循環適用する。弱い通過では適用せず、強武装した場合だけ効かせる。
 *   辞書補正バリアントも併用する。
 * - 回転ア段確定: キー中心まわりで指が一回転（角度累積±300度以上、
 *   半径はキー範囲内）したらそのキーのア段を確定する。回転中は
 *   そのキーを武装したままラッチし、他キーへの通過誤判定を抑える。
 *   確定後はキー範囲を出るまで再発火しない。ア段タップ（離指）も併用可。
 */
class GlideSegmenter(
    private val centers: List<Vec>, // KanaLayout.keys と同じ順序
    private val pitch: Float,       // キー間隔(px)の目安
    private val params: SegmenterParams = SegmenterParams(),
) {
    private val armRadius = pitch * params.armRadiusRatio
    private val weakArmRadius = pitch * params.weakArmRadiusRatio
    private val flickThreshold = pitch * params.flickThresholdRatio

    fun segment(points: List<StrokePoint>): SegmentResult {
        if (points.isEmpty() || centers.isEmpty() || pitch <= 0f) {
            return SegmentResult(emptyList(), emptyList(), emptyList(), emptyList())
        }
        val speeds = computeSpeeds(points)
        val evidence = mutableListOf<EvidenceKana>()
        val weak = mutableListOf<WeakKana>()
        val armEvents = mutableListOf<ArmEvent>()
        val debug = mutableListOf<String>()

        var armedKey: Int? = null
        var armStrength = 0f
        var armedAtIndex = 0
        var armPoint: StrokePoint? = null
        var approachX = 0f
        var approachY = 0f
        var armDwell = false
        var lastLockedKey: Int? = null
        var lastLockDirection: FlickDirection? = null
        var exitedLockedKey = true
        var milestoneKey: Int? = null
        var milestoneClosestIndex = 0
        var milestoneClosestDist = Float.MAX_VALUE
        var lastCommitTime = Long.MIN_VALUE / 2
        // 回転ア段確定の状態
        var rotKey: Int? = null          // 回転を数えているキー
        var rotAccumDeg = 0f             // 角度累積(度、符号付き)
        var rotPrevAngle: Float? = null  // 直前点の角度(rad)
        var rotLatchedKey: Int? = null   // 確定済みで範囲外に出るまで再発火しないキー

        fun isWeak(strength: Float): Boolean = strength < params.weakStrengthCutoff

        /** 仮名1文字を証拠の強さに応じて本線か弱い代替へ入れる。 */
        fun commitKana(
            kana: String,
            strength: Float,
            keyIndex: Int,
            t: Long,
            dirX: Float = 0f,
            dirY: Float = 0f,
            dirStrength: Float = 0f,
            isADanTap: Boolean = false,
        ) {
            if (isWeak(strength)) {
                weak.add(WeakKana(kana, strength, keyIndex, evidence.size))
            } else {
                evidence.add(
                    EvidenceKana(kana, strength, keyIndex, dirX, dirY, dirStrength, isADanTap),
                )
            }
            lastCommitTime = t
        }

        /** ゛小キー確定: 本線の直前仮名に濁点・半濁点・小書きを循環適用する。 */
        fun applyDakutenToEvidence(strength: Float, t: Long) {
            if (isWeak(strength) || evidence.isEmpty()) {
                debug.add("゛小: 適用なし(${fmt(strength)})")
                return
            }
            val last = evidence.last()
            val converted = KanaLayout.applyDakuten(last.kana)
            evidence[evidence.lastIndex] = last.copy(kana = converted)
            debug.add("゛小適用→$converted")
            lastCommitTime = t
        }

        fun commitArmedAsADan(t: Long) {
            val k = armedKey ?: return
            val def = KanaLayout.keys[k]
            if (def.isDakutenKey) {
                applyDakutenToEvidence(armStrength, t)
                armedKey = null
                armPoint = null
                return
            }
            def.center?.let {
                commitKana(it, armStrength, k, t, isADanTap = true)
                val mark = if (isWeak(armStrength)) "弱" else ""
                debug.add("${def.label}ア段確定($it,${fmt(armStrength)}$mark)")
            }
            armedKey = null
            armPoint = null
        }

        fun arm(keyIndex: Int, strength: Float, index: Int, reason: String) {
            armedKey = keyIndex
            armStrength = strength
            armedAtIndex = index
            armPoint = points[index]
            armDwell = reason == "滞留" || reason == "開始" || reason == "乗換"
            // 接近方向（武装点の少し手前→武装点）。フリック方向判定で
            // 接近の継続（移動）と方向転換後の変位（フリック）を分けるため。
            val before = points[max(0, index - 3)]
            approachX = points[index].x - before.x
            approachY = points[index].y - before.y
            armEvents.add(ArmEvent(keyIndex, centers[keyIndex].x, centers[keyIndex].y, strength))
            debug.add("武装:${KanaLayout.keys[keyIndex].label}(${fmt(strength)},$reason)")
        }

        /** 格子上のキー間距離（チェビシェフ距離）。2以上＝隣接通過では説明できない移動。 */
        fun gridDist(a: Int, b: Int): Int {
            val ka = KanaLayout.keys[a]
            val kb = KanaLayout.keys[b]
            return max(abs(ka.col - kb.col), abs(ka.row - kb.row))
        }

        /**
         * 武装中キーを変位ベクトル（武装点→現在点）の方向で母音ロックする。
         * 方向証拠も同じ変位ベクトルから作る。
         */
        fun lockArmed(p: StrokePoint, fx: Float, fy: Float) {
            val armed = armedKey ?: return
            val def = KanaLayout.keys[armed]
            val flickDist = hypot(fx, fy)
            val dir = directionOf(fx, fy)
            if (def.isDakutenKey) {
                applyDakutenToEvidence(armStrength, p.t)
                lastLockedKey = armed
                lastLockDirection = dir
                exitedLockedKey = false
                milestoneKey = null
                armedKey = null
                armPoint = null
                return
            }
            val kana = def.kana(dir) ?: def.center ?: ""
            if (kana.isNotEmpty()) {
                val dirLen = flickDist.coerceAtLeast(1f)
                val dirStrength = ((flickDist / pitch - 0.2f) / 0.6f)
                    .coerceIn(0.15f, 1f)
                commitKana(
                    kana, armStrength, armed, p.t,
                    dirX = fx / dirLen, dirY = fy / dirLen,
                    dirStrength = dirStrength,
                )
                val mark = if (isWeak(armStrength)) "弱" else ""
                debug.add("${def.label}${arrow(dir)}確定($kana,${fmt(armStrength)}$mark)")
            }
            lastLockedKey = armed
            lastLockDirection = dir
            exitedLockedKey = false
            milestoneKey = null
            armedKey = null
            armPoint = null
        }

        for (i in points.indices) {
            val p = points[i]
            val inRefractory = p.t - lastCommitTime < params.refractoryMs

            // ストローク開始点では最近傍キーを即武装する。
            // 武装半径に入るまで待つと、中心から離れた位置で触れた場合に
            // 移動先の隣キーを「開始」として誤武装する（さかさま→きしま対策）。
            if (i == 0 && armedKey == null) {
                val near = nearestKey(p)
                if (near != null && centers[near].distanceTo(p) < pitch * 0.75f
                ) {
                    arm(near, 0.8f, i, "開始")
                    continue
                }
            }

            // 回転ア段確定: キー中心まわりの角度累積（unwrap）で一回転を検出する。
            // 累積90度を超えたらそのキーを武装したままラッチし、母音ロックや
            // 他キーへの乗り換えを止める（通過誤判定の抑制）。
            if (params.rotationEnabled) {
                val rotRadius = pitch * params.rotationRadiusRatio
                val rotMinRadius = pitch * 0.15f
                val latched = rotLatchedKey
                if (latched != null && centers[latched].distanceTo(p) > rotRadius * 1.2f) {
                    rotLatchedKey = null
                }
                val nearRot = nearestKey(p)
                if (nearRot != null && nearRot == rotLatchedKey &&
                    centers[nearRot].distanceTo(p) <= rotRadius
                ) {
                    // 確定済みキーの範囲内では再武装しない（二重確定防止）
                    continue
                }
                if (nearRot != null && nearRot != rotLatchedKey) {
                    val c = centers[nearRot]
                    val dx = p.x - c.x
                    val dy = p.y - c.y
                    val dist = hypot(dx, dy)
                    if (dist in rotMinRadius..rotRadius) {
                        val angle = atan2(dy, dx)
                        if (rotKey != nearRot) {
                            rotKey = nearRot
                            rotAccumDeg = 0f
                            rotPrevAngle = angle
                        } else {
                            val prev = rotPrevAngle
                            if (prev != null) {
                                var delta = angle - prev
                                while (delta > Math.PI) delta -= (2 * Math.PI).toFloat()
                                while (delta < -Math.PI) delta += (2 * Math.PI).toFloat()
                                val deltaDeg = Math.toDegrees(delta.toDouble()).toFloat()
                                // サンプル間の跳びは数えない
                                if (abs(deltaDeg) <= 120f) rotAccumDeg += deltaDeg
                            }
                            rotPrevAngle = angle
                        }
                        if (abs(rotAccumDeg) >= params.rotationAngleDeg) {
                            if (armedKey != null && armedKey != nearRot) {
                                commitArmedAsADan(p.t)
                            }
                            val def = KanaLayout.keys[nearRot]
                            if (def.isDakutenKey) {
                                applyDakutenToEvidence(0.85f, p.t)
                                debug.add("回転ア段確定: ゛小")
                            } else {
                                def.center?.let {
                                    commitKana(it, 0.85f, nearRot, p.t, isADanTap = true)
                                    debug.add("回転ア段確定: ${def.label}($it)")
                                }
                            }
                            armedKey = null
                            armPoint = null
                            lastLockedKey = nearRot
                            lastLockDirection = FlickDirection.CENTER
                            exitedLockedKey = false
                            milestoneKey = null
                            rotLatchedKey = nearRot
                            rotKey = null
                            rotAccumDeg = 0f
                            rotPrevAngle = null
                            continue
                        }
                        if (abs(rotAccumDeg) >= 90f) {
                            // 回転中ラッチ: このキーを武装し続け、他判定を止める
                            if (armedKey != nearRot) {
                                if (armedKey != null) commitArmedAsADan(p.t)
                                arm(nearRot, 0.85f, i, "回転")
                            } else {
                                armStrength = max(armStrength, 0.85f)
                            }
                            continue
                        }
                    } else if (dist > rotRadius) {
                        if (rotKey == nearRot) {
                            rotKey = null
                            rotAccumDeg = 0f
                            rotPrevAngle = null
                        }
                    } else {
                        // 中心に近すぎる間は角度が不安定なので累積を止める
                        rotPrevAngle = null
                    }
                }
            }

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
                // 武装点は最接近点で更新する（速度の谷＝方向転換点に寄せる）
                val ap = armPoint
                if (ap != null && center.distanceTo(p) < center.distanceTo(ap)) {
                    armPoint = p
                    armedAtIndex = i
                }
                // フリック変位は中心ではなく武装点（谷）から測る。
                // 接近方向と同方向の継続は移動として扱い、滞留なしでは
                // 大きく離れるまでロックしない（て→と、ふ→へ の誤読対策）。
                val base = armPoint ?: p
                val fx = p.x - base.x
                val fy = p.y - base.y
                val flickDist = hypot(fx, fy)
                val approachLen = hypot(approachX, approachY)
                val cosApproach = if (approachLen > 4f && flickDist > 0f) {
                    (fx * approachX + fy * approachY) / (flickDist * approachLen)
                } else {
                    0f
                }
                // 滞留武装でも、接近方向そのままの継続は移動/行き過ぎとして扱う
                // （は中心で滞留して離したのに→フリックと読む誤読対策）
                val isApproachContinuation = cosApproach > 0.75f
                val lockThreshold = if (isApproachContinuation) {
                    pitch * 0.6f
                } else {
                    flickThreshold
                }
                // ストローク終端の厳格化: 滞留武装したキーの変位が小さく、
                // そのまま指が離れる場合はフリックにせずア段確定に回す
                // （離指時の行き過ぎを母音と読まない）
                val isStrokeEndDrift = armDwell &&
                    flickDist < pitch * 0.6f &&
                    points.last().t - p.t <= 60L
                // 大移動: 武装キーから2キー以上離れたキーの中心近くまで来たら、
                // 隣接通過ではなく意図的な移動として、武装中キーを変位方向で
                // ロックし、そのキーを新しいセグメントとして武装する。
                // 速い通過だけでは拾わず、減速・滞留・終端付近のいずれかを求める。
                val nearKey = nearestKey(p)
                if (nearKey != null && nearKey != armed &&
                    gridDist(armed, nearKey) >= 2 &&
                    centers[nearKey].distanceTo(p) < armRadius &&
                    (isSpeedDip(points, speeds, i) ||
                        dwellTime(points, i, nearKey) >= params.dwellMs / 2 ||
                        points.last().t - p.t <= 80L)
                ) {
                    if (flickDist > flickThreshold) {
                        lockArmed(p, fx, fy)
                    } else {
                        commitArmedAsADan(p.t)
                    }
                    arm(nearKey, 0.7f, i, "大移動")
                    continue
                }
                if (!isStrokeEndDrift &&
                    flickDist > lockThreshold && dist > flickThreshold * 0.7f
                ) {
                    // 母音早期ロック（ラッチ解除）。以降は移動として扱う
                    lockArmed(p, fx, fy)
                    continue
                }
                // 別のキーが強く武装されたら、前のキーはア段として確定して乗り換える
                val other = strongArmCandidate(points, speeds, i, exclude = armed)
                if (other != null && centers[other.first].distanceTo(p) < dist) {
                    commitArmedAsADan(p.t)
                    arm(other.first, other.second, i, "乗換")
                    continue
                }
            } else {
                // 同方向連続のマイルストーン判定（け→せ等）
                val lockDir = lastLockDirection
                val mk = milestoneKey
                if (lockDir != null && mk != null) {
                    val c = centers[mk]
                    val distToMilestone = c.distanceTo(p)
                    if (distToMilestone < milestoneClosestDist) {
                        milestoneClosestDist = distToMilestone
                        milestoneClosestIndex = i
                    }
                    val along = when (lockDir) {
                        FlickDirection.LEFT -> c.x - p.x
                        FlickDirection.RIGHT -> p.x - c.x
                        FlickDirection.UP -> c.y - p.y
                        FlickDirection.DOWN -> p.y - c.y
                        FlickDirection.CENTER -> 0f
                    }
                    if (along > flickThreshold) {
                        // 同方向連続は厳格化: マイルストーンキー中心での
                        // 滞留と速度の谷の両方がある場合だけ出す。
                        // 挿入誤りの主因のため、片方だけでは出さない。
                        // けせ等の本物は候補側の挿入補完（辞書）で拾う方が安全。
                        val ci = milestoneClosestIndex
                        val hasMilestoneEvidence =
                            dwellTime(points, ci, mk) >= params.dwellMs &&
                                (isDeepSpeedDip(points, speeds, ci) ||
                                    isSpeedDip(points, speeds, ci))
                        val def = KanaLayout.keys[mk]
                        val kana = def.kana(lockDir)
                        if (hasMilestoneEvidence && kana != null) {
                            // 同方向連続は意図的な動きなので本線に入れる
                            evidence.add(EvidenceKana(kana, 0.62f, mk))
                            armEvents.add(ArmEvent(mk, c.x, c.y, 0.62f))
                            debug.add("同方向連続:${def.label}${arrow(lockDir)}($kana,0.62)")
                            lastLockedKey = mk
                            exitedLockedKey = false
                            lastCommitTime = p.t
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
                        milestoneClosestIndex = i
                        milestoneClosestDist = centers[near].distanceTo(p)
                    }
                }

                // 大移動（未武装）: 直前にロックしたキーから2キー以上離れた
                // キーまで移動して減速・滞留・終端なら、不応期中でも武装する。
                val nearFar = nearestKey(p)
                val lockedKey = lastLockedKey
                if (nearFar != null && lockedKey != null && nearFar != lockedKey &&
                    gridDist(lockedKey, nearFar) >= 2 &&
                    centers[nearFar].distanceTo(p) < armRadius &&
                    (isSpeedDip(points, speeds, i) ||
                        dwellTime(points, i, nearFar) >= params.dwellMs / 2 ||
                        points.last().t - p.t <= 80L)
                ) {
                    arm(nearFar, 0.7f, i, "大移動")
                    milestoneKey = null
                    continue
                }

                // 通常の武装判定（不応期中は弱い通過武装を拾わない）
                val cand = armCandidate(
                    points, speeds, i, lastLockedKey, exitedLockedKey,
                    allowWeak = !inRefractory,
                )
                if (cand != null) {
                    arm(cand.first, cand.second, i, cand.third)
                    milestoneKey = null
                }
            }
        }

        // 終端判定: 離指位置のキーは必ず確定する。
        // 武装中キーから2キー以上離れた位置で離したら、武装中キーを
        // 離指点への変位方向でロックし、終端キーをア段で確定する
        // （た→て の後らで止まったのに無視される問題の対策）。
        // 未武装でも、直前ロックと違うキーの上で離したらそのキーを確定する。
        val last = points.last()
        val terminalKey = nearestKey(last)
        val armedAtEnd = armedKey
        if (terminalKey != null &&
            centers[terminalKey].distanceTo(last) < pitch * 0.75f
        ) {
            if (armedAtEnd != null && terminalKey != armedAtEnd &&
                gridDist(armedAtEnd, terminalKey) >= 2
            ) {
                val base = armPoint ?: last
                val fx = last.x - base.x
                val fy = last.y - base.y
                if (hypot(fx, fy) > flickThreshold) {
                    lockArmed(last, fx, fy)
                } else {
                    commitArmedAsADan(last.t)
                }
                arm(terminalKey, 0.7f, points.lastIndex, "終端")
                commitArmedAsADan(last.t)
            } else if (armedAtEnd == null && terminalKey != lastLockedKey &&
                evidence.isNotEmpty()
            ) {
                arm(terminalKey, 0.7f, points.lastIndex, "終端")
                commitArmedAsADan(last.t)
            }
        }

        // 指を離した時点で武装中ならア段確定
        if (armedKey != null) {
            commitArmedAsADan(points.last().t)
        }

        return SegmentResult(evidence, weak, armEvents, debug)
    }

    /** 強い武装候補（減速の谷/滞留/方向転換/ストローク開始）。 */
    private fun strongArmCandidate(
        points: List<StrokePoint>,
        speeds: FloatArray,
        i: Int,
        exclude: Int,
    ): Pair<Int, Float>? {
        val cand = armCandidate(points, speeds, i, exclude, exitedLockedKey = true, allowWeak = false)
        return if (cand != null && cand.second >= 0.6f && cand.first != exclude) {
            cand.first to cand.second
        } else {
            null
        }
    }

    /**
     * 武装候補を返す。(keyIndex, strength, reason)
     * 強い武装: ストローク開始 / 速度の谷 / 滞留 / 方向転換。
     * 弱い武装: 減速なしに中心近くを通っただけ（通過候補、本線には入れない）。
     */
    private fun armCandidate(
        points: List<StrokePoint>,
        speeds: FloatArray,
        i: Int,
        lastLockedKey: Int?,
        exitedLockedKey: Boolean,
        allowWeak: Boolean,
    ): Triple<Int, Float, String>? {
        val p = points[i]
        val near = nearestKey(p) ?: return null
        val isDakuten = KanaLayout.keys[near].isDakutenKey
        val dist = centers[near].distanceTo(p)
        if (dist > armRadius) return null
        // ロック直後の同キー再武装は、離脱か強い信号があるまで抑える（ヒステリシス）
        val sameAsLocked = near == lastLockedKey && !exitedLockedKey

        val closeness = 1f - dist / armRadius
        val isStart = i <= 2
        val dip = isSpeedDip(points, speeds, i)
        val dwellMs = dwellTime(points, i, near)
        val turn = turnAngle(points, i) > params.turnAngleDeg

        val hasDwell = dwellMs >= params.dwellMs
        // 通過時の減速・方向転換だけでは強武装にしない。
        // 滞留があるか、速度の谷が深い場合だけ強くする（通過誤認対策）。
        val dipStrong = dip && isDeepSpeedDip(points, speeds, i)
        val strong = isStart || hasDwell || dipStrong ||
            (dip && turn && dwellMs >= params.dwellMs / 2)
        if (strong && !sameAsLocked) {
            var strength = 0.55f + 0.2f * closeness
            if (dip) strength += 0.1f
            if (hasDwell) strength += 0.1f
            if (turn) strength += 0.05f
            if (isStart) strength = max(strength, 0.8f)
            // 滞留単独（減速も方向転換もなし）では強度を上げすぎない。
            // 大きなループで通過キーに滞留判定が出やすいため。
            if (hasDwell && !dip && !turn && !isStart) {
                strength = min(strength, 0.68f)
            }
            val reason = when {
                isStart -> "開始"
                hasDwell -> "滞留"
                dip -> "減速"
                else -> "方向転換"
            }
            return Triple(near, min(strength, 0.98f), reason)
        }
        // ゛小キーは弱い通過では武装しない（誤適用防止）
        if (isDakuten) return null
        // 減速・方向転換はあるが滞留が弱い通過は、弱い証拠として代替に回す
        if (allowWeak && !sameAsLocked && (dip || turn) && dist < armRadius) {
            val strength = 0.4f + 0.12f * closeness
            return Triple(near, strength, "通過減速弱")
        }
        if (allowWeak && !sameAsLocked && dist < weakArmRadius) {
            // 通過候補: 弱い証拠として代替に回す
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
        return peak > 0.25f && speeds[i] < peak * params.speedDipRatio
    }

    /** 深い速度の谷: 直前ピークの38%以下まで落ちているか。 */
    private fun isDeepSpeedDip(points: List<StrokePoint>, speeds: FloatArray, i: Int): Boolean {
        var peak = 0f
        var j = i - 1
        while (j >= 0 && points[i].t - points[j].t <= 200L) {
            peak = max(peak, speeds[j])
            j--
        }
        return peak > 0.25f && speeds[i] < peak * 0.38f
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
