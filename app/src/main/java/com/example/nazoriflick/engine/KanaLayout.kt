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
    // あかさ / たなは / まやら / ゛小・わ・、。
    val keys: List<KeyDef> = listOf(
        KeyDef(0, "あ", 0, 0, "あ", "い", "う", "え", "お"),
        KeyDef(1, "か", 1, 0, "か", "き", "く", "け", "こ"),
        KeyDef(2, "さ", 2, 0, "さ", "し", "す", "せ", "そ"),
        KeyDef(3, "た", 0, 1, "た", "ち", "つ", "て", "と"),
        KeyDef(4, "な", 1, 1, "な", "に", "ぬ", "ね", "の"),
        KeyDef(5, "は", 2, 1, "は", "ひ", "ふ", "へ", "ほ"),
        KeyDef(6, "ま", 0, 2, "ま", "み", "む", "め", "も"),
        KeyDef(7, "や", 1, 2, "や", "「", "ゆ", "」", "よ"),
        KeyDef(8, "ら", 2, 2, "ら", "り", "る", "れ", "ろ"),
        KeyDef(9, "゛小", 0, 3, null, null, null, null, null, isDakutenKey = true),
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
}
