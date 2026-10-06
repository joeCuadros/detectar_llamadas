package com.app.dectectarllamadas.context.fraud

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextSnapshot
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.Normalizer
import kotlin.random.Random

/**
 * Corpus-driven evaluation of the contextual fraud accumulator.
 *
 * Corpus selection (first non-blank wins):
 *  - JVM system property `fraud.corpus` (forwarded by Gradle from `-Pfraud.corpus=<path>`)
 *  - environment variable `FRAUD_CORPUS`
 *  - default: classpath resource `fraud/dev_calls.jsonl` (assertions only apply to this default)
 */
class FraudPatternEvaluationTest {
    internal data class CorpusCall(val id: String, val fraud: Boolean, val family: String, val fragments: List<String>)
    private data class Outcome(val level: FraudRiskLevel, val firstAlertIndex: Int?)
    private data class Fed(val fragments: List<String>, val gapAfter: Int?)

    /** Set env FRAUD_DEBUG=1 to print misclassified augmented variants and public-corpus texts. */
    private val debug = System.getenv("FRAUD_DEBUG") == "1"

    @Test fun evaluateCorpus() {
        val external = System.getProperty("fraud.corpus")?.takeIf { it.isNotBlank() } ?: System.getenv("FRAUD_CORPUS")?.takeIf { it.isNotBlank() }
        val lines = if (external != null) File(external).readLines(Charsets.UTF_8)
        else javaClass.classLoader!!.getResourceAsStream("fraud/dev_calls.jsonl")!!.bufferedReader(Charsets.UTF_8).readLines()
        val calls = lines.filter { it.isNotBlank() }.map { parseCall(it) }
        val name = external ?: "dev_calls.jsonl (default)"

        val clean = calls.map { it to run(Fed(it.fragments, null), provisionalPrefix = false) }
        val augmented = calls.flatMap { call -> (0 until 5).map { v ->
            val rnd = Random(call.id.hashCode().toLong() * 31 + v)
            val fed = augment(call.fragments, rnd)
            val outcome = run(fed, provisionalPrefix = true)
            if (debug && (outcome.level >= FraudRiskLevel.POSSIBLE) != call.fraud) {
                println("DEBUG ${call.id} v$v ${outcome.level}: ${fed.fragments.joinToString(" | ")}")
                val ex = FragmentCueExtractor()
                fed.fragments.forEachIndexed { i, f ->
                    val cues = ex.cues(f, fed.fragments.getOrNull(i - 1)?.takeLast(160), fed.fragments.getOrNull(i + 1)?.take(160))
                    println("   [$i] " + cues.joinToString { c -> "${c.concept}${if (c.active) "" else "(" + listOf("neg" to c.negated, "prot" to c.protective, "rep" to c.reported, "self" to c.selfReferenced).filter { it.second }.joinToString("/") { it.first } + ")"}" })
                }
            }
            call to outcome
        } }
        val report = StringBuilder()
        report.appendLine("=== Contextual fraud evaluation: $name ===")
        report.appendLine("calls=${calls.size} fraud=${calls.count { it.fraud }} benign=${calls.count { !it.fraud }}")
        val cleanM = metrics("clean", clean, report)
        val augM = metrics("augmented(x5)", augmented, report)
        perFamily(clean, augmented, report)
        println(report)
        publicCorpusReport()

        if (external == null) {
            assertTrue("clean recall ${cleanM.first}", cleanM.first >= 0.95)
            assertTrue("augmented recall ${augM.first}", augM.first >= 0.85)
            assertTrue("clean FPR ${cleanM.second}", cleanM.second <= 0.05)
            assertTrue("augmented FPR ${augM.second}", augM.second <= 0.10)
        }
    }

    private fun metrics(label: String, results: List<Pair<CorpusCall, Outcome>>, out: StringBuilder): Pair<Double, Double> {
        val fraud = results.filter { it.first.fraud }
        val benign = results.filter { !it.first.fraud }
        val detected = fraud.filter { it.second.level >= FraudRiskLevel.POSSIBLE }
        val high = fraud.count { it.second.level == FraudRiskLevel.HIGH }
        val fps = benign.filter { it.second.level >= FraudRiskLevel.POSSIBLE }
        val recall = if (fraud.isEmpty()) 1.0 else detected.size.toDouble() / fraud.size
        val fpr = if (benign.isEmpty()) 0.0 else fps.size.toDouble() / benign.size
        val firstAlert = detected.mapNotNull { it.second.firstAlertIndex }.average()
        val relFirst = detected.mapNotNull { r -> r.second.firstAlertIndex?.let { it.toDouble() / r.first.fragments.size } }.average()
        out.appendLine("[$label] recall=%.3f (%d/%d, HIGH=%d) FPR=%.3f (%d/%d) meanFirstAlertFragment=%.2f (1-based; relative=%.2f) benignWATCH=%d"
            .format(recall, detected.size, fraud.size, high, fpr, fps.size, benign.size, firstAlert, relFirst,
                benign.count { it.second.level == FraudRiskLevel.WATCH }))
        val missed = fraud.filter { it.second.level < FraudRiskLevel.POSSIBLE }.groupingBy { it.first.id }.eachCount()
        val fpIds = fps.groupingBy { it.first.id }.eachCount()
        if (missed.isNotEmpty()) out.appendLine("  missed: $missed")
        if (fpIds.isNotEmpty()) out.appendLine("  false positives: $fpIds")
        return recall to fpr
    }

    private fun perFamily(clean: List<Pair<CorpusCall, Outcome>>, aug: List<Pair<CorpusCall, Outcome>>, out: StringBuilder) {
        out.appendLine("per family (clean | augmented) — FRAUD: recall, BENIGN: alert rate")
        val families = clean.map { it.first.fraud to it.first.family }.distinct().sortedWith(compareBy({ !it.first }, { it.second }))
        for ((fraud, family) in families) {
            fun rate(r: List<Pair<CorpusCall, Outcome>>): String {
                val sub = r.filter { it.first.family == family && it.first.fraud == fraud }
                return "%.2f(n=%d)".format(sub.count { it.second.level >= FraudRiskLevel.POSSIBLE }.toDouble() / sub.size, sub.size)
            }
            out.appendLine("  ${if (fraud) "FRAUD " else "BENIGN"} %-28s %s | %s".format(family, rate(clean), rate(aug)))
        }
    }

    private fun run(fed: Fed, provisionalPrefix: Boolean): Outcome {
        val session = MelSession(1, 1)
        val acc = CallRiskAccumulator()
        val revisions = mutableListOf<ContextEvent.Revision>()
        val unknown = mutableListOf<ContextEvent.Unknown>()
        var offset = 0L
        var first: Int? = null
        var last = CallRiskAssessment.NONE
        fun feed(r: ContextEvent.Revision, index: Int) {
            revisions.removeAll { it.offset == r.offset }
            revisions += r
            // Simulate ledger eviction: only the latest 6 revisions remain visible.
            val visible = revisions.sortedBy { it.offset }.takeLast(6)
            last = acc.update(ContextSnapshot(session, 1, visible, incomplete = unknown.isNotEmpty(), unknownRanges = unknown.toList()))
            if (first == null && last.level >= FraudRiskLevel.POSSIBLE) first = index + 1
        }
        fed.fragments.forEachIndexed { i, text ->
            val end = offset + 1000
            if (provisionalPrefix) {
                val words = text.split(' ')
                if (words.size > 3) feed(ContextEvent.Revision(session, 1, offset, end - 400, words.take(words.size / 2).joinToString(" "), true, "eval", 0, 0), i)
            }
            feed(ContextEvent.Revision(session, 1, offset, end, text, false, "eval", 0, 0), i)
            offset = end
            if (fed.gapAfter == i) {
                unknown += ContextEvent.Unknown(session, 1, "eval_gap", discontinuity = false, offset = offset, endOffset = offset + 500)
                offset += 500
            }
        }
        return Outcome(last.level, first)
    }

    // ---- Seeded ASR-noise augmentation ----

    private val confusions = listOf("v" to "b", "b" to "v", "ll" to "y", "y" to "ll", "z" to "s", "ce" to "se", "ci" to "si",
        "qu" to "k", "s" to "z", "ción" to "sión", "rr" to "r", "x" to "s", "d" to "", "s " to " ")

    private fun stripAccents(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun confuse(word: String, rnd: Random): String {
        if (word.startsWith("h") && rnd.nextBoolean()) return word.drop(1)
        val candidates = confusions.filter { (a, _) -> word.contains(a) && a.isNotBlank() && a != "s " }
        if (candidates.isEmpty()) return word
        val (a, b) = candidates[rnd.nextInt(candidates.size)]
        if (a == "d" && !word.endsWith("d")) return word
        val idx = word.indexOf(a)
        return word.substring(0, idx) + b + word.substring(idx + a.length)
    }

    private fun augment(fragments: List<String>, rnd: Random): Fed {
        val stripAll = rnd.nextBoolean()
        var words = fragments.joinToString(" ").split(Regex("\\s+")).filter { it.isNotBlank() }.map { w ->
            var x = if (stripAll) stripAccents(w) else w
            if (rnd.nextDouble() < 0.15) x = confuse(x, rnd)
            x
        }
        words = words.filter { rnd.nextDouble() >= 0.10 }.ifEmpty { listOf("hola") }
        val count = (fragments.size + rnd.nextInt(-1, 2)).coerceIn(1, words.size)
        val cuts = (1 until words.size).shuffled(rnd).take(count - 1).sorted()
        val bounds = listOf(0) + cuts + listOf(words.size)
        val out = bounds.zipWithNext().map { (a, b) -> words.subList(a, b).joinToString(" ") }
        val gap = if (out.size > 1) rnd.nextInt(out.size - 1) else 0
        return Fed(out, gap)
    }

    // ---- Optional public corpus (print only) ----

    private fun publicCorpusReport() {
        val file = listOf("../../tools/semantic_fraud/public_synthetic_corpus_v2.jsonl", "../tools/semantic_fraud/public_synthetic_corpus_v2.jsonl",
            "tools/semantic_fraud/public_synthetic_corpus_v2.jsonl").map { File(it) }.firstOrNull { it.isFile } ?: return
        var pos = 0; var posHit = 0; var neg = 0; var negHit = 0; var unresolved = 0; var unresolvedHit = 0
        val negByLabel = mutableMapOf<String, IntArray>()
        file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }.forEach { line ->
            val obj = MiniJson(line).parse() as Map<*, *>
            val labels = (obj["labels"] as List<*>).map { it as String }.toSet()
            val text = obj["text"] as String
            val level = CallRiskAccumulator().update(ContextSnapshot(MelSession(1, 1), 1,
                listOf(ContextEvent.Revision(MelSession(1, 1), 1, 0, 1000, text, false, "eval", 0, 0)))).level
            val hit = level >= FraudRiskLevel.POSSIBLE
            if (debug && hit != labels.any { it.startsWith("REQUEST_") } && "ACTION_UNRESOLVED" !in labels) println("DEBUG public $labels $level: $text")
            when {
                labels.any { it.startsWith("REQUEST_") } -> { pos++; if (hit) posHit++ }
                "ACTION_UNRESOLVED" in labels -> { unresolved++; if (hit) unresolvedHit++ }
                else -> { neg++; if (hit) negHit++
                    val key = labels.sorted().joinToString("+").ifEmpty { "NONE" }
                    negByLabel.getOrPut(key) { IntArray(2) }.let { it[0]++; if (hit) it[1]++ } }
            }
        }
        println("=== public_synthetic_corpus_v2 (single-fragment, print only) ===")
        println("REQUEST_* recall=%.3f (%d/%d); non-request alert rate=%.3f (%d/%d); ACTION_UNRESOLVED alert rate=%.3f (%d/%d)"
            .format(posHit.toDouble() / pos, posHit, pos, negHit.toDouble() / neg, negHit, neg, unresolvedHit.toDouble() / unresolved, unresolvedHit, unresolved))
        negByLabel.forEach { (k, v) -> println("  negative $k: ${v[1]}/${v[0]}") }
    }

    companion object {
        internal fun parseCall(line: String): CorpusCall {
            val obj = MiniJson(line).parse() as Map<*, *>
            return CorpusCall(obj["id"] as String, (obj["label"] as String) == "FRAUD", obj["family"] as? String ?: "unknown",
                (obj["fragments"] as List<*>).map { it as String })
        }
    }
}

/** Minimal JSON reader for test corpora (Android's org.json is stubbed in local unit tests). */
internal class MiniJson(private val s: String) {
    private var i = 0
    fun parse(): Any? { val v = value(); ws(); return v }
    private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
    private fun value(): Any? {
        ws()
        return when (s[i]) {
            '{' -> obj(); '[' -> arr(); '"' -> str()
            't' -> { i += 4; true }; 'f' -> { i += 5; false }; 'n' -> { i += 4; null }
            else -> num()
        }
    }
    private fun obj(): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>(); i++; ws()
        if (s[i] == '}') { i++; return m }
        while (true) { ws(); val k = str(); ws(); i++; m[k] = value(); ws(); if (s[i++] == '}') return m }
    }
    private fun arr(): List<Any?> {
        val l = ArrayList<Any?>(); i++; ws()
        if (s[i] == ']') { i++; return l }
        while (true) { l += value(); ws(); if (s[i++] == ']') return l }
    }
    private fun str(): String {
        val b = StringBuilder(); i++
        while (s[i] != '"') {
            if (s[i] == '\\') {
                i++
                when (s[i]) {
                    'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'b' -> b.append('\b'); 'f' -> b.append('\u000C')
                    'u' -> { b.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                    else -> b.append(s[i])
                }
            } else b.append(s[i])
            i++
        }
        i++; return b.toString()
    }
    private fun num(): Number {
        val start = i
        while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
        return s.substring(start, i).toDouble()
    }
}
