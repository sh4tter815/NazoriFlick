package com.example.nazoriflick.engine

/**
 * GODAN配列（Google日本語入力由来）の1キー定義。
 * col/row はGODAN格子上の位置（0=母音列、1..2=子音列、row 0..4）。
 * letter はローマ字1文字。区切キーは letter=null。
 */
data class GodanKeyDef(
    val index: Int,
    val label: String,
    val col: Int,
    val row: Int,
    val letter: Char?,
    val hint: String,
    val isSeparator: Boolean = false,
) {
    val isVowel: Boolean get() = letter != null && letter in "AIUEO"
}

/**
 * GODAN標準配置（Google日本語入力ヘルプ準拠）:
 * 左列に母音 A I U E O、中央列に K S T N W、右列に H M Y R、
 * 右下は空きセルなので区切キー（単語区切り）を置く。
 *
 *   A K H
 *   I S M
 *   U T Y
 *   E N R
 *   O W 区切
 */
object GodanLayout {
    val keys: List<GodanKeyDef> = listOf(
        GodanKeyDef(0, "A", 0, 0, 'A', "あ"),
        GodanKeyDef(1, "K", 1, 0, 'K', "か行"),
        GodanKeyDef(2, "H", 2, 0, 'H', "は行"),
        GodanKeyDef(3, "I", 0, 1, 'I', "い"),
        GodanKeyDef(4, "S", 1, 1, 'S', "さ行"),
        GodanKeyDef(5, "M", 2, 1, 'M', "ま行"),
        GodanKeyDef(6, "U", 0, 2, 'U', "う"),
        GodanKeyDef(7, "T", 1, 2, 'T', "た行"),
        GodanKeyDef(8, "Y", 2, 2, 'Y', "や行"),
        GodanKeyDef(9, "E", 0, 3, 'E', "え"),
        GodanKeyDef(10, "N", 1, 3, 'N', "な行・ん"),
        GodanKeyDef(11, "R", 2, 3, 'R', "ら行"),
        GodanKeyDef(12, "O", 0, 4, 'O', "お"),
        GodanKeyDef(13, "W", 1, 4, 'W', "わ・を"),
        GodanKeyDef(14, "区切", 2, 4, null, "", isSeparator = true),
    )

    fun keyAt(col: Int, row: Int): GodanKeyDef? =
        keys.firstOrNull { it.col == col && it.row == row }

    fun isVowel(letter: Char): Boolean = letter in "AIUEO"

    // 子音→母音順（A I U E O）の仮名表。清音のみで、濁点・半濁点は辞書補正に任せる。
    private val kanaTable: Map<Char, List<String>> = mapOf(
        'K' to listOf("か", "き", "く", "け", "こ"),
        'S' to listOf("さ", "し", "す", "せ", "そ"),
        'T' to listOf("た", "ち", "つ", "て", "と"),
        'N' to listOf("な", "に", "ぬ", "ね", "の"),
        'H' to listOf("は", "ひ", "ふ", "へ", "ほ"),
        'M' to listOf("ま", "み", "む", "め", "も"),
        'Y' to listOf("や", "い", "ゆ", "え", "よ"),
        'R' to listOf("ら", "り", "る", "れ", "ろ"),
        'W' to listOf("わ", "うぃ", "う", "うぇ", "を"),
    )

    private val vowelKana: Map<Char, String> = mapOf(
        'A' to "あ", 'I' to "い", 'U' to "う", 'E' to "え", 'O' to "お",
    )

    // 拗音のイ段仮名（子音+Y+母音）。Y単独はや行として扱う。
    private val yoonBase: Map<Char, String> = mapOf(
        'K' to "き", 'S' to "し", 'T' to "ち", 'N' to "に",
        'H' to "ひ", 'M' to "み", 'R' to "り",
    )

    private val smallY: Map<Char, String> = mapOf(
        'A' to "ゃ", 'U' to "ゅ", 'O' to "ょ",
    )

    /** 子音+母音の仮名。未知の組み合わせはnull。 */
    fun kanaOf(consonant: Char, vowel: Char): String? {
        val row = kanaTable[consonant] ?: return null
        val idx = "AIUEO".indexOf(vowel)
        return if (idx in row.indices) row[idx] else null
    }

    fun vowelKanaOf(vowel: Char): String? = vowelKana[vowel]

    /** 子音+Y+母音の拗音（きゃ等）。対応がなければnull。 */
    fun yoonOf(consonant: Char, vowel: Char): String? {
        val base = yoonBase[consonant] ?: return null
        val small = smallY[vowel] ?: return null
        return base + small
    }
}
