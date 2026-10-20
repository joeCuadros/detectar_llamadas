package com.app.dectectarllamadas.context.fraud

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextSnapshot
import com.app.dectectarllamadas.context.extractor.Utf16Span
import java.util.TreeMap

internal enum class FraudRiskLevel { NONE, WATCH, POSSIBLE, HIGH }

internal enum class FraudPattern {
    CREDENTIAL_HARVEST, IMPERSONATION_PRESSURE, PAYMENT_PRESSURE, REMOTE_ACCESS_PRESSURE, FAMILY_EMERGENCY_MONEY,
    SENSITIVE_DATA_PRESSURE, COERCIVE_REQUEST, EXTORTION_THREAT
}

/** User-facing traffic light: GREEN no relevant indicators, YELLOW resembles fraud, RED complete fraud pattern.
 * RED is a strong pattern match, never a verified fraud verdict. */
internal enum class FraudTrafficLight {
    GREEN, YELLOW, RED;
    companion object {
        fun of(a: CallRiskAssessment) = when (a.level) {
            FraudRiskLevel.HIGH -> RED
            FraudRiskLevel.POSSIBLE -> YELLOW
            else -> GREEN
        }
    }
}

internal data class FraudPatternHit(val pattern: FraudPattern, val level: FraudRiskLevel)

/** [span] is a UTF-16 range inside the fragment that started at audio source offset [fragmentOffset]. */
internal data class FraudEvidence(val fragmentOffset: Long, val fragmentEnd: Long, val provisional: Boolean,
    val span: Utf16Span, val concept: FraudConcept)

internal data class CallRiskAssessment(val level: FraudRiskLevel, val patterns: List<FraudPatternHit>,
    val evidence: List<FraudEvidence>, val score: Double, val coverageIncomplete: Boolean) {
    val revisable: Boolean get() = evidence.any { it.provisional }
    companion object { val NONE = CallRiskAssessment(FraudRiskLevel.NONE, emptyList(), emptyList(), 0.0, false) }
}

/**
 * Stateful call-level evidence accumulator, one per session+generation.
 * - A revision at an already stored offset REPLACES that fragment's cues.
 * - Fragments evicted from the bounded ledger are retained here (bounded by [maxFragments]).
 * - A provisional fragment that disappears inside the snapshot's covered range was dropped by the ledger: forget it.
 * - Audio gaps only mark [CallRiskAssessment.coverageIncomplete]; they never block detection.
 */
internal class CallRiskAccumulator(private val source: FraudCueSource = FragmentCueExtractor(),
    private val maxFragments: Int = 256) {
    init { require(maxFragments > 0) }

    private class Fragment(val offset: Long, val end: Long, val provisional: Boolean, val text: String,
        val truncated: Boolean, var cues: List<FraudCue> = emptyList())

    private val store = TreeMap<Long, Fragment>()
    private var session: MelSession? = null
    private var generation: Long = Long.MIN_VALUE
    private var coverageIncomplete = false
    var assessment: CallRiskAssessment = CallRiskAssessment.NONE; private set
    val storedFragments: Int get() = store.size

    fun reset() { store.clear(); coverageIncomplete = false; assessment = CallRiskAssessment.NONE }

    fun update(snapshot: ContextSnapshot): CallRiskAssessment {
        if (snapshot.session != session || snapshot.generation != generation) {
            reset(); session = snapshot.session; generation = snapshot.generation
        }
        val revisions = snapshot.revisions.filter { it.session == snapshot.session && it.endOffset > it.offset }.sortedBy { it.offset }
        if (revisions.isNotEmpty()) {
            val covered = revisions.first().offset
            val present = revisions.mapTo(HashSet()) { it.offset }
            store.entries.removeIf { (offset, f) -> offset >= covered && offset !in present && f.provisional }
            val changed = sortedSetOf<Long>()
            for (r in revisions) {
                val old = store[r.offset]
                val text = r.rawText.take(MAX_FRAGMENT_CHARS)
                if (old != null && old.text == text && old.provisional == r.provisional && old.end == r.endOffset) continue
                store.entries.removeIf { (offset, f) -> offset != r.offset && offset < r.endOffset && r.offset < f.end }
                store[r.offset] = Fragment(r.offset, r.endOffset, r.provisional, text, r.textTruncated || r.rawText.length > MAX_FRAGMENT_CHARS)
                changed += r.offset
                // Neighbours' leading/trailing context changed too.
                store.higherKey(r.offset)?.let { changed += it }
                store.lowerKey(r.offset)?.let { changed += it }
            }
            for (offset in changed) {
                val f = store[offset] ?: continue
                val lead = store.lowerEntry(offset)?.value?.text?.takeLast(LEAD_CHARS)
                val trail = store.higherEntry(offset)?.value?.text?.take(LEAD_CHARS)
                f.cues = try { source.cues(f.text, lead, trail) } catch (_: Exception) { emptyList() }
            }
            while (store.size > maxFragments) store.pollFirstEntry()
        }
        if (snapshot.incomplete || snapshot.unknownRanges.isNotEmpty() || revisions.any { it.textTruncated }) coverageIncomplete = true
        assessment = assess()
        return assessment
    }

    private data class Located(val index: Int, val fragment: Fragment, val cue: FraudCue)

    private fun assess(): CallRiskAssessment {
        val fragments = store.values.toList()
        val all = fragments.flatMapIndexed { i, f -> f.cues.filter { it.active }.map { Located(i, f, it) } }
        if (all.isEmpty()) return CallRiskAssessment(FraudRiskLevel.NONE, emptyList(), emptyList(), 0.0, coverageIncomplete)
        val by = all.groupBy { it.cue.concept }
        fun has(c: FraudConcept, min: Double = SUPPORT_WEIGHT[c] ?: 0.6) = by[c].orEmpty().any { it.cue.weight >= min }
        fun cues(c: FraudConcept, min: Double = SUPPORT_WEIGHT[c] ?: 0.6) = by[c].orEmpty().filter { it.cue.weight >= min }
        fun near(a: List<Located>, b: List<Located>): Pair<Located, Located>? {
            for (x in a) for (y in b) if (kotlin.math.abs(x.index - y.index) <= PROXIMITY) return x to y
            return null
        }

        val hits = ArrayList<FraudPatternHit>()
        val used = LinkedHashSet<Located>()
        fun support(vararg concepts: FraudConcept) = concepts.filter { has(it) }
        fun use(vararg concepts: FraudConcept) = concepts.forEach { c -> used += cues(c).take(3) }

        val requests = cues(FraudConcept.REQUEST)
        val credentials = cues(FraudConcept.CREDENTIAL)
        val secrets = credentials.filter { it.cue.weight > FraudConceptLexicon.ACCOUNT_DATA_WEIGHT }
        val accountData = credentials.filter { it.cue.weight <= FraudConceptLexicon.ACCOUNT_DATA_WEIGHT }
        // CREDENTIAL_HARVEST
        val harvestContext = support(FraudConcept.AUTHORITY, FraudConcept.PRETEXT, FraudConcept.URGENCY,
            FraudConcept.THREAT_CONSEQUENCE, FraudConcept.SECRECY_ISOLATION)
        val secretAsk = near(requests, secrets)
        if (secretAsk != null) {
            val (r, c) = secretAsk
            hits += FraudPatternHit(FraudPattern.CREDENTIAL_HARVEST, if (harvestContext.isEmpty()) FraudRiskLevel.POSSIBLE else FraudRiskLevel.HIGH)
            used += r; used += c; use(*harvestContext.toTypedArray())
        } else near(requests, accountData)?.let { (r, c) ->
            // An account number or DNI is asked for legitimately too (salary, contracts): it needs fraud context, and a
            // bare opening ("te llamo de ...") does not count as a claimed institution.
            val context = harvestContext.filter { it != FraudConcept.AUTHORITY || has(it, 0.8) }
            if (context.isNotEmpty()) {
                hits += FraudPatternHit(FraudPattern.CREDENTIAL_HARVEST, if (context.size >= 2) FraudRiskLevel.HIGH else FraudRiskLevel.POSSIBLE)
                used += r; used += c; use(*context.toTypedArray())
            }
        }
        // IMPERSONATION_PRESSURE: covers deformed or missing imperatives.
        val strongMoney = cues(FraudConcept.MONEY_MOVE, 0.8)
        if (has(FraudConcept.AUTHORITY) && (has(FraudConcept.THREAT_CONSEQUENCE) || has(FraudConcept.PRETEXT)) &&
            (credentials.isNotEmpty() || strongMoney.isNotEmpty())) {
            val pressure = support(FraudConcept.URGENCY, FraudConcept.SECRECY_ISOLATION)
            hits += FraudPatternHit(FraudPattern.IMPERSONATION_PRESSURE, if (pressure.isEmpty()) FraudRiskLevel.POSSIBLE else FraudRiskLevel.HIGH)
            use(FraudConcept.AUTHORITY, FraudConcept.THREAT_CONSEQUENCE, FraudConcept.PRETEXT, FraudConcept.CREDENTIAL, *pressure.toTypedArray())
            used += strongMoney.take(3)
        }
        // PAYMENT_PRESSURE
        val money = cues(FraudConcept.MONEY_MOVE, 0.5)
        val asks = requests + cues(FraudConcept.PRETEXT)
        near(money, asks)?.let { (m, a) ->
            val strong = strongMoney.isNotEmpty()
            val context = support(FraudConcept.URGENCY, FraudConcept.THREAT_CONSEQUENCE, FraudConcept.SECRECY_ISOLATION,
                FraudConcept.AUTHORITY, FraudConcept.FAMILY_EMERGENCY)
            val need = if (strong) 1 else 2
            if (context.size >= need) {
                hits += FraudPatternHit(FraudPattern.PAYMENT_PRESSURE, if (context.size >= need + 1) FraudRiskLevel.HIGH else FraudRiskLevel.POSSIBLE)
                used += m; used += a; used += strongMoney.take(2); use(*context.toTypedArray())
            }
        }
        // REMOTE_ACCESS_PRESSURE
        val remote = cues(FraudConcept.REMOTE_ACCESS, 0.8)
        near(remote, asks)?.let { (x, a) ->
            val context = support(FraudConcept.AUTHORITY, FraudConcept.URGENCY, FraudConcept.THREAT_CONSEQUENCE)
            if (context.isNotEmpty()) {
                val high = context.size >= 2 || (requests.isNotEmpty() && has(FraudConcept.PRETEXT))
                hits += FraudPatternHit(FraudPattern.REMOTE_ACCESS_PRESSURE, if (high) FraudRiskLevel.HIGH else FraudRiskLevel.POSSIBLE)
                used += x; used += a; use(*context.toTypedArray())
            }
        }
        // FAMILY_EMERGENCY_MONEY
        if (has(FraudConcept.FAMILY_EMERGENCY, 0.6) && money.isNotEmpty() &&
            (has(FraudConcept.URGENCY) || has(FraudConcept.SECRECY_ISOLATION))) {
            hits += FraudPatternHit(FraudPattern.FAMILY_EMERGENCY_MONEY, FraudRiskLevel.HIGH)
            use(FraudConcept.URGENCY, FraudConcept.SECRECY_ISOLATION); used += cues(FraudConcept.FAMILY_EMERGENCY, 0.6).take(3)
            used += money.take(3)
        }

        // SENSITIVE_DATA_PRESSURE: a live credential mention surrounded by several pressure cues, even when the
        // request verb itself was lost or deformed by ASR.
        if (credentials.any { it.cue.weight >= 0.8 }) {
            val context = support(FraudConcept.AUTHORITY, FraudConcept.THREAT_CONSEQUENCE, FraudConcept.SECRECY_ISOLATION,
                FraudConcept.URGENCY, FraudConcept.REQUEST, FraudConcept.PRETEXT)
            if (context.size >= 2) {
                hits += FraudPatternHit(FraudPattern.SENSITIVE_DATA_PRESSURE, if (context.size >= 3) FraudRiskLevel.HIGH else FraudRiskLevel.POSSIBLE)
                used += credentials.take(3); use(*context.toTypedArray())
            }
        }
        // COERCIVE_REQUEST: "send me what I ask within 2 minutes or you lose your account", object unnamed.
        if (requests.isNotEmpty() && has(FraudConcept.THREAT_CONSEQUENCE) && has(FraudConcept.URGENCY)) {
            hits += FraudPatternHit(FraudPattern.COERCIVE_REQUEST, FraudRiskLevel.POSSIBLE)
            used += requests.take(2); use(FraudConcept.THREAT_CONSEQUENCE, FraudConcept.URGENCY)
        }
        // EXTORTION_THREAT: a threat of harm to the person or their family; with a money demand it is a complete pattern.
        if (has(FraudConcept.HARM_THREAT)) {
            val demand = money.isNotEmpty() || requests.isNotEmpty()
            hits += FraudPatternHit(FraudPattern.EXTORTION_THREAT, if (demand) FraudRiskLevel.HIGH else FraudRiskLevel.POSSIBLE)
            used += cues(FraudConcept.HARM_THREAT, 0.6).take(3); used += money.take(2); used += requests.take(2)
        }

        val score = by.entries.sumOf { (c, list) -> (CONCEPT_WEIGHT[c] ?: 1.0) * list.maxOf { it.cue.weight } }
        val sensitive = listOf(FraudConcept.CREDENTIAL, FraudConcept.REMOTE_ACCESS).any { has(it, 0.8) } || strongMoney.isNotEmpty()
        val level = hits.maxOfOrNull { it.level }
            ?: if (sensitive && support(FraudConcept.AUTHORITY, FraudConcept.THREAT_CONSEQUENCE, FraudConcept.SECRECY_ISOLATION,
                    FraudConcept.URGENCY, FraudConcept.REQUEST, FraudConcept.PRETEXT).isNotEmpty()) FraudRiskLevel.WATCH else FraudRiskLevel.NONE
        val evidence = (if (used.isEmpty()) emptySet() else used).sortedWith(compareBy({ it.fragment.offset }, { it.cue.span.start }))
            .distinct().take(MAX_EVIDENCE).map { FraudEvidence(it.fragment.offset, it.fragment.end, it.fragment.provisional, it.cue.span, it.cue.concept) }
        return CallRiskAssessment(level, hits.sortedByDescending { it.level }, evidence, score, coverageIncomplete)
    }

    companion object {
        private const val MAX_FRAGMENT_CHARS = 2000
        private const val LEAD_CHARS = 160
        private const val PROXIMITY = 2
        private const val MAX_EVIDENCE = 32
        /** Minimum cue weight for a concept to act as supporting context. */
        private val SUPPORT_WEIGHT = mapOf(FraudConcept.URGENCY to 0.8, FraudConcept.FAMILY_EMERGENCY to 0.8,
            FraudConcept.HARM_THREAT to 0.8)
        private val CONCEPT_WEIGHT = mapOf(FraudConcept.CREDENTIAL to 2.0, FraudConcept.MONEY_MOVE to 1.5,
            FraudConcept.REMOTE_ACCESS to 1.5, FraudConcept.REQUEST to 1.0, FraudConcept.AUTHORITY to 1.0,
            FraudConcept.THREAT_CONSEQUENCE to 1.0, FraudConcept.URGENCY to 0.8, FraudConcept.SECRECY_ISOLATION to 1.2,
            FraudConcept.PRETEXT to 0.8, FraudConcept.FAMILY_EMERGENCY to 1.2, FraudConcept.HARM_THREAT to 1.5)
    }
}
