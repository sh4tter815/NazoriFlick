package com.example.nazoriflick.engine

/**
 * セグメンターの調整可能パラメータ。
 * 画面上のスライダーから変更でき、即時反映される。
 * 比率系はキー間隔（pitch）に対する倍率。
 */
data class SegmenterParams(
    /** 武装半径（pitch比）。キー中心にこの範囲まで近づくと武装候補になる。 */
    val armRadiusRatio: Float = 0.38f,
    /** 弱い通過武装の半径（pitch比）。 */
    val weakArmRadiusRatio: Float = 0.24f,
    /** フリック確定の変位閾値（pitch比）。小さいほど早期ロックする。 */
    val flickThresholdRatio: Float = 0.35f,
    /** 滞留とみなす時間(ms)。 */
    val dwellMs: Long = 45L,
    /** 速度の谷: 直前ピークに対してこの倍率以下に落ちたら減速とみなす。 */
    val speedDipRatio: Float = 0.55f,
    /** 方向転換とみなす角度(度)。 */
    val turnAngleDeg: Float = 50f,
    /** 確定直後の不応期(ms)。この間は弱い通過武装を拾わない。 */
    val refractoryMs: Long = 70L,
    /** これ未満の証拠強度は「弱い」として本線から外す。 */
    val weakStrengthCutoff: Float = 0.55f,
    /** 回転ア段確定を使うか。キー中心まわりで一回転したらア段を確定する。 */
    val rotationEnabled: Boolean = true,
    /** 回転ア段確定に必要な累積角度(度)。どちら回りでもよい。 */
    val rotationAngleDeg: Float = 300f,
    /** 回転とみなす半径上限（pitch比）。キー中心からこの範囲内での回転だけ数える。 */
    val rotationRadiusRatio: Float = 0.55f,
)
