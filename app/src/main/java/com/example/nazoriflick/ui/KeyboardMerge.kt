package com.example.nazoriflick.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.nazoriflick.controller.GestureController
import com.example.nazoriflick.ui.layer.CandidateLayer
import com.example.nazoriflick.ui.layer.SettingsLayer
import com.example.nazoriflick.ui.layer.TenkeyLayer
import com.example.nazoriflick.ui.layer.TestLayer

/**
 * 画面合成専用（Merge）。判定ロジックは書かない。
 * 上部: 確定テキスト＋ライブプレビュー、候補バー、お題/ログ操作、
 *       デバッグ情報、設定スライダー（折りたたみ）。
 * 下部: テンキー（Gboard相当サイズ、キー高さ約55dp×4段、軌道オーバーレイ付き）。
 * ステータスバー/ナビゲーションバーに被らないよう safeDrawing insets を入れる。
 */
@Composable
fun KeyboardMerge(controller: GestureController) {
    val live = controller.liveCandidates.isNotEmpty()
    val candidates = if (live) {
        controller.liveCandidates.map { it.reading }
    } else {
        controller.composing.lastAlternatives
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.White)
                .verticalScroll(rememberScrollState()),
        ) {
            // 確定テキスト表示
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp, max = 200.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                val text = buildAnnotatedString {
                    val fullText = controller.composing.text
                    val cursorPos = controller.composing.cursorPos
                    append(fullText.substring(0, cursorPos))
                    if (controller.composing.cursor != null) {
                        withStyle(SpanStyle(color = Color(0xFF1565C0), fontWeight = FontWeight.Bold)) {
                            append("|")
                        }
                    }
                    append(fullText.substring(cursorPos))
                    if (controller.liveReading.isNotEmpty()) {
                        withStyle(SpanStyle(color = Color(0xFFFF7043), fontWeight = FontWeight.Bold)) {
                            append(controller.liveReading)
                        }
                    }
                    if (controller.composing.text.isEmpty() && controller.liveReading.isEmpty()) {
                        withStyle(SpanStyle(color = Color(0xFF90A4AE))) {
                            append("ここに文章が出る（単語を続けてなぞれる）")
                        }
                    }
                }
                Text(text = text, fontSize = 24.sp, color = Color(0xFF263238))
            }

            CandidateLayer(
                candidates = candidates,
                live = live,
                onCandidateTap = { controller.onCandidateTap(it) },
            )

            TestLayer(controller)

            if (controller.showSettings) {
                SettingsLayer(controller)
            }

            // デバッグ情報（判定イベント列）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFECEFF1))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Column {
                    Text(
                        text = controller.modeText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF37474F),
                    )
                    Text(
                        text = controller.debugText,
                        fontSize = 12.sp,
                        color = Color(0xFF546E7A),
                    )
                }
            }
        }

        TenkeyLayer(
            controller = controller,
            modifier = Modifier
                .fillMaxWidth()
                .height(if (controller.godanMode) 280.dp else 224.dp),
        )
    }
}
