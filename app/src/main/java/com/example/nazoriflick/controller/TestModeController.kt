package com.example.nazoriflick.controller

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** お題1件の結果記録。 */
data class TestResult(
    val phrase: String,
    val input: String,
    val correct: Boolean,
)

/**
 * お題表示モードの進行管理だけをする。
 * 固定フレーズを順に表示し、判定結果（正誤）を記録する。
 */
class TestModeController {
    val phrases: List<String> = listOf(
        "こんにちは", "しょうかき", "あいしてる", "さいしん", "さかさま",
        "ありがとう", "がっこう", "きょう", "らいおん", "かなや",
        "おはよう", "すみません", "でんしゃ", "ともだち", "せんせい",
        "たべる", "のむ", "いく", "かえる", "わかる",
        "おおきい", "ちいさい", "あたらしい", "むずかしい", "おいしい",
        "とうきょう", "にほんご", "りょこう", "しゃしん", "じゅぎょう",
        "かや", "さま", "ねこ", "いぬ", "さかな",
        "あした", "きのう", "しゅうまつ", "らいしゅう", "まいにち",
    )

    var active by mutableStateOf(false)
        private set
    var index by mutableStateOf(0)
        private set
    var results by mutableStateOf<List<TestResult>>(emptyList())
        private set
    var lastJudgeText by mutableStateOf("")
        private set

    val currentPhrase: String? get() = if (active) phrases.getOrNull(index) else null
    val correctCount: Int get() = results.count { it.correct }

    fun start() {
        active = true
        index = 0
        results = emptyList()
        lastJudgeText = ""
    }

    fun stop() {
        active = false
        lastJudgeText = ""
    }

    /** 入力テキストをお題と照合して記録し、次へ進む。正誤を返す。 */
    fun judge(input: String): Boolean {
        val phrase = currentPhrase ?: return false
        val trimmed = input.trim()
        val correct = trimmed == phrase
        results = results + TestResult(phrase, trimmed, correct)
        lastJudgeText = if (correct) {
            "正解: $phrase"
        } else {
            "不正解: お題「$phrase」入力「$trimmed」"
        }
        advance()
        return correct
    }

    fun skip() {
        val phrase = currentPhrase ?: return
        results = results + TestResult(phrase, "", false)
        lastJudgeText = "スキップ: $phrase"
        advance()
    }

    private fun advance() {
        index++
        if (index >= phrases.size) {
            active = false
            lastJudgeText += "（全${phrases.size}問終了: $correctCount/${results.size}正解）"
        }
    }
}
