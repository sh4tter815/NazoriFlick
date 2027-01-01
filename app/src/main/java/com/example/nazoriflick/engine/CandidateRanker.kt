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
 * - 本線（強い証拠のみ）と軌跡通り（弱い通過文字も含む）は必ず候補に残す。
 * - 弱い通過文字は挿入代替として扱う。証拠が弱いほど挿入ペナルティが大きく、
 *   辞書に覆されやすい（さま/かなや の順位が滞留の強さで入れ替わる）。
 * - 編集操作: 削除（挿入誤認の取り消し）・置換（同行の母音違い/隣接行）・
 *   挿入（取りこぼし補完）・小書き圧縮（しよ→しょ、つ→っ等）・
 *   濁点/半濁点/小文字の複数箇所同時補正（はしよ→ばしょ等）を生成し、
 *   Mozc読み辞書＋手書き単語リストのボーナスで順位付けする。
 * - 辞書照合は「バリアント生成→ハッシュ照合」方式。数十万件の辞書でも高速。
 */
object CandidateRanker {

    // 仮名→(キーindex, 方向)。置換コスト計算用。
    private val kanaPos: Map<String, Pair<Int, FlickDirection>> = buildMap {
        for (key in KanaLayout.keys) {
            if (key.isDakutenKey) continue
            for (dir in FlickDirection.values()) {
                val kana = key.kana(dir) ?: continue
                if (kana.length == 1 && kana !in this) put(kana, key.index to dir)
            }
        }
    }

    private val allKana: List<String> = kanaPos.keys.toList()

    private val smallMap: Map<Char, Char> = mapOf(
        'や' to 'ゃ', 'ゆ' to 'ゅ', 'よ' to 'ょ',
        'あ' to 'ぁ', 'い' to 'ぃ', 'う' to 'ぅ', 'え' to 'ぇ', 'お' to 'ぉ',
        'つ' to 'っ', 'わ' to 'ゎ',
    )
    private val largeMap: Map<Char, Char> = smallMap.entries.associate { (k, v) -> v to k }
    private val iRow: Set<Char> = "きしちにひみりぎじぢびぴ".toSet()

    fun rank(
        evidence: List<EvidenceKana>,
        weak: List<WeakKana> = emptyList(),
        limit: Int = 8,
    ): List<KanaCandidate> {
        if (evidence.isEmpty() && weak.isEmpty()) return emptyList()
        val base = evidence.joinToString("") { it.kana }
        val exact = insertWeak(base, weak, weak.indices.toSet())
        val scores = mutableMapOf<String, Float>()

        fun offer(reading: String, score: Float) {
            if (reading.isEmpty()) return
            val current = scores[reading]
            if (current == null || score > current) scores[reading] = score
        }

        // 軌跡証拠の重みを辞書ボーナスより大きくし、生読みに近い候補を
        // 原則上位に置く。辞書語は編集距離が近い場合だけ浮上する。
        val evidenceBonus = evidence.sumOf { it.strength.toDouble() }.toFloat() * 0.85f

        // 辞書に存在する読みを優先する。辞書にない生読みは候補に残すが
        // 順位は辞書語の下にする（固有名詞・未知語のため削除はしない）。
        // 助詞終わり（これは等）は語幹が辞書にあれば辞書語として扱う
        fun inDictionary(reading: String): Boolean {
            if (WordList.contains(reading)) return true
            if (reading.length >= 2 && reading.last() in "はへを") {
                return WordList.contains(reading.dropLast(1))
            }
            return false
        }

        fun offerWithBonus(reading: String, penalty: Float, evBonus: Float = evidenceBonus) {
            val dictBoost = if (inDictionary(reading)) 1.1f else -0.85f
            // 生読みと完全一致する辞書語は原則先頭付近に置く
            // （これは が からは 等の下に沈まないように）
            val exactBonus = if (reading == base && inDictionary(reading)) 1.8f else 0f
            // 短縮候補の過剰優遇防止（はんのう→はあ級）: 本線より短い候補は
            // 1文字ごとに重く、2文字以上短い場合はさらに重くする。
            val shortBy = base.length - reading.length
            val shortPenalty = when {
                shortBy <= 0 -> 0f
                shortBy == 1 -> 0.9f
                else -> 0.9f + (shortBy - 1) * 1.6f
            }
            offer(
                reading,
                evBonus + min(WordList.bonus(reading), 2.2f) * 0.7f + dictBoost + exactBonus -
                    penalty - shortPenalty,
            )
        }

        // 本線と軌跡通りは必ず残す
        offerWithBonus(base, 0f)
        if (exact != base) {
            // 弱い文字を全部入れるペナルティ（弱いほど大きい）
            val penalty = weak.sumOf { (1.0 - it.strength).toDouble() }.toFloat() * 0.9f
            val weakBonus = weak.sumOf { it.strength.toDouble() }.toFloat() * 0.5f
            offerWithBonus(exact, penalty, evidenceBonus + weakBonus)
        }

        // 弱い文字の部分挿入（通過候補の一部だけ本物だった場合）
        if (weak.size in 2..4) {
            val subsets = (1 until (1 shl weak.size)).map { mask ->
                weak.indices.filter { mask and (1 shl it) != 0 }.toSet()
            }
            for (subset in subsets) {
                if (subset.size == weak.size) continue
                val variant = insertWeak(base, weak, subset)
                val penalty = subset.sumOf { (1.0 - weak[it].strength).toDouble() }.toFloat() * 0.9f
                offerWithBonus(variant, penalty)
            }
        }

        // 強い文字の削除（証拠が弱めのものほど落としやすい）
        for (i in evidence.indices) {
            val variant = evidence.filterIndexed { idx, _ -> idx != i }
                .joinToString("") { it.kana }
            offerWithBonus(variant, evidence[i].strength * 1.4f + if (evidence[i].kana in listOf("ん", "っ")) 0.9f else 0f)
        }
        val droppable = evidence.indices.filter { evidence[it].strength < 0.7f }
        for (a in droppable.indices) {
            for (b in a + 1 until droppable.size) {
                val drop = setOf(droppable[a], droppable[b])
                val variant = evidence.filterIndexed { idx, _ -> idx !in drop }
                    .joinToString("") { it.kana }
                // 2文字削除（挿入誤認2件の取り消し、こんゆにちねは→こんにちは等）
                // は頻出語に届くようペナルティを抑える。置換系は従来通り重く、
                // 遠い頻出語への過補正には戻さない
                val penalty = drop.sumOf { evidence[it].strength.toDouble() }.toFloat() * 1.25f
                offerWithBonus(variant, penalty)
            }
        }

        // 小書き圧縮・展開（しよ→しょ、つ→っ、しょ→しよ等）
        for (seed in listOf(base, exact).distinct()) {
            for (variant in compressionVariants(seed)) {
                offerWithBonus(variant, 0.45f)
            }
        }

        // 濁点・半濁点・小文字の辞書補正（はしよ→ばしょ、しようりやく→しょうりゃく）。
        // なぞりでは゛小キーへ向かわず清音・大文字で打ち、複数箇所同時の
        // 修飾バリアントを生成して辞書にある読みだけ残す。
        // ペナルティは1箇所あたり軽くし、辞書語が先頭に来るバランスにする。
        // 生読み自体が辞書語の場合は完全一致ボーナスで生読みが守られる。
        val dictionaryOffered = mutableSetOf<String>()
        for (seed in listOf(base, exact).distinct()) {
            for ((variant, penalty) in modifierVariants(seed)) {
                if (inDictionary(variant)) {
                    dictionaryOffered.add(variant)
                    offerWithBonus(variant, penalty)
                }
            }
        }

        // 子音ベース母音バリアント: 行は主信号、フリック方向は弱い証拠。
        // 同じ行の全母音を候補とし、方向ベクトルとの一致度（cos×強さ）で
        // スコア差をつける。変位が小さい位置ほど母音変更ペナルティが小さく、
        // 辞書頻度が母音を決める。ア段タップは強い証拠として変更を重くする。
        fun vowelAgreement(ev: EvidenceKana, dir: FlickDirection): Float {
            if (ev.isADanTap) return if (dir == FlickDirection.CENTER) 1f else -1f
            // わ行はを/ん/ー/わの特殊配置。んのつもりで右へ動かすことが
            // あるため、右方向の証拠でもんにスコアを与える
            if (ev.keyIndex == 10) {
                val kana = KanaLayout.keys[ev.keyIndex].kana(dir)
                if (kana == "ん") {
                    val up = -ev.dirY * ev.dirStrength
                    val right = ev.dirX * ev.dirStrength
                    return max(up, right * 0.85f)
                }
                if (kana == "ー") {
                    // 長音は右フリックが明確な場合だけ強く評価する
                    return ev.dirX * ev.dirStrength - 0.25f
                }
            }
            val unit = when (dir) {
                FlickDirection.CENTER -> return (1.2f - ev.dirStrength) * 0.6f
                FlickDirection.LEFT -> -1f to 0f
                FlickDirection.RIGHT -> 1f to 0f
                FlickDirection.UP -> 0f to -1f
                FlickDirection.DOWN -> 0f to 1f
            }
            return (ev.dirX * unit.first + ev.dirY * unit.second) * ev.dirStrength
        }
        val vowelOptions: List<List<Pair<String, Float>>> = evidence.map { ev ->
            val key = KanaLayout.keys[ev.keyIndex]
            FlickDirection.values().mapNotNull { dir ->
                val kana = key.kana(dir) ?: return@mapNotNull null
                if (kana.length != 1 || kana == ev.kana) return@mapNotNull null
                // 元の母音との一致度差がペナルティ。方向が弱いほど差が小さい
                val origDir = FlickDirection.values().firstOrNull { key.kana(it) == ev.kana }
                val origAgreement = origDir?.let { vowelAgreement(ev, it) } ?: 0f
                // 方向証拠は全体的に弱め。母音決定は辞書頻度・文脈を優先する
                val penalty = (origAgreement - vowelAgreement(ev, dir)) * 0.45f + 0.12f
                kana to penalty
            }
        }
        // 1箇所・2箇所の母音変更を生成（辞書照合はofferWithBonus側）
        for (i in evidence.indices) {
            for ((kana, penalty) in vowelOptions[i]) {
                val chars = evidence.map { it.kana }.toMutableList()
                chars[i] = kana
                offerWithBonus(chars.joinToString(""), penalty)
            }
        }
        for (i in evidence.indices) {
            for (j in i + 1 until evidence.size) {
                for ((kanaI, penaltyI) in vowelOptions[i]) {
                    for ((kanaJ, penaltyJ) in vowelOptions[j]) {
                        val chars = evidence.map { it.kana }.toMutableList()
                        chars[i] = kanaI
                        chars[j] = kanaJ
                        offerWithBonus(chars.joinToString(""), penaltyI + penaltyJ)
                    }
                }
            }
        }

        // 方向証拠が弱いセグメント3箇所のア段化（さかさま等の
        // ア段連続でタップがフリック化した場合の救済）
        val weakDir = evidence.indices.filter { !evidence[it].isADanTap && evidence[it].dirStrength < 0.55f }
        if (weakDir.size >= 3) {
            for (a in weakDir.indices) for (b in a + 1 until weakDir.size) for (c in b + 1 until weakDir.size) {
                val idx = listOf(weakDir[a], weakDir[b], weakDir[c])
                val chars = evidence.map { it.kana }.toMutableList()
                var penalty = 0f
                var ok = true
                for (i in idx) {
                    val center = KanaLayout.keys[evidence[i].keyIndex].kana(FlickDirection.CENTER)
                    if (center == null || center.length != 1) { ok = false; break }
                    chars[i] = center
                    penalty += vowelOptions[i].firstOrNull { it.first == center }?.second ?: 0.3f
                }
                if (ok) offerWithBonus(chars.joinToString(""), penalty)
            }
        }

        // 編集バリアント生成→辞書照合（置換・挿入・削除・転置）
        // 本線・軌跡通り・圧縮形に加え、1文字削除形も種にする。
        // 削除＋置換の複合（このへ→これは等）を拾うため。
        val seeds = mutableListOf<Pair<String, Float>>()
        seeds.add(base to 0f)
        if (exact != base) seeds.add(exact to 0f)
        for (variant in compressionVariants(base)) seeds.add(variant to 0.45f)
        if (base.length in 3..10) {
            for (i in base.indices) {
                seeds.add(base.removeRange(i, i + 1) to 0.55f)
            }
        }
        for ((seed, seedPenalty) in seeds.distinctBy { it.first }) {
            for ((variant, cost) in editVariants(seed)) {
                if (WordList.contains(variant)) {
                    dictionaryOffered.add(variant)
                    offerWithBonus(variant, (cost + seedPenalty) * 1.15f)
                } else if (seed.length in 3..8) {
                    // 削除＋2編集の複合（このんにと→こんにちは等）。
                    // 2段目は置換のみに絞り、総コスト上限で遠い語を弾く。
                    for ((variant2, cost2) in substitutionVariants(variant)) {
                        val total = seedPenalty + cost + cost2
                        if (total <= 2.6f && WordList.contains(variant2)) {
                            dictionaryOffered.add(variant2)
                            offerWithBonus(variant2, total * 1.15f)
                        }
                    }
                }
            }
        }
        // 手書き単語リストとの重み付き編集距離（辞書未ロード時や断片向け）
        // 編集距離の上限は読み長に対する割合で制限する
        // （おとへしき→あたらしい のような遠い頻出語を浮上させない）
        val distCap = max(1.0f, base.length * 0.3f)
        for (word in WordList.words) {
            if (abs(word.length - base.length) > 2) continue
            val dist = weightedEditDistance(base, word)
            if (dist in 0.01f..distCap) {
                offerWithBonus(word, dist * 1.3f)
            }
        }

        val sorted = scores.entries
            .map { (reading, score) -> KanaCandidate(reading, score, reading == exact) }
            .sortedWith(compareByDescending<KanaCandidate> { it.score }.thenBy { abs(it.reading.length - base.length) })

        val top = sorted.take(limit).toMutableList()
        if (top.none { it.isExact }) {
            sorted.firstOrNull { it.isExact }?.let { top.add(it) }
        }
        if (top.none { it.reading == base }) {
            sorted.firstOrNull { it.reading == base }?.let { top.add(it) }
        }
        // 辞書語の最上位は必ず候補に残す（2文字削除で届く頻出語を落とさない）
        if (top.none { it.reading in dictionaryOffered }) {
            sorted.firstOrNull { it.reading in dictionaryOffered }?.let { top.add(it) }
        }
        return top
    }

    /** 弱い文字のうち subset だけを本線に挿入した読み。 */
    private fun insertWeak(base: String, weak: List<WeakKana>, subset: Set<Int>): String {
        if (subset.isEmpty()) return base
        val chars = base.map { it.toString() }.toMutableList()
        val chosen = weak.filterIndexed { idx, _ -> idx in subset }
            .sortedBy { it.insertIndex }
        var offset = 0
        for (w in chosen) {
            val idx = (w.insertIndex + offset).coerceIn(0, chars.size)
            chars.add(idx, w.kana)
            offset++
        }
        return chars.joinToString("")
    }

    /**
     * 小書き圧縮・展開のバリアント。
     * - 拗音: イ段+やゆよ → イ段+ゃゅょ（しよ→しょ）
     * - 促音・小書き: つ→っ、や→ゃ等（単独置換）
     * - 展開: ゃ→や、っ→つ等
     */
    fun compressionVariants(reading: String): List<String> {
        val out = mutableSetOf<String>()
        // 全箇所同時圧縮（拗音）
        val sb = StringBuilder()
        var i = 0
        var changed = false
        while (i < reading.length) {
            val c = reading[i]
            if (c in iRow && i + 1 < reading.length && reading[i + 1] in "やゆよ") {
                sb.append(c).append(smallMap[reading[i + 1]])
                i += 2
                changed = true
            } else {
                sb.append(c)
                i++
            }
        }
        if (changed) out.add(sb.toString())
        // 1箇所だけの圧縮・展開
        for (j in reading.indices) {
            val c = reading[j]
            smallMap[c]?.let { small ->
                // 促音は後ろに子音仮名がある場合のみ
                if (c != 'つ' || j + 1 < reading.length) {
                    out.add(reading.substring(0, j) + small + reading.substring(j + 1))
                }
            }
            largeMap[c]?.let { large ->
                out.add(reading.substring(0, j) + large + reading.substring(j + 1))
            }
        }
        out.remove(reading)
        return out.toList()
    }

    /**
     * 濁点・半濁点・小文字化と拗音合体の複数箇所同時バリアント。
     * 変更は最大3箇所（長い読みは2箇所）まで。辞書照合は呼び出し側で行い、
     * 辞書にある読みだけが候補になるため生成爆発は候補側に波及しない。
     * 戻り値は (読み, ペナルティ)。未変更の読みは含まない。
     */
    fun modifierVariants(reading: String): List<Pair<String, Float>> {
        if (reading.length < 2) return emptyList()
        val maxChanges = if (reading.length > 12) 2 else 3
        val out = mutableMapOf<String, Float>()
        fun recurse(pos: Int, changes: Int, penalty: Float, sb: StringBuilder) {
            if (out.size > 6000) return
            if (pos >= reading.length) {
                if (changes > 0) {
                    val variant = sb.toString()
                    val current = out[variant]
                    if (current == null || penalty < current) out[variant] = penalty
                }
                return
            }
            val c = reading[pos]
            // そのまま
            sb.append(c)
            recurse(pos + 1, changes, penalty, sb)
            sb.deleteCharAt(sb.lastIndex)
            if (changes >= maxChanges) return
            // 拗音合体（しよ→しょ）
            if (c in iRow && pos + 1 < reading.length && reading[pos + 1] in "やゆよ") {
                sb.append(c).append(smallMap[reading[pos + 1]])
                recurse(pos + 2, changes + 1, penalty + 0.15f, sb)
                sb.delete(sb.length - 2, sb.length)
            }
            // 濁点・半濁点・小文字化
            for (variant in KanaLayout.modifierVariants(c.toString())) {
                sb.append(variant)
                recurse(pos + 1, changes + 1, penalty + 0.18f, sb)
                sb.delete(sb.length - variant.length, sb.length)
            }
        }
        recurse(0, 0, 0f, StringBuilder())
        out.remove(reading)
        return out.entries.map { it.key to it.value }
    }

    /**
     * 編集距離1のバリアントとコスト。
     * 置換は同行・隣接行を安く、挿入（取りこぼし補完）は全仮名を試す。
     */
    private fun editVariants(seed: String): List<Pair<String, Float>> {
        val out = mutableListOf<Pair<String, Float>>()
        // 削除
        for (i in seed.indices) {
            out.add(seed.removeRange(i, i + 1) to 0.8f)
        }
        // 転置
        for (i in 0 until seed.length - 1) {
            val chars = seed.toCharArray()
            val tmp = chars[i]; chars[i] = chars[i + 1]; chars[i + 1] = tmp
            out.add(String(chars) to 0.7f)
        }
        // 置換（同行の他母音・隣接行の同母音・濁点違いを優先）
        for (i in seed.indices) {
            val orig = seed[i].toString()
            val pos = kanaPos[orig]
            val replacements = mutableSetOf<String>()
            if (pos != null) {
                val key = KanaLayout.keys[pos.first]
                for (dir in FlickDirection.values()) {
                    key.kana(dir)?.let { if (it.length == 1) replacements.add(it) }
                }
                for (other in KanaLayout.keys) {
                    if (other.isDakutenKey) continue
                    val manhattan = abs(other.col - key.col) + abs(other.row - key.row)
                    if (manhattan == 1) {
                        other.kana(pos.second)?.let { if (it.length == 1) replacements.add(it) }
                    }
                }
            }
            KanaLayout.dakutenVariant(orig)?.let { replacements.add(it) }
            replacements.addAll(KanaLayout.modifierVariants(orig))
            smallMap[seed[i]]?.let { replacements.add(it.toString()) }
            largeMap[seed[i]]?.let { replacements.add(it.toString()) }
            replacements.remove(orig)
            for (rep in replacements) {
                val cost = substitutionCost(orig, rep)
                out.add(seed.substring(0, i) + rep + seed.substring(i + 1) to cost)
            }
        }
        // 挿入（取りこぼし補完）。長すぎる場合は制限する
        if (seed.length <= 10) {
            for (i in 0..seed.length) {
                for (kana in allKana) {
                    out.add(seed.substring(0, i) + kana + seed.substring(i) to 0.85f)
                }
            }
        }
        return out
    }

    /** 置換のみのバリアント（2段編集の2段目用）。 */
    private fun substitutionVariants(seed: String): List<Pair<String, Float>> {
        val out = mutableListOf<Pair<String, Float>>()
        for (i in seed.indices) {
            val orig = seed[i].toString()
            val pos = kanaPos[orig] ?: continue
            val key = KanaLayout.keys[pos.first]
            val replacements = mutableSetOf<String>()
            for (dir in FlickDirection.values()) {
                key.kana(dir)?.let { if (it.length == 1) replacements.add(it) }
            }
            for (other in KanaLayout.keys) {
                if (other.isDakutenKey) continue
                val manhattan = abs(other.col - key.col) + abs(other.row - key.row)
                if (manhattan == 1) {
                    other.kana(pos.second)?.let { if (it.length == 1) replacements.add(it) }
                }
            }
            KanaLayout.dakutenVariant(orig)?.let { replacements.add(it) }
            replacements.addAll(KanaLayout.modifierVariants(orig))
            smallMap[seed[i]]?.let { replacements.add(it.toString()) }
            largeMap[seed[i]]?.let { replacements.add(it.toString()) }
            replacements.remove(orig)
            for (rep in replacements) {
                out.add(
                    seed.substring(0, i) + rep + seed.substring(i + 1) to
                        substitutionCost(orig, rep),
                )
            }
        }
        return out
    }

    /** 置換コスト。同行<隣接行同母音<隣接行<その他。 */
    private fun substitutionCost(a: String, b: String): Float {
        if (a == b) return 0f
        if (KanaLayout.dakutenVariant(a) == b) return 0.3f
        if (b in KanaLayout.modifierVariants(a)) return 0.3f
        if (a.length == 1 && b.length == 1) {
            if (smallMap[a[0]] == b[0] || largeMap[a[0]] == b[0]) return 0.3f
        }
        val pa = kanaPos[a] ?: return 1.0f
        val pb = kanaPos[b] ?: return 1.0f
        if (pa.first == pb.first) return 0.45f
        val ka = KanaLayout.keys[pa.first]
        val kb = KanaLayout.keys[pb.first]
        val manhattan = abs(ka.col - kb.col) + abs(ka.row - kb.row)
        return when {
            manhattan == 1 && pa.second == pb.second -> 0.55f
            manhattan == 1 -> 0.75f
            else -> 1.0f
        }
    }

    private fun weightedEditDistance(a: String, b: String): Float {
        val dp = Array(a.length + 1) { FloatArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i * 0.8f
        for (j in 0..b.length) dp[0][j] = j * 0.8f
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val sub = dp[i - 1][j - 1] +
                    substitutionCost(a[i - 1].toString(), b[j - 1].toString())
                dp[i][j] = min(min(dp[i - 1][j] + 0.8f, dp[i][j - 1] + 0.8f), sub)
            }
        }
        return max(dp[a.length][b.length], 0f)
    }
}
