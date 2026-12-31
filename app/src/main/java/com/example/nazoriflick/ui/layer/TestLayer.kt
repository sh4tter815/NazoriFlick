package com.example.nazoriflick.ui.layer

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.nazoriflick.controller.GestureController

/**
 * お題モード・ログ書き出し・設定トグルの操作パネル。
 * 判定ロジックは持たず、GestureController へ委譲する。
 */
@Composable
fun TestLayer(controller: GestureController) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val test = controller.testMode

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        if (test.active) {
            Text(
                text = "お題 ${test.index + 1}/${test.phrases.size}: 「${test.currentPhrase ?: ""}」" +
                    "（${test.correctCount}/${test.results.size}正解）",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1565C0),
            )
            if (test.lastJudgeText.isNotEmpty()) {
                Text(test.lastJudgeText, fontSize = 12.sp, color = Color(0xFF546E7A))
            }
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            if (test.active) {
                SmallButton("判定") { controller.judgeTest() }
                SmallButton("スキップ") { controller.skipTest() }
                SmallButton("お題終了") { controller.stopTestMode() }
            } else {
                SmallButton("お題開始") { controller.startTestMode() }
            }
            SmallButton("クリア") { controller.clearText() }
            SmallButton("設定") { controller.toggleSettings() }
            SmallButton("ログ共有(${controller.logCount})") {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "NazoriFlick stroke log")
                    putExtra(Intent.EXTRA_TEXT, controller.logJson())
                }
                context.startActivity(Intent.createChooser(intent, "軌跡ログを共有"))
            }
            SmallButton("ログコピー") {
                clipboard.setText(AnnotatedString(controller.logJson()))
            }
            SmallButton("ログクリア") { controller.clearLog() }
        }
    }
}

@Composable
private fun SmallButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.padding(end = 6.dp),
    ) {
        Text(label, fontSize = 12.sp)
    }
}
