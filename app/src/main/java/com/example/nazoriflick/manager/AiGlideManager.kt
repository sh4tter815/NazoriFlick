package com.example.nazoriflick.manager

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.example.nazoriflick.engine.KanaCandidate
import com.example.nazoriflick.engine.KanaLayout
import com.example.nazoriflick.engine.ReadingDictionary
import com.example.nazoriflick.engine.StrokePoint
import com.example.nazoriflick.engine.WordList
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max

data class AiDecodeResult(
    val reading: String,
    val candidates: List<KanaCandidate>,
    val inferenceMs: Long,
)

/**
 * 合成データ学習モデル（TCN+CTC、ONNX）によるなぞり解析。
 * 完全オフライン: モデルはassets同梱、推論は端末内のみ。
 *
 * 入力仕様（学習側 synth.py と一致させること）:
 * - 座標系: 仮名キー中心が x=1..3, y=0..3（ピッチ=1）
 * - 特徴7次元/点: x-2.0, y-1.5, dx*4, dy*4, min(speed,30)/10, dt*50, lift
 *   dx/dyはピッチ単位、speedはピッチ/秒、dtは秒
 * - 出力: 系列長/2（モデル内で時間2倍ダウンサンプル）× 58（blank+57仮名）
 * - ラベル順は学習側 LABELS = sorted(KANA) のUnicode順
 * 濁点・半濁点ラベルは未対応のため、候補生成で濁点化バリアントを補う。
 */
object AiGlideManager {
    private const val LABELS =
        "ぁあぃいぅうぇえぉおかきくけこさしすせそたちっつてとなにぬねのはひふへほ" +
            "まみむめもゃやゅゆょよらりるれろゎわをんー"
    private const val BLANK = 0
    private const val BEAM_WIDTH = 24

    @Volatile
    private var session: OrtSession? = null

    @Volatile
    var loaded: Boolean = false
        private set

    /** バックグラウンドスレッドから呼ぶこと。 */
    fun load(modelBytes: ByteArray) {
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
        }
        session = env.createSession(modelBytes, options)
        loaded = true
    }

    /**
     * ストローク軌跡を推論して仮名候補を返す。失敗時はnull（ルールベースへ）。
     * colWidth/rowHeight はキーボード格子の1列/1行のpx。
     */
    fun decode(
        points: List<StrokePoint>,
        colWidth: Float,
        rowHeight: Float,
    ): AiDecodeResult? {
        val sess = session ?: return null
        if (points.size < 4 || colWidth <= 0f || rowHeight <= 0f) return null
        val startNs = System.nanoTime()
        return try {
            val sampled = downsample(points, 192)
            val features = featurize(sampled, colWidth, rowHeight)
            val env = OrtEnvironment.getEnvironment()
            val tensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(features),
                longArrayOf(1, sampled.size.toLong(), 7),
            )
            val logits: Array<FloatArray>
            tensor.use { input ->
                sess.run(mapOf("x" to input)).use { result ->
                    val out = result[0] as OnnxTensor
                    val shape = out.info.shape // [1, T, 58]
                    val t = shape[1].toInt()
                    val c = shape[2].toInt()
                    val buf = out.floatBuffer
                    logits = Array(t) { i ->
                        FloatArray(c) { j -> buf.get(i * c + j) }
                    }
                }
            }
            val beams = ctcBeamSearch(logits)
            if (beams.isEmpty()) return null
            val candidates = rankWithDictionary(beams)
            if (candidates.isEmpty()) return null
            AiDecodeResult(
                reading = candidates.first().reading,
                candidates = candidates,
                inferenceMs = (System.nanoTime() - startNs) / 1_000_000,
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun downsample(points: List<StrokePoint>, maxPoints: Int): List<StrokePoint> {
        if (points.size <= maxPoints) return points
        val stride = points.size.toFloat() / maxPoints
        return (0 until maxPoints).map { points[(it * stride).toInt()] }
    }

    private fun featurize(
        points: List<StrokePoint>,
        colWidth: Float,
        rowHeight: Float,
    ): FloatArray {
        val out = FloatArray(points.size * 7)
        var prevX = 0f
        var prevY = 0f
        var prevT = 0L
        for ((i, p) in points.withIndex()) {
            // px -> 学習座標系（仮名キー中心 x=1..3, y=0..3）
            val x = p.x / colWidth - 0.5f
            val y = p.y / rowHeight - 0.5f
            val dx: Float
            val dy: Float
            val dt: Float
            if (i == 0) {
                dx = 0f; dy = 0f; dt = 0.016f
            } else {
                dx = x - prevX
                dy = y - prevY
                dt = ((p.t - prevT) / 1000f).coerceIn(0.004f, 0.05f)
            }
            val speed = hypot(dx, dy) / max(dt, 0.0001f)
            val o = i * 7
            out[o] = x - 2.0f
            out[o + 1] = y - 1.5f
            out[o + 2] = dx * 4f
            out[o + 3] = dy * 4f
            out[o + 4] = speed.coerceAtMost(30f) / 10f
            out[o + 5] = dt * 50f
            out[o + 6] = 0f // lift: 1ストローク単位の推論なので常に0
            prevX = x; prevY = y; prevT = p.t
        }
        return out
    }

    /** CTC prefix beam search。戻り値は (読み, log確率) の降順。 */
    private fun ctcBeamSearch(logits: Array<FloatArray>): List<Pair<String, Float>> {
        // prefix -> [blank終わりlogp, 非blank終わりlogp]
        var beams = mapOf("" to floatArrayOf(0f, Float.NEGATIVE_INFINITY))
        for (row in logits) {
            val logp = logSoftmax(row)
            val next = mutableMapOf<String, FloatArray>()
            fun add(prefix: String, blankEnd: Boolean, value: Float) {
                val arr = next.getOrPut(prefix) {
                    floatArrayOf(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)
                }
                val idx = if (blankEnd) 0 else 1
                arr[idx] = logAdd(arr[idx], value)
            }
            for ((prefix, scores) in beams) {
                val total = logAdd(scores[0], scores[1])
                // blank
                add(prefix, true, total + logp[BLANK])
                val last = prefix.lastOrNull()
                for (c in 1..LABELS.length) {
                    val ch = LABELS[c - 1]
                    if (ch == last) {
                        // 同文字連続はblank経由のみ（CTCの規則）
                        add(prefix + ch, false, scores[0] + logp[c])
                        add(prefix, false, scores[1] + logp[c])
                    } else {
                        add(prefix + ch, false, total + logp[c])
                    }
                }
            }
            beams = next.entries
                .sortedByDescending { logAdd(it.value[0], it.value[1]) }
                .take(BEAM_WIDTH)
                .associate { it.key to it.value }
        }
        return beams.entries
            .map { it.key to logAdd(it.value[0], it.value[1]) }
            .filter { it.first.isNotEmpty() }
            .sortedByDescending { it.second }
    }

    /**
     * beam結果を候補化する。AI最有力読み（beam先頭、辞書ボーナスなしの純粋な
     * log確率順）は辞書にあろうとなかろうと候補先頭に固定する。2位以下は
     * 辞書ボーナス込みスコア順。濁点未対応モデルの補完として、濁点化
     * バリアントが辞書語なら候補に足す（かっこう→がっこう等）。
     */
    private fun rankWithDictionary(beams: List<Pair<String, Float>>): List<KanaCandidate> {
        val scores = mutableMapOf<String, Float>()
        fun offer(reading: String, score: Float) {
            if (reading.isEmpty()) return
            val cur = scores[reading]
            if (cur == null || score > cur) scores[reading] = score
        }
        fun dictBonus(reading: String): Float {
            var bonus = 0f
            if (WordList.contains(reading)) bonus += 2.0f
            bonus += ReadingDictionary.bonus(reading) * 1.2f
            if (bonus == 0f) bonus = -1.5f // 辞書にない読みは下げる
            return bonus
        }
        for ((reading, logp) in beams) {
            offer(reading, logp + dictBonus(reading))
            // 1文字だけ濁点化したバリアント
            for (i in reading.indices) {
                val variant = KanaLayout.applyDakuten(reading.substring(i, i + 1))
                if (variant == reading.substring(i, i + 1)) continue
                val replaced = reading.replaceRange(i, i + 1, variant)
                if (WordList.contains(replaced) || ReadingDictionary.contains(replaced)) {
                    offer(replaced, logp + dictBonus(replaced) - 0.8f)
                }
            }
        }
        val topReading = beams.first().first
        val rest = scores.entries
            .filter { it.key != topReading }
            .sortedByDescending { it.value }
            .take(7)
            .map { KanaCandidate(it.key, it.value, isExact = false) }
        return listOf(
            KanaCandidate(topReading, scores[topReading] ?: beams.first().second, isExact = true),
        ) + rest
    }

    private fun logSoftmax(row: FloatArray): FloatArray {
        val m = row.max()
        var sum = 0f
        for (v in row) sum += exp(v - m)
        val logSum = m + ln(sum)
        return FloatArray(row.size) { row[it] - logSum }
    }

    private fun logAdd(a: Float, b: Float): Float {
        if (a == Float.NEGATIVE_INFINITY) return b
        if (b == Float.NEGATIVE_INFINITY) return a
        val m = max(a, b)
        return m + ln(exp(a - m) + exp(b - m))
    }
}
