package com.example.nazoriflick.engine

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

/**
 * Mozc OSS辞書から抽出した読み辞書（読み→最小コスト）。
 * assets/mozc_readings_0..3.tsv（287,429件、コスト7000以下）を起動時に読み込む。
 * 候補生成は「入力側の編集バリアントを生成してハッシュ照合」方式なので、
 * 数十万件でも照合は高速。ライセンスは THIRD_PARTY_LICENSES.md 参照。
 */
object ReadingDictionary {
    @Volatile
    private var costs: Map<String, Int> = emptyMap()

    @Volatile
    var loaded: Boolean = false
        private set

    val size: Int get() = costs.size

    /** バックグラウンドスレッドから呼ぶこと。辞書は4分割ファイル。 */
    fun load(inputs: List<InputStream>) {
        val map = HashMap<String, Int>(1 shl 19)
        for (input in inputs) {
            BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val cost = line.substring(tab + 1).toIntOrNull() ?: continue
                    map[line.substring(0, tab)] = cost
                }
            }
        }
        costs = map
        loaded = true
    }

    fun cost(reading: String): Int? = costs[reading]

    fun contains(reading: String): Boolean = costs.containsKey(reading)

    /**
     * 辞書ボーナス。コストが低い（頻度が高い）ほど大きい。
     * cost 0 → 2.2、cost 4000 → 1.2、cost 7000 → 0.45 程度。
     */
    fun bonus(reading: String): Float {
        val c = costs[reading] ?: return 0f
        return (2.2f - c / 4000f).coerceIn(0.3f, 2.2f)
    }
}
