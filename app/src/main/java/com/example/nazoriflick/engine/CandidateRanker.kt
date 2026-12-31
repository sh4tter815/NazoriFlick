package com.example.nazoriflick.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class KanaCandidate(
    val reading: String,
    val score: Float,
    val isExact: Boolean, // 軌跡通りの読みか
)

/**
 * 証拠付き仮名列から仮名候補を生成して順位付けする。
 *
 * - 軌跡通りの読みは必ず候補に残す。
 * - 弱い証拠の文字は小さいペナルティで落とせる（通過誤認の取り消し）。
 *   例: さなま（な弱）→ さま が辞書ボーナスで勝つ。
 * - 両方とも実在語なら証拠の強さで順位が入れ替わる。
 *   例: かや/かなや は、な付近でとどまれば かなや、速ければ かや が先頭。
 * - 辞書語との編集距離でも候補を補う（取りこぼし・置換の補正）。
 */
object CandidateRanker {

    fun rank(evidence: List<EvidenceKana>, limit: Int = 8): List<KanaCandidate> {
        if (evidence.isEmpty()) return emptyList()
        val base = evidence.joinToString("") { it.kana }
        val scores = mutableMapOf<String, Float>()

        fun offer(reading: String, score: Float) {
            if (reading.isEmpty()) return
            val current = scores[reading]
            if (current == null || score > current) scores[reading] = score
        }

        // 軌跡通りの読み
        offer(base, WordList.bonus(base))

        // 弱い文字を1つ落とす
        for (i in evidence.indices) {
            val variant = evidence.filterIndexed { idx, _ -> idx != i }
                .joinToString("") { it.kana }
            val penalty = evidence[i].strength * 1.1f
            offer(variant, WordList.bonus(variant) - penalty)
        }
        // 弱い文字を2つ落とす
        val weakIndices = evidence.indices.filter { evidence[it].strength < 0.55f }
        for (a in weakIndices.indices) {
            for (b in a + 1 until weakIndices.size) {
                val drop = setOf(weakIndices[a], weakIndices[b])
                val variant = evidence.filterIndexed { idx, _ -> idx !in drop }
                    .joinToString("") { it.kana }
                val penalty = drop.sumOf { evidence[it].strength.toDouble() }.toFloat() * 1.1f
                offer(variant, WordList.bonus(variant) - penalty)
            }
        }

        // 辞書語との編集距離で補う
        for (word in WordList.words) {
            if (abs(word.length - base.length) > 2) continue
            val dist = editDistance(base, word)
            if (dist in 1..2) {
                offer(word, WordList.bonus(word) - dist * 0.85f)
            }
        }

        val sorted = scores.entries
            .map { (reading, score) -> KanaCandidate(reading, score, reading == base) }
            .sortedWith(compareByDescending<KanaCandidate> { it.score }.thenBy { it.reading.length })

        val top = sorted.take(limit).toMutableList()
        if (top.none { it.isExact }) {
            val exact = sorted.firstOrNull { it.isExact }
            if (exact != null) top.add(exact)
        }
        return top
    }

    private fun editDistance(a: String, b: String): Int {
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = min(
                    min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                    dp[i - 1][j - 1] + cost,
                )
            }
        }
        return max(dp[a.length][b.length], 0)
    }
}
