package com.example.nazoriflick.engine

import kotlin.math.hypot

/** 軌跡上の1点。座標はキーボードBox内のpx、tはミリ秒。 */
data class StrokePoint(val x: Float, val y: Float, val t: Long) {
    fun distanceTo(other: StrokePoint): Float = hypot(x - other.x, y - other.y)
}

data class Vec(val x: Float, val y: Float) {
    fun distanceTo(p: StrokePoint): Float = hypot(x - p.x, y - p.y)
}

/**
 * セグメンターが出す「証拠付き仮名」。
 * strength は 0..1 で、滞留・減速・方向転換が強いほど大きい。
 * 弱い文字は候補生成で辞書に覆されやすい（通過誤認の取り消し）。
 */
data class EvidenceKana(
    val kana: String,
    val strength: Float,
    val keyIndex: Int,
)

/** 武装イベント（軌道オーバーレイのドット表示用）。 */
data class ArmEvent(
    val keyIndex: Int,
    val x: Float,
    val y: Float,
    val strength: Float,
)

data class SegmentResult(
    val evidence: List<EvidenceKana>,
    val armEvents: List<ArmEvent>,
    val debug: List<String>,
) {
    val reading: String get() = evidence.joinToString("") { it.kana }
}
