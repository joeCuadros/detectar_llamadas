package com.app.dectectarllamadas.context.semantic

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextSnapshot
import java.security.MessageDigest

internal data class SemanticSegment(val id: String, val start: Long, val end: Long,
    val text: String, val provisional: Boolean, val revisionNs: Long)
internal data class SemanticComponent(val segments: List<SemanticSegment>)
internal data class SemanticInput(val session: MelSession?, val generation: Long,
    val fingerprint: String, val components: List<SemanticComponent>, val incomplete: Boolean,
    val truncated: Boolean, val closed: Boolean)

/** Retains entire segments only. A source gap never becomes a model-visible adjacency. */
internal class SemanticInputBuilder(private val maxCharacters: Int = 12000, private val maxSegments: Int = 32) {
    init { require(maxCharacters > 0 && maxSegments > 0) }
    fun build(snapshot: ContextSnapshot): SemanticInput {
        val hash = MessageDigest.getInstance("SHA-256")
        fun field(value: Any?) { val bytes = value.toString().toByteArray(Charsets.UTF_8)
            hash.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array()); hash.update(bytes) }
        field(snapshot.session); field(snapshot.generation); field(snapshot.closed); field(snapshot.ended)
        field(snapshot.incomplete); field(snapshot.resultsComplete)
        snapshot.unknownReasons.forEach { field(it) }
        snapshot.unknownRanges.forEach { field(it) }
        val sorted = snapshot.revisions.sortedBy { it.offset }
        sorted.forEach { field(it.offset); field(it.endOffset); field(it.rawText); field(it.provisional)
            field(it.acceptedNs); field(it.textTruncated); field(it.session); field(it.generation) }
        val fingerprint = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        val unboundedGap = snapshot.unknownRanges.any { it.offset == null || it.endOffset == null }
        val groups = mutableListOf<SemanticComponent>(); var chain = mutableListOf<SemanticSegment>()
        var chars = 0; var count = 0; var truncated = false; var invalid = false
        fun flush() { if(chain.isNotEmpty()) groups.add(SemanticComponent(chain.toList())); chain = mutableListOf() }
        // Retain the latest whole segments: new requests must not be starved by old context.
        for (revision in sorted.asReversed()) {
            val overlap = sorted.any { it !== revision && revision.offset < it.endOffset && it.offset < revision.endOffset }
            val unknown = snapshot.unknownRanges.any { r ->
                r.offset == null || r.endOffset == null || (revision.offset < r.endOffset && r.offset < revision.endOffset) }
            val valid = revision.session == snapshot.session && revision.generation == snapshot.generation &&
                revision.offset >= 0 && revision.endOffset > revision.offset && !revision.textTruncated &&
                revision.rawText.isNotBlank() && !overlap && !unknown
            if (!valid) { invalid = true; flush(); continue }
            if (count >= maxSegments || chars + revision.rawText.length > maxCharacters) {
                truncated = true; flush(); continue
            }
            if (chain.firstOrNull()?.start != null && chain.first().start != revision.endOffset) { invalid=true; flush() }
            val segment = SemanticSegment("${revision.offset}:${revision.endOffset}:${revision.acceptedNs}",
                revision.offset,revision.endOffset,revision.rawText,revision.provisional,revision.acceptedNs)
            chain.add(0,segment); chars += segment.text.length; count++
        }
        flush()
        return SemanticInput(snapshot.session,snapshot.generation,fingerprint,groups.asReversed().toList(),
            snapshot.incomplete || unboundedGap || invalid,truncated,snapshot.closed)
    }
}

internal enum class SemanticIntent { UNKNOWN, INFORMATION, REQUEST, DISCLOSURE, PAYMENT, REMOTE_ACCESS, COERCION }
internal enum class SemanticModality { UNKNOWN, CURRENT, ADVICE, REPORTED, HYPOTHETICAL, NEGATED }
internal enum class SemanticRisk { UNKNOWN, NO_SUPPORTED_CONCERN, INDICATION, STRONG_CONCERN }
internal enum class SemanticRole { UNKNOWN, CALLER, ADDRESSEE, THIRD_PARTY }
internal enum class SemanticPurpose { UNKNOWN, AUTHENTICATION, PAYMENT, ACCOUNT_RECOVERY, DEVICE_SUPPORT, OTHER_DECLARED }
internal enum class SemanticStatus { PENDING, AVAILABLE, UNKNOWN, UNAVAILABLE, ERROR, INVALID_RESULT, CLOSED }
/** quote and bounds refer to original segment UTF16, not normalized/generated text. */
internal data class SemanticEvidence(val segmentId: String, val start: Int, val end: Int, val quote: String)
internal data class SemanticRoleClaim(val role: SemanticRole = SemanticRole.UNKNOWN,
    val evidence: List<SemanticEvidence> = emptyList())
internal data class SemanticPurposeClaim(val purpose: SemanticPurpose = SemanticPurpose.UNKNOWN,
    val evidence: List<SemanticEvidence> = emptyList())
internal data class SemanticFinding(val intent: SemanticIntent, val modality: SemanticModality,
    val risk: SemanticRisk, val evidence: List<SemanticEvidence>,
    val requester: SemanticRoleClaim = SemanticRoleClaim(), val actor: SemanticRoleClaim = SemanticRoleClaim(),
    val beneficiary: SemanticRoleClaim = SemanticRoleClaim(), val purpose: SemanticPurposeClaim = SemanticPurposeClaim())
internal data class SemanticModelIdentity(val name: String, val revision: String, val artifactSha256: String? = null)
internal data class SemanticModelResult(val status: SemanticStatus, val findings: List<SemanticFinding> = emptyList(),
    val model: SemanticModelIdentity? = null, val windowHypothesis: SemanticWindowHypothesis? = null,
    val evaluationProfile:com.app.semanticbridge.LocalWindowModel.EvaluationProfile = com.app.semanticbridge.LocalWindowModel.EvaluationProfile.V8,
    val normalCompletionCertified:Boolean=false, val windowPlan:SemanticWindowPlan?=null,
    val unknownReason:String?=null, val inputFailure:SemanticWindowFailure?=null)
/** Implementations must be local/offline and return unknown rather than guess unsupported fields. */
internal interface SemanticJobAuthority {
    fun current(parent:SemanticInput,sequence:Long):Boolean
    fun selectedStillPresent(plan:SemanticWindowPlan):Boolean
}
internal fun interface SemanticScorer {
    fun score(input: SemanticInput): SemanticModelResult
    fun score(input:SemanticInput,sequence:Long,authority:SemanticJobAuthority):SemanticModelResult = score(input)
}
internal data class SemanticPublication(val input: SemanticInput, val result: SemanticModelResult,
    val revisable: Boolean)

/** Exact-window hypothesis history, NEVER the authoritative current assessment or an alert. */
internal data class SemanticHistoricalHypothesis(val input: SemanticInput, val result: SemanticModelResult,
    val startedNs: Long, val completedNs: Long)
internal enum class SemanticHistoryAction { RECORDED, INVALIDATED, EVICTED, CLEARED }
internal data class SemanticHistoryEvent(val action: SemanticHistoryAction,
    val entry: SemanticHistoricalHypothesis)

internal object SemanticSourceCompatibility {
    /** Conservative append-only proof. Eviction, coverage changes and gaps withdraw history. */
    fun survives(original: SemanticInput, authoritative: SemanticInput): Boolean {
        if(original.closed || authoritative.closed || original.session==null ||
            original.session!=authoritative.session || original.generation!=authoritative.generation ||
            original.incomplete!=authoritative.incomplete || original.truncated!=authoritative.truncated ||
            original.components.size!=1 || authoritative.components.size!=1) return false
        val before=original.components.single().segments
        val after=authoritative.components.single().segments
        return before.isNotEmpty() && before.size<=after.size && after.take(before.size)==before
    }
}

/** Validates provenance and schema only. An exact quote does NOT prove semantic truth,
 * model quality, speaker identity, or a calibrated likelihood of fraud. */
internal object SemanticResultValidator {
    fun validate(parent: SemanticInput, result: SemanticModelResult,authoritySequence:Long?=null): SemanticModelResult {
        val plan=result.windowPlan
        if(plan!=null && (!SemanticWindowPlanner.validForParent(plan,parent,authoritySequence) ||
            result.evaluationProfile!=plan.selectedBinding.profile ||
            (result.status==SemanticStatus.AVAILABLE && (result.findings.isNotEmpty() || result.windowHypothesis==null))))
            return SemanticModelResult(SemanticStatus.INVALID_RESULT)
        val input=plan?.selectedBinding?.input ?: parent
        if (result.status != SemanticStatus.AVAILABLE) return result.copy(findings = emptyList(),windowHypothesis=null)
        if(result.evaluationProfile.requiresBoundedCompletion() && !result.normalCompletionCertified)
            return SemanticModelResult(SemanticStatus.INVALID_RESULT)
        if(result.model == null || result.model.name.isBlank() || result.model.name.length > 160 ||
            result.model.revision.isBlank() || result.model.revision.length > 160 ||
            (result.model.artifactSha256 != null && !result.model.artifactSha256.matches(Regex("[0-9a-fA-F]{64}"))))
            return SemanticModelResult(SemanticStatus.INVALID_RESULT)
        if (result.findings.size > 32) return SemanticModelResult(SemanticStatus.INVALID_RESULT)
        result.windowHypothesis?.let { hypothesis ->
            val binding=SemanticWindowBinding.bind(input,result.evaluationProfile)
            if(result.findings.isNotEmpty() || binding==null || hypothesis.requestKey!=binding.requestKey ||
                hypothesis.profile!=result.evaluationProfile ||
                hypothesis.captureIncomplete!=input.incomplete || hypothesis.windowTruncated!=input.truncated ||
                hypothesis.category==CompactSemanticCategory.INSUFFICIENT)
                return SemanticModelResult(SemanticStatus.INVALID_RESULT)
        }
        val segments = input.components.flatMap { it.segments }.associateBy { it.id }
        fun valid(e: SemanticEvidence): Boolean {
            val s = segments[e.segmentId] ?: return false
            fun boundary(i: Int) = i == 0 || i == s.text.length ||
                !(s.text[i - 1].isHighSurrogate() && s.text[i].isLowSurrogate())
            return e.start >= 0 && e.end > e.start && e.end <= s.text.length &&
                boundary(e.start) && boundary(e.end) && s.text.substring(e.start,e.end) == e.quote
        }
        for (finding in result.findings) {
            val claims = listOf(finding.requester,finding.actor,finding.beneficiary)
            if (claims.any { it.role != SemanticRole.UNKNOWN && it.evidence.isEmpty() } ||
                (finding.purpose.purpose != SemanticPurpose.UNKNOWN && finding.purpose.evidence.isEmpty()))
                return SemanticModelResult(SemanticStatus.INVALID_RESULT)
            val evidence = finding.evidence + claims.flatMap { it.evidence } + finding.purpose.evidence
            if(evidence.size > 64 || evidence.any { !valid(it) } ||
                (finding.intent != SemanticIntent.UNKNOWN && finding.evidence.isEmpty()) ||
                (finding.risk != SemanticRisk.UNKNOWN && finding.evidence.isEmpty()))
                return SemanticModelResult(SemanticStatus.INVALID_RESULT)
            val ids = evidence.map { it.segmentId }.toSet()
            if (ids.isNotEmpty() && input.components.none { c -> c.segments.map { it.id }.containsAll(ids) })
                return SemanticModelResult(SemanticStatus.INVALID_RESULT)
            if (finding.risk in setOf(SemanticRisk.INDICATION,SemanticRisk.STRONG_CONCERN) &&
                finding.modality != SemanticModality.CURRENT) return SemanticModelResult(SemanticStatus.INVALID_RESULT)
        }
        return result.copy(findings=result.findings.map { f -> f.copy(evidence=f.evidence.toList(),
            requester=f.requester.copy(evidence=f.requester.evidence.toList()),
            actor=f.actor.copy(evidence=f.actor.evidence.toList()),
            beneficiary=f.beneficiary.copy(evidence=f.beneficiary.evidence.toList()),
            purpose=f.purpose.copy(evidence=f.purpose.evidence.toList())) })
    }
}
