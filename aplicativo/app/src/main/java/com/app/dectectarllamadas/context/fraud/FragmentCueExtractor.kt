package com.app.dectectarllamadas.context.fraud

import com.app.dectectarllamadas.context.extractor.Utf16Span

/**
 * A concept observed in one fragment. [span] points into the fragment's ORIGINAL raw text.
 * Dampening flags are LOCAL (same clause, nearby tokens), never call-global.
 */
internal data class FraudCue(
    val concept: FraudConcept, val span: Utf16Span, val weight: Double,
    val negated: Boolean = false, val protective: Boolean = false, val reported: Boolean = false,
    val selfReferenced: Boolean = false, val fuzzy: Boolean = false
) {
    val active: Boolean get() = !negated && !protective && !reported && !selfReferenced
}

/** Pluggable cue source so an embedding/semantic source can be added later. */
internal interface FraudCueSource {
    /**
     * @param leadingContext tail of the immediately preceding fragment; used ONLY to let a dampener whose
     * clause continues across the fragment boundary reach this fragment. No cues are emitted for it.
     * @param trailingContext head of the following fragment; used ONLY for qualifiers/dampeners that follow a cue
     * ("su código | postal", "tu clave | nunca la compartas"). No cues are emitted for it.
     */
    fun cues(rawText: String, leadingContext: String? = null, trailingContext: String? = null): List<FraudCue>
}

/** Lexicon-based, ASR-tolerant cue extraction. */
internal class FragmentCueExtractor(private val lexicon: FraudConceptLexicon = FraudConceptLexicon.DEFAULT) : FraudCueSource {
    private data class Match(val start: Int, val end: Int, val weight: Double, val fuzzy: Boolean)
    private data class Raw(val concept: FraudConcept, val start: Int, val end: Int, val weight: Double, val fuzzy: Boolean)

    override fun cues(rawText: String, leadingContext: String?, trailingContext: String?): List<FraudCue> {
        val lead = leadingContext?.takeLast(160)?.takeIf { it.isNotBlank() }
        val trail = trailingContext?.take(160)?.takeIf { it.isNotBlank() }
        val shift = if (lead == null) 0 else lead.length + 1
        val text = (if (lead == null) rawText else "$lead $rawText") + (if (trail == null) "" else " $trail")
        val tokens = FraudTextNormalizer.tokenize(text)
        if (tokens.isEmpty()) return emptyList()

        // 1. Raw concept matches; overlapping matches of the same concept keep the strongest/longest.
        var raws = ArrayList<Raw>()
        for ((concept, patterns) in lexicon.concepts) {
            val found = patterns.flatMap { p -> findAll(tokens, p) }
                .sortedWith(compareByDescending<Match> { it.weight }.thenByDescending { it.end - it.start })
            val kept = ArrayList<Match>()
            for (m in found) if (kept.none { it.start < m.end && m.start < it.end }) kept += m
            kept.forEach { raws += Raw(concept, it.start, it.end, it.weight, it.fuzzy) }
        }
        raws.sortBy { it.start }

        val markers = lexicon.markers.mapValues { (_, patterns) -> patterns.flatMap { findAll(tokens, it) } }

        // 2. Benign objects ("código postal", "clave del wifi") are not credentials at all.
        val benign = markers[FraudMarker.BENIGN_OBJECT].orEmpty()
        raws = ArrayList(raws.filterNot { r ->
            r.concept == FraudConcept.CREDENTIAL && benign.any { b ->
                // Qualifier follows the credential ("codigo postal", "clave ... del wifi") or sits right before it.
                tokens[b.start].clause == tokens[r.start].clause && b.start < r.end + 6 && b.end > r.start - 2
            }
        })

        // 3. Local flags.
        // 2b. ASR-deformed clitic imperatives right before a credential ("Ligame/Diame su contrasena").
        val requestStarts = raws.filter { it.concept == FraudConcept.REQUEST }.map { it.start }.toSet()
        for (c in raws.filter { it.concept == FraudConcept.CREDENTIAL }.toList()) {
            var i = c.start - 1
            var skipped = 0
            while (i >= 0 && tokens[i].clause == tokens[c.start].clause && tokens[i].text in DETERMINERS && skipped < 3) { i--; skipped++ }
            if (i < 0 || skipped == 0 || tokens[i].clause != tokens[c.start].clause) continue
            val t = tokens[i].text
            if (t.length in 4..10 && t.endsWith("me") && t !in NOT_IMPERATIVE && i !in requestStarts &&
                raws.none { it.concept == FraudConcept.REQUEST && i in it.start until it.end })
                raws += Raw(FraudConcept.REQUEST, i, i + 1, 0.9, true)
        }
        raws.sortBy { it.start }

        val directives = raws.filter { it.concept == FraudConcept.REQUEST && !isNegated(tokens, it.start, it.end, it.concept) }
        val protectiveRanges = markers[FraudMarker.PROTECTIVE].orEmpty().map { m ->
            val clause = tokens[m.start].clause
            var from = m.start
            var back = 0
            while (from > 0 && tokens[from - 1].clause == clause && back < 6) { from--; back++ }
            var to = m.end
            while (to < tokens.size && tokens[to].clause == clause) {
                // A fresh, non-negated directive after the advice is a current request: advice scope ends.
                if (directives.any { it.start == to && it.start >= m.end }) break
                to++
            }
            from until to
        }
        val reportedRanges = markers[FraudMarker.REPORTED].orEmpty().map { m ->
            val clause = tokens[m.start].clause
            var from = m.start
            var back = 0
            while (from > 0 && tokens[from - 1].clause == clause && back < 4) { from--; back++ }
            var to = m.end
            while (to < tokens.size && tokens[to].clause == clause) to++
            from until to
        }
        val maintenance = markers[FraudMarker.SELF_MAINTENANCE].orEmpty()
        val secrecyAdvice = HashSet<Raw>()
        // "no le digas a nadie tu clave" is advice about the credential, not isolation pressure.
        // Only "tell/share nobody" phrasing; "no cuelgue / no cierres la llamada ... el codigo" stays pressure.
        for (s in raws.filter { r -> r.concept == FraudConcept.SECRECY_ISOLATION &&
                (r.start until r.end).any { tokens[it].text in DISCLOSURE_VERBS } }) {
            val cred = raws.firstOrNull { it.concept == FraudConcept.CREDENTIAL && it.start >= s.end &&
                tokens[it.start].clause == tokens[s.start].clause && contentBetween(tokens, s.end, it.start) <= 3 }
            if (cred != null) { secrecyAdvice += s; secrecyAdvice += cred }
        }

        return raws.mapNotNull { r ->
            // Keep cues that reach into this fragment even if they began in the leading context.
            if (tokens[r.end - 1].end - shift <= 0) return@mapNotNull null
            val startChar = maxOf(0, tokens[r.start].start - shift)
            if (startChar >= rawText.length) return@mapNotNull null
            val endChar = minOf(tokens[r.end - 1].end - shift, rawText.length)
            val negated = isNegated(tokens, r.start, r.end, r.concept)
            val protective = r in secrecyAdvice || protectiveRanges.any { r.start in it }
            val reported = reportedRanges.any { r.start in it }
            val self = r.concept == FraudConcept.CREDENTIAL && isSelfReferenced(tokens, r.start, maintenance)
            FraudCue(r.concept, Utf16Span(startChar, endChar), r.weight, negated, protective, reported, self, r.fuzzy)
        }
    }

    private companion object {
        val CLITICS = setOf("me", "te", "le", "les", "lo", "la", "los", "las", "se", "nos")
        val DISCLOSURE_VERBS = setOf("diga", "digas", "cuente", "cuentes", "comente", "comentes", "menciones", "mencione",
            "informe", "informes", "nada", "nadie")
        /** Words between a deformed imperative and its credential object. */
        val DETERMINERS = setOf("su", "sus", "tu", "tus", "el", "la", "los", "las", "en", "a", "mi", "me")
        /** Frequent non-imperative words ending in "-me". */
        val NOT_IMPERATIVE = setOf("llame", "tome", "come", "teme", "nombre", "como", "forme", "informe", "conforme",
            "enorme", "uniforme", "firme", "llamame", "llameme")
        val NOT_A_VERB = setOf("en", "de", "del", "al", "a", "por", "para", "con", "su", "sus", "tu", "tus", "mi", "mis",
            "un", "una", "que", "y", "o", "el", "usted", "senor", "senora")
    }

    private fun contentBetween(tokens: List<FraudToken>, from: Int, to: Int): Int =
        (from until to).count { tokens[it].text !in FraudConceptLexicon.FUNCTION_WORDS }

    /** Negation within the previous 3 content tokens of the same clause; "si no ..." is conditional, not negation. */
    private fun isNegated(tokens: List<FraudToken>, start: Int, end: Int, concept: FraudConcept): Boolean {
        // Isolation pressure is itself phrased negatively ("no cuelgue", "ni consulte con nadie").
        if (concept == FraudConcept.SECRECY_ISOLATION) return false
        if (tokens[start].text in FraudConceptLexicon.NEGATIONS && end - start > 1) return false
        if (concept == FraudConcept.THREAT_CONSEQUENCE) {
            // Only an adjacent negator ("no se bloqueara") cancels a consequence; "no podria bloquearse" is not denial.
            var k = start - 1
            while (k >= 0 && tokens[k].text in CLITICS && tokens[k].clause == tokens[start].clause) k--
            return k >= 0 && tokens[k].clause == tokens[start].clause && tokens[k].text in FraudConceptLexicon.NEGATIONS &&
                !(k > 0 && tokens[k].text == "no" && tokens[k - 1].text == "si")
        }
        val clause = tokens[start].clause
        var i = start - 1
        var content = 0
        while (i >= 0 && tokens[i].clause == clause && content < 3) {
            val t = tokens[i].text
            if (t in FraudConceptLexicon.NEGATIONS) {
                if (t == "no" && i > 0 && tokens[i - 1].text == "si" && tokens[i - 1].clause == clause) return false
                // Negation governs a verb: "no (me) des", "no te voy a pedir". "no en su ..." is ASR debris.
                var k = i + 1
                while (k < start && tokens[k].text in CLITICS) k++
                return k >= start || tokens[k].text !in NOT_A_VERB
            }
            if (t !in FraudConceptLexicon.FUNCTION_WORDS) content++
            i--
        }
        return false
    }

    /** "mi contraseña", "cambiar ... clave", "crear una nueva clave": the speaker's own credential maintenance. */
    private fun isSelfReferenced(tokens: List<FraudToken>, start: Int, maintenance: List<Match>): Boolean {
        val clause = tokens[start].clause
        for (k in 1..2) {
            val i = start - k
            if (i < 0 || tokens[i].clause != clause) break
            if (tokens[i].text == "mi" || tokens[i].text == "mis") return true
        }
        val prev = tokens.getOrNull(start - 1)?.text
        if (prev in setOf("su", "tu", "sus", "tus")) return false
        var i = start - 1
        var content = 0
        while (i >= 0 && tokens[i].clause == clause && content < 3) {
            if (maintenance.any { it.start == i }) return true
            if (tokens[i].text !in FraudConceptLexicon.FUNCTION_WORDS) content++
            i--
        }
        return false
    }

    // ---------- matching ----------

    private fun findAll(tokens: List<FraudToken>, p: LexiconPattern): List<Match> {
        if (p.tokens.isEmpty()) return emptyList()
        val out = ArrayList<Match>()
        for (i in tokens.indices) matchFrom(tokens, p, i)?.let { out += it }
        return out
    }

    private fun matchFrom(tokens: List<FraudToken>, p: LexiconPattern, start: Int): Match? {
        var fuzzyUsed = false
        val first = consume(tokens, start, p.tokens[0], p) ?: return null
        if (first.second) fuzzyUsed = true
        var pos = first.first
        val clause = tokens[start].clause
        for (j in 1 until p.tokens.size) {
            var found: Pair<Int, Boolean>? = null
            // Optional function words written in the pattern may be skipped (plus one extra);
            // a content word may only be skipped when the pattern itself elides two or more words.
            val optional = p.gaps[j]
            var skippedFunction = 0
            var skippedContent = 0
            var q = pos
            while (q < tokens.size && tokens[q].clause == clause) {
                found = consume(tokens, q, p.tokens[j], p)
                if (found != null) break
                if (tokens[q].text in FraudConceptLexicon.FUNCTION_WORDS) skippedFunction++ else skippedContent++
                if (skippedFunction > optional + 1 || skippedContent > (if (optional >= 2) 1 else 0)) break
                q++
            }
            if (found == null) return null
            if (found.second) fuzzyUsed = true
            pos = found.first
        }
        val weight = if (fuzzyUsed) p.weight * 0.85 else p.weight
        return Match(start, pos, weight, fuzzyUsed)
    }

    /** Returns (next index, fuzzy) when the pattern token matches at [i], alone or as two joined tokens. */
    private fun consume(tokens: List<FraudToken>, i: Int, pt: PatternToken, p: LexiconPattern): Pair<Int, Boolean>? {
        val t = tokens[i]
        tokenMatch(t.text, t.fold, pt, p)?.let { return (i + 1) to it }
        // A token that already carries the prefix was rejected on its own (e.g. excluded "depositarte"): gluing the
        // next word ("depositarte el") must not bypass that decision.
        if (pt.prefix && (t.text.startsWith(pt.stem) || t.fold.startsWith(pt.fold))) return null
        val n = tokens.getOrNull(i + 1) ?: return null
        if (n.clause != t.clause || t.text.length < 2 || n.text.length < 2) return null
        val joined = t.text + n.text
        if (joined.length < 5) return null
        // Joined tokens only count as an exact (or phonetic-exact) hit to avoid gluing unrelated words.
        val folded = FraudTextNormalizer.phoneticFold(joined)
        val hit = if (pt.prefix) (joined.startsWith(pt.stem) || folded.startsWith(pt.fold)) && pt.stem.length >= 5
            else joined == pt.stem || folded == pt.fold
        return if (hit && !excluded(joined, p)) (i + 2) to true else null
    }

    private fun excluded(text: String, p: LexiconPattern) =
        p.excludeSuffixes.isNotEmpty() && p.excludeSuffixes.any { text.endsWith(it) && text.length > it.length + 3 } &&
            !p.tokens.any { !it.prefix && it.stem == text }

    /** null: no match; false: exact/phonetic match; true: fuzzy match. */
    private fun tokenMatch(text: String, fold: String, pt: PatternToken, p: LexiconPattern): Boolean? {
        if (pt.prefix) {
            if ((text.startsWith(pt.stem) || (pt.fold.length >= 3 && fold.startsWith(pt.fold))) && !excluded(text, p)) return false
        } else if (text == pt.stem || (fold == pt.fold && text.length >= 4 && pt.stem.length >= 4)) return false
        if (!p.fuzzy || text.length < 4 || text in FraudConceptLexicon.FUZZY_BLOCKLIST || fold in FraudConceptLexicon.FUZZY_BLOCKLIST_FOLDS) return null
        if (fold.isEmpty() || pt.fold.isEmpty() || fold[0] != pt.fold[0]) return null
        if (pt.prefix) {
            if (pt.stem.length < 7) return null
            for (k in pt.fold.length - 1..pt.fold.length + 1) {
                if (k <= 0 || fold.length < k) continue
                if (FraudTextNormalizer.damerauLevenshtein(fold.take(k), pt.fold) <= 1 && !excluded(text, p)) return true
            }
            return null
        }
        if (pt.stem.length < 5 || text.length < 5) return null
        val allowed = if (pt.stem.length >= 9) 2 else 1
        return if (FraudTextNormalizer.damerauLevenshtein(fold, pt.fold) <= allowed) true else null
    }
}
