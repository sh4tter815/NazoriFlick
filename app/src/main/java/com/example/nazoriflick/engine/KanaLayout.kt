package com.example.nazoriflick.engine

/** フリック方向。CENTER=ア段（タップ）、LEFT=イ段、UP=ウ段、RIGHT=エ段、DOWN=オ段。 */
enum class FlickDirection { CENTER, LEFT, UP, RIGHT, DOWN }

/**
 * テンキーの1キー分の定義。
 * col/row はキーボード格子上の位置（かなキーは0..2列、機能キーは3列目で別扱い）。
 */
data class KeyDef(
    val index: Int,
    val label: String,
    val col: Int,
    val row: Int,
    val center: String?,
    val left: String?,
    val up: String?,
    val right: String?,
    val down: String?,
    val isDakutenKey: Boolean = false,
) {
    fun kana(direction: FlickDirection): String? = when (direction) {
        FlickDirection.CENTER -> center
        FlickDirection.LEFT -> left
        FlickDirection.UP -> up
        FlickDirection.RIGHT -> right
        FlickDirection.DOWN -> down
    }

    /** キー下に小さく出すフリック先の表示。 */
    val hint: String
        get() = listOfNotNull(left, up, right, down).distinct().joinToString(" ")
}

object KanaLayout {
    // あかさ / たなは / まやら / 区切（旧゛小）・わ・、。
    val keys: List<KeyDef> = listOf(
        KeyDef(0, "あ", 0, 0, "あ", "い", "う", "え", "お"),
        KeyDef(1, "か", 1, 0, "か", "き", "く", "け", "こ"),
        KeyDef(2, "さ", 2, 0, "さ", "し", "す", "せ", "そ"),
        KeyDef(3, "た", 0, 1, "た", "ち", "つ", "て", "と"),
        KeyDef(4, "な", 1, 1, "な", "に", "ぬ", "ね", "の"),
        KeyDef(5, "は", 2, 1, "は", "ひ", "ふ", "へ", "ほ"),
        KeyDef(6, "ま", 0, 2, "ま", "み", "む", "め", "も"),
        KeyDef(7, "や", 1, 2, "や", "ゃ", "ゆ", "」", "よ"),
        KeyDef(8, "ら", 2, 2, "ら", "り", "る", "れ", "ろ"),
        KeyDef(9, "区切", 0, 3, null, null, null, null, null, isDakutenKey = true),
        KeyDef(10, "わ", 1, 3, "わ", "を", "ん", "ー", "わ"),
        KeyDef(11, "、。", 2, 3, "、", "。", "？", "！", "…"),
    )

    fun keyAt(col: Int, row: Int): KeyDef? = keys.firstOrNull { it.col == col && it.row == row }

    /** 濁点・半濁点・小書きの循環。゛小キーで直前文字に適用する。 */
    private val dakutenCycle: Map<String, String> = mapOf(
        "か" to "が", "が" to "か",
        "き" to "ぎ", "ぎ" to "き",
        "く" to "ぐ", "ぐ" to "く",
        "け" to "げ", "げ" to "け",
        "こ" to "ご", "ご" to "こ",
        "さ" to "ざ", "ざ" to "さ",
        "し" to "じ", "じ" to "し",
        "す" to "ず", "ず" to "す",
        "せ" to "ぜ", "ぜ" to "せ",
        "そ" to "ぞ", "ぞ" to "そ",
        "た" to "だ", "だ" to "た",
        "ち" to "ぢ", "ぢ" to "ち",
        "つ" to "づ", "づ" to "っ", "っ" to "つ",
        "て" to "で", "で" to "て",
        "と" to "ど", "ど" to "と",
        "は" to "ば", "ば" to "ぱ", "ぱ" to "は",
        "ひ" to "び", "び" to "ぴ", "ぴ" to "ひ",
        "ふ" to "ぶ", "ぶ" to "ぷ", "ぷ" to "ふ",
        "へ" to "べ", "べ" to "ぺ", "ぺ" to "へ",
        "ほ" to "ぼ", "ぼ" to "ぽ", "ぽ" to "ほ",
        "や" to "ゃ", "ゃ" to "や",
        "ゆ" to "ゅ", "ゅ" to "ゆ",
        "よ" to "ょ", "ょ" to "よ",
        "あ" to "ぁ", "ぁ" to "あ",
        "い" to "ぃ", "ぃ" to "い",
        "う" to "ぅ", "ぅ" to "う",
        "え" to "ぇ", "ぇ" to "え",
        "お" to "ぉ", "ぉ" to "お",
        "わ" to "ゎ", "ゎ" to "わ",
    )

    fun applyDakuten(kana: String): String = dakutenCycle[kana] ?: kana

    fun dakutenVariant(kana: String): String? = dakutenCycle[kana]

    /**
     * 候補補正用の前方バリアント（濁点化・半濁点化・小文字化）。
     * なぞりでは゛小キーへ向かわず清音・大文字のまま打ち、
     * 辞書補正で ばしょ／しょうりゃく 等へ寄せるための変換表。
     * 循環表と違い、は→ば と は→ぱ の両方、つ→っ（づではなく促音）を返す。
     */
    private val modifierMap: Map<String, List<String>> = mapOf(
        "か" to listOf("が"), "き" to listOf("ぎ"), "く" to listOf("ぐ"),
        "け" to listOf("げ"), "こ" to listOf("ご"),
        "さ" to listOf("ざ"), "し" to listOf("じ"), "す" to listOf("ず"),
        "せ" to listOf("ぜ"), "そ" to listOf("ぞ"),
        "た" to listOf("だ"), "ち" to listOf("ぢ"), "つ" to listOf("づ", "っ"),
        "て" to listOf("で"), "と" to listOf("ど"),
        "は" to listOf("ば", "ぱ"), "ひ" to listOf("び", "ぴ"),
        "ふ" to listOf("ぶ", "ぷ"), "へ" to listOf("べ", "ぺ"),
        "ほ" to listOf("ぼ", "ぽ"),
        "や" to listOf("ゃ"), "ゆ" to listOf("ゅ"), "よ" to listOf("ょ"),
        "あ" to listOf("ぁ"), "い" to listOf("ぃ"), "う" to listOf("ぅ"),
        "え" to listOf("ぇ"), "お" to listOf("ぉ"), "わ" to listOf("ゎ"),
    )

    fun modifierVariants(kana: String): List<String> = modifierMap[kana] ?: emptyList()
}
