package com.example.nazoriflick.ui.layer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import com.example.nazoriflick.controller.GestureController
import com.example.nazoriflick.engine.GodanLayout
import com.example.nazoriflick.engine.KanaLayout
import com.example.nazoriflick.ui.component.KeyComponent

private val rightFunctionLabels = listOf("⌫削除", "▶", "空白", "改行")

/**
 * テンキー表示＋タッチ受付。Gboard方式の5列レイアウト:
 * 左列=機能（↩/◀/記/あa1）、中央3列=仮名テンキー、右列=機能（削除/▶/空白/改行）。
 * キー表示は KeyComponent の格子、タッチは全面オーバーレイで一括受付し
 * GestureController へ渡す（複数ポインタ同時タッチ対応）。
 * キー中心座標は GestureController 側で同じ5列格子から計算する。
 */
@Composable
fun TenkeyLayer(
    controller: GestureController,
    modifier: Modifier = Modifier,
) {
    val godan = controller.godanMode
    val leftFunctionLabels = if (godan) {
        listOf("↩", "◀", "記", "空白", "かな")
    } else {
        listOf("↩", "◀", "記", "GODAN")
    }
    val rightLabels = if (godan) {
        listOf("⌫削除", "▶", "、", "改行", "空白")
    } else {
        rightFunctionLabels
    }
    val rowCount = if (godan) 5 else 4
    Box(
        modifier = modifier
            .background(Color(0xFFCFD8DC))
            .onSizeChanged { size ->
                controller.setKeyboardSize(size.width.toFloat(), size.height.toFloat())
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            for (row in 0 until rowCount) {
                Row(modifier = Modifier.weight(1f)) {
                    KeyComponent(
                        label = leftFunctionLabels[row],
                        hint = "",
                        armed = row == 2 && controller.showSettings,
                        isFunction = true,
                        modifier = Modifier.weight(1f),
                    )
                    for (col in 0..2) {
                        if (godan) {
                            val key = GodanLayout.keyAt(col, row)
                            KeyComponent(
                                label = key?.label ?: "",
                                hint = key?.hint ?: "",
                                armed = key != null &&
                                    controller.armedGodanIndex == key.index,
                                isFunction = key?.isSeparator == true,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            val key = KanaLayout.keyAt(col, row)
                            KeyComponent(
                                label = key?.label ?: "",
                                hint = key?.hint ?: "",
                                armed = key != null &&
                                    controller.armedKeyIndex == key.index,
                                isFunction = false,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    KeyComponent(
                        label = rightLabels[row],
                        hint = "",
                        armed = false,
                        isFunction = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        TrailLayer(
            points = controller.trailPoints,
            armDots = controller.armDots,
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(controller) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            for (change in event.changes) {
                                val id = change.id.value
                                val x = change.position.x
                                val y = change.position.y
                                val t = change.uptimeMillis
                                when {
                                    change.pressed && !change.previousPressed ->
                                        controller.onPointerDown(id, x, y, t)
                                    change.pressed && change.previousPressed ->
                                        controller.onPointerMove(id, x, y, t)
                                    !change.pressed && change.previousPressed ->
                                        controller.onPointerUp(id, x, y, t)
                                }
                                change.consume()
                            }
                        }
                    }
                },
        )
    }
}
