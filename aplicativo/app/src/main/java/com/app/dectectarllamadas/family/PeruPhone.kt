package com.app.dectectarllamadas.family

/**
 * Phone numbers are stored as international digits only (e.g. `51987654321`), the format
 * the WhatsApp gateway expects. Peru mobiles are 9 digits starting with 9.
 */
object PeruPhone {
    private const val PERU = "51"
    private val SEPARATORS = Regex("[\\s\\-().]")

    fun normalize(input: String): String? {
        var text = input.replace(SEPARATORS, "")
        val international = text.startsWith("+") || text.startsWith("00")
        text = when {
            text.startsWith("+") -> text.substring(1)
            text.startsWith("00") -> text.substring(2)
            else -> text
        }
        if (text.isEmpty() || !text.all { it in '0'..'9' }) return null
        return when {
            text.startsWith(PERU) && (international || text.length == 11) ->
                text.takeIf { isPeruMobile(it.substring(2)) }
            international -> text.takeIf { it.length in 8..15 && it[0] != '0' }
            isPeruMobile(text) -> PERU + text
            else -> null
        }
    }

    private fun isPeruMobile(local: String) = local.length == 9 && local[0] == '9'

    /** `51987654321` -> `+51 987 654 321`; other countries -> `+<digits>`. */
    fun format(digits: String): String =
        if (digits.length == 11 && digits.startsWith(PERU))
            "+51 ${digits.substring(2, 5)} ${digits.substring(5, 8)} ${digits.substring(8)}"
        else "+$digits"

    /** Short local form for Peru mobiles (`987 654 321`), international form otherwise. */
    fun formatLocal(digits: String): String =
        if (digits.length == 11 && digits.startsWith(PERU)) format(digits).removePrefix("+51 ") else format(digits)

    /** Best-effort display of a raw caller number; unknown shapes are shown as received. */
    fun display(raw: String): String = normalize(raw)?.let(::format) ?: raw.trim()

    fun displayLocal(raw: String): String = normalize(raw)?.let(::formatLocal) ?: raw.trim()
}
