package com.example.nazoriflick.animator

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * 軌道表示の見た目計算だけをする。
 * 速度が遅い（とどまった）区間は暖色、速い（通過）区間は寒色にする。
 * 滞留・減速がどこで起きたか目で確認できるようにするため。
 */
object TrailAnimator {
    private val slowColor = Color(0xFFFF7043) // 暖色
    private val fastColor = Color(0xFF29B6F6) // 寒色

    /** speedPxPerMs: 0.0〜1.5程度を想定。 */
    fun colorForSpeed(speedPxPerMs: Float): Color {
        val t = (speedPxPerMs / 1.2f).coerceIn(0f, 1f)
        return lerp(slowColor, fastColor, t)
    }
}
