package com.app.dectectarllamadas.context.fraud

import java.text.Normalizer

/**
 * One normalized word of an ASR fragment.
 * [text]: lowercase, diacritics removed (ñ→n). [fold]: phonetic key for fuzzy comparison.
 * [start]/[end]: UTF-16 offsets into the ORIGINAL raw text. [clause]: local clause index.
 */
internal data class FraudToken(val text: String, val fold: String, val start: Int, val end: Int, val clause: Int)

internal object FraudTextNormalizer {
    /** Strong punctuation closes a clause; commas and colons do not (colons introduce reported speech). */
    private const val CLAUSE_PUNCTUATION = ".;?!¿¡\n…"
    /** Contrastive connectors open a new clause: "no te pido X, pero dime Y". */
    private val CLAUSE_BREAK_WORDS = setOf("pero", "sino", "aunque")

    /** Lowercase and strip diacritics; ñ becomes n. Length may differ from input. */
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) appendNormalized(c, sb)
        return sb.toString()
    }

    private fun appendNormalized(c: Char, sb: StringBuilder) {
        if (c.code < 128) { sb.append(c.lowercaseChar()); return }
        if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) return
        for (d in Normalizer.normalize(c.toString(), Normalizer.Form.NFD)) {
            if (Character.getType(d) != Character.NON_SPACING_MARK.toInt()) sb.append(d.lowercaseChar())
        }
    }

    fun tokenize(raw: String): List<FraudToken> {
        val tokens = ArrayList<FraudToken>()
        var clause = 0
        var tokensInClause = 0
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (Character.isLetterOrDigit(c)) {
                val start = i
                val sb = StringBuilder()
                while (i < raw.length && (Character.isLetterOrDigit(raw[i]) ||
                        Character.getType(raw[i]) == Character.NON_SPACING_MARK.toInt())) {
                    appendNormalized(raw[i], sb); i++
                }
                val text = sb.toString()
                if (text.isEmpty()) continue
                if (text in CLAUSE_BREAK_WORDS && tokensInClause > 0) { clause++; tokensInClause = 0 }
                tokens += FraudToken(text, phoneticFold(text), start, i, clause)
                tokensInClause++
            } else {
                if (c in CLAUSE_PUNCTUATION && tokensInClause > 0) { clause++; tokensInClause = 0 }
                i++
            }
        }
        return tokens
    }

    /**
     * Spanish phonetic key tolerant to typical ASR/orthographic confusions:
     * b/v(/w), z & soft c → s, qu/hard c → k, ll → y, silent h, soft g → j, final y → i, doubled letters.
     */
    fun phoneticFold(input: String): String {
        val x = normalize(input)
        val sb = StringBuilder(x.length)
        var i = 0
        while (i < x.length) {
            val c = x[i]
            val n = x.getOrNull(i + 1)
            val n2 = x.getOrNull(i + 2)
            when {
                c == 'c' && n == 'h' -> { sb.append('x'); i++ }
                c == 'h' -> Unit
                c == 'q' && n == 'u' && (n2 == 'e' || n2 == 'i') -> { sb.append('k'); i++ }
                c == 'q' -> sb.append('k')
                c == 'c' && (n == 'e' || n == 'i') -> sb.append('s')
                c == 'c' -> sb.append('k')
                c == 'z' -> sb.append('s')
                c == 'v' || c == 'w' -> sb.append('b')
                c == 'l' && n == 'l' -> { sb.append('y'); i++ }
                c == 'g' && n == 'u' && (n2 == 'e' || n2 == 'i') -> { sb.append('g'); i++ }
                c == 'g' && (n == 'e' || n == 'i') -> sb.append('j')
                c == 'y' && i > 0 && (n == null || !n.isLetter()) -> sb.append('i')
                else -> sb.append(c)
            }
            i++
        }
        val out = StringBuilder(sb.length)
        for (ch in sb) if (out.isEmpty() || out.last() != ch) out.append(ch)
        return out.toString()
    }

    /** Optimal-string-alignment Damerau-Levenshtein distance. */
    fun damerauLevenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, d[i - 2][j - 2] + 1)
            d[i][j] = v
        }
        return d[a.length][b.length]
    }
}
