package com.example.nazoriflick.ui.layer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import com.example.nazoriflick.animator.TrailAnimator
import com.example.nazoriflick.engine.ArmEvent
import com.example.nazoriflick.engine.StrokePoint
import kotlin.math.max

/**
 * 軌道オーバーレイ。
 * 軌跡ポリラインを速度で色分けし（遅い=暖色、速い=寒色）、
 * 武装イベント位置にドットを打つ。滞留・減速の場所が目で分かる。
 */
@Composable
fun TrailLayer(
    points: List<StrokePoint>,
    armDots: List<ArmEvent>,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val dt = max(1L, b.t - a.t).toFloat()
            val speed = b.distanceTo(a) / dt
            drawLine(
                color = TrailAnimator.colorForSpeed(speed),
                start = Offset(a.x, a.y),
                end = Offset(b.x, b.y),
                strokeWidth = 10f,
                cap = StrokeCap.Round,
            )
        }
        for (dot in armDots) {
            drawCircle(
                color = Color(0xFFFF7043),
                radius = 14f * (0.5f + dot.strength),
                center = Offset(dot.x, dot.y),
            )
            drawCircle(
                color = Color.White,
                radius = 5f,
                center = Offset(dot.x, dot.y),
            )
        }
        points.lastOrNull()?.let { last ->
            drawCircle(
                color = Color(0xFF263238),
                radius = 9f,
                center = Offset(last.x, last.y),
            )
        }
    }
}
