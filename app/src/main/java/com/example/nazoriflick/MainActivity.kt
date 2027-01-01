package com.example.nazoriflick

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import com.example.nazoriflick.controller.GestureController
import com.example.nazoriflick.engine.ReadingDictionary
import com.example.nazoriflick.manager.AiGlideManager
import com.example.nazoriflick.ui.KeyboardMerge
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Mozc読み辞書（約28万件）はバックグラウンドで読み込む。
        // 読み込み完了までは手書き単語リストだけで候補生成する。
        if (!ReadingDictionary.loaded) {
            thread(name = "dict-load") {
                try {
                    // 辞書はpushサイズ制限のため4分割してある
                    val streams = (0..3).map { assets.open("mozc_readings_$it.tsv") }
                    ReadingDictionary.load(streams)
                } catch (e: Exception) {
                    // 辞書が読めなくても試作は動く
                }
            }
        }
        // AIモデル（ONNX、合成データ学習）もバックグラウンドで読み込む。
        // 完全オフライン: assets同梱モデルの端末内推論のみ。
        if (!AiGlideManager.loaded) {
            thread(name = "ai-model-load") {
                try {
                    val bytes = assets.open("model.onnx").use { it.readBytes() }
                    AiGlideManager.load(bytes)
                } catch (e: Exception) {
                    // モデルが読めなくてもルールベースで動く
                }
            }
        }
        setContent {
            MaterialTheme {
                val controller = remember { GestureController(filesDir) }
                KeyboardMerge(controller)
            }
        }
    }
}
