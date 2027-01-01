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
    /** フリック方向ベクトル（単位ベクトル）。子音ベース判定の弱い母音証拠。 */
    val dirX: Float = 0f,
    val dirY: Float = 0f,
    /** 方向証拠の強さ 0..1。変位が小さいほど小さく、母音は辞書が決める。 */
    val dirStrength: Float = 0f,
    /** ア段タップ（離指）で確定した強い証拠か。 */
    val isADanTap: Boolean = false,
)

/** 武装イベント（軌道オーバーレイのドット表示用）。 */
data class ArmEvent(
    val keyIndex: Int,
    val x: Float,
    val y: Float,
    val strength: Float,
)

/**
 * 弱い証拠の仮名（通過誤認の可能性が高いもの）。
 * 本線のかな列には入れず、候補生成の代替としてのみ保持する。
 * insertIndex は強い仮名列のどこに入るか（0..evidence.size）。
 */
data class WeakKana(
    val kana: String,
    val strength: Float,
    val keyIndex: Int,
    val insertIndex: Int,
)

data class SegmentResult(
    /** 強い証拠だけの本線かな列。 */
    val evidence: List<EvidenceKana>,
    /** 弱い証拠（通過候補）。候補生成で挿入代替として使う。 */
    val weak: List<WeakKana> = emptyList(),
    val armEvents: List<ArmEvent>,
    val debug: List<String>,
) {
    val reading: String get() = evidence.joinToString("") { it.kana }

    /** 弱い文字も含めた軌跡通りの読み。 */
    val exactReading: String
        get() {
            val chars = evidence.map { it.kana }.toMutableList()
            for (w in weak.sortedBy { it.insertIndex }) {
                val idx = w.insertIndex.coerceIn(0, chars.size)
                chars.add(idx, w.kana)
            }
            return chars.joinToString("")
        }
}
