package com.app.dectectarllamadas.context.extractor

import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextSnapshot

/** Recomputed RULE BASELINE shadow diagnostics. No alert, probability or legitimacy verdict. */
internal class ScopedSnapshotEvaluator(private val extractor: SpanishClauseExtractor = SpanishClauseExtractor()) {
    private data class Entry(val revision: ContextEvent.Revision, val fact: ExtractedClauseFact, val index: Int,
        val governanceSupport: ScopedSupport? = null, val continuityUnconfirmed: Boolean = false)
    fun evaluate(snapshot: ContextSnapshot): ScopedEvaluation {
        val revisions = snapshot.revisions.sortedBy { it.offset }
        val invalid = revisions.size > 64 || revisions.sumOf { it.rawText.length.toLong() } > 16000L ||
            revisions.any { it.offset < 0 || it.endOffset <= it.offset || it.session != snapshot.session || it.generation != snapshot.generation } ||
            revisions.zipWithNext().any { (a,b) -> a.endOffset > b.offset }
        if (invalid) return ScopedEvaluation(ScopedDecisionState.INSUFFICIENT, emptyList(), true, listOf("INVALID_OR_OVERFLOW_SNAPSHOT_NO_TRUNCATION"))
        val extractions = revisions.map { extractor.extract(it.rawText) }
        val entries = revisions.flatMapIndexed { index, revision -> extractions[index].facts.map { Entry(revision,it,index) } }.toMutableList()
        val continuityReasons=mutableListOf<String>()
        // Only a pending final clause and the immediately following first clause may
        // establish protective/report governance. No transcript-wide concatenation.
        for(index in 1 until revisions.size) {
            val leftRevision=revisions[index-1]; val rightRevision=revisions[index]
            val left=extractions[index-1].facts.lastOrNull() ?: continue
            val right=extractions[index].facts.firstOrNull() ?: continue
            val leftText=leftRevision.rawText.substring(left.clauseSpan.start)
            val rightText=rightRevision.rawText.substring(0,right.clauseSpan.end)
            if(ProtectedClauseContinuity.candidate(leftText,rightText) == null) continue
            val target=entries.indexOfFirst { it.index == index && it.fact.scopeKey == right.scopeKey }
            if(target < 0) continue
            val usable=leftRevision.endOffset == rightRevision.offset && !leftRevision.provisional && !rightRevision.provisional &&
                !leftRevision.textTruncated && !rightRevision.textTruncated && !snapshot.incomplete && snapshot.unknownRanges.isEmpty()
            val resolved=if(usable) ProtectedClauseContinuity.resolve(leftText,rightText,left.clauseSpan.start,0,extractor) else null
            if(resolved != null && resolved.fact.validFor(rightRevision.rawText)) {
                entries[target]=Entry(rightRevision,resolved.fact,index,
                    ScopedSupport(leftRevision.offset,leftRevision.endOffset,false,resolved.leftSpan))
                continuityReasons += "EXPLICIT_FINAL_BOUNDARY_GOVERNANCE"
            } else {
                // A pending governor cannot be silently ignored while presenting the
                // continuation as a confirmed current request across uncertain audio.
                entries[target]=entries[target].copy(continuityUnconfirmed=true)
                continuityReasons += "BOUNDARY_GOVERNANCE_UNCONFIRMED"
            }
        }
        val incomplete = snapshot.incomplete || snapshot.unknownRanges.isNotEmpty() || revisions.any { it.textTruncated } ||
            extractions.any { it.incomplete && (it.facts.isEmpty() || it.reasons.isNotEmpty()) } ||
            entries.any { it.continuityUnconfirmed || (it.fact.kind == ClauseKind.ACTION && it.fact.modality == ClauseModality.UNRESOLVED) }
        fun support(entry: Entry) = ScopedSupport(entry.revision.offset, entry.revision.endOffset, entry.revision.provisional, entry.fact.clauseSpan)
        fun connected(a: Entry, b: Entry): Boolean {
            if (kotlin.math.abs(a.index-b.index) > 2) return false
            val interval = revisions.subList(minOf(a.index,b.index), maxOf(a.index,b.index)+1)
            if (interval.zipWithNext().any { (left,right) -> left.endOffset != right.offset }) return false
            return snapshot.unknownRanges.none { unknown ->
                val start=unknown.offset; val end=unknown.endOffset
                start == null || end == null || (start < interval.last().endOffset && interval.first().offset < end)
            }
        }
        fun sameScope(a: Entry, b: Entry): Boolean {
            if (a.fact.requester != b.fact.requester || a.fact.actor != b.fact.actor || !connected(a,b)) return false
            if (a.index == b.index && a.fact.scopeKey == b.fact.scopeKey) return true
            // An explicit demonstrative reference, not mere repeated object/topic, binds.
            return b.fact.explicitReferenceObject != ClauseObject.UNKNOWN &&
                b.fact.explicitReferenceObject == a.fact.objectType && a.index <= b.index
        }
        val pressure = setOf(ClauseTactic.URGENCY,ClauseTactic.THREAT,ClauseTactic.SECRECY,ClauseTactic.ISOLATION,ClauseTactic.OBSTRUCTION)
        val decisions = entries.map { entry ->
            val fact=entry.fact
            var state=ScopedDecisionState.OBSERVATION_ONLY
            var reason="LINGUISTIC_OBSERVATION_NOT_VERIFIED_TRUTH"
            val supports=mutableListOf(support(entry))
            entry.governanceSupport?.let { supports += it }
            if(entry.continuityUnconfirmed) {
                state=ScopedDecisionState.INSUFFICIENT; reason="BOUNDARY_GOVERNANCE_UNCONFIRMED"
            } else if(entry.governanceSupport != null) {
                reason="EXPLICIT_FINAL_BOUNDARY_${fact.modality.name}_OBSERVATION"
            } else if (fact.kind == ClauseKind.ACTION && fact.modality == ClauseModality.UNRESOLVED) {
                state=ScopedDecisionState.INSUFFICIENT; reason="UNRESOLVED_ACTION_GRAMMAR"
            } else if (fact.kind == ClauseKind.ACTION && fact.modality == ClauseModality.CURRENT_REQUEST) {
                state=ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED; reason="CURRENT_REQUEST_PURPOSE_UNVERIFIED"
                if (fact.action == ClauseAction.UNKNOWN || fact.actor == ClauseParticipant.UNKNOWN || fact.requester == ClauseParticipant.UNKNOWN) {
                    state=ScopedDecisionState.INSUFFICIENT; reason="UNKNOWN_ACTION_OR_PARTICIPANTS"
                } else {
                    val sensitive = fact.action == ClauseAction.DISCLOSE && fact.objectType in setOf(ClauseObject.CREDENTIAL,ClauseObject.AUTHENTICATION_CODE) ||
                        fact.action == ClauseAction.AUTHORIZE && fact.objectType == ClauseObject.REMOTE_ACCESS
                    if (sensitive && fact.actor == ClauseParticipant.ADDRESSEE && fact.recipient in setOf(ClauseParticipant.CALLER,ClauseParticipant.THIRD_PARTY) &&
                        fact.channel == ClauseChannel.EXTERNAL_DECLARED && fact.declaredPurpose != null) {
                        val pair=entries.firstOrNull { other ->
                            other.fact.modality == ClauseModality.CURRENT_REQUEST && sameScope(entry,other) && other.fact.tactics.any { it in pressure } &&
                                revisions.subList(minOf(entry.index,other.index),maxOf(entry.index,other.index)+1).none { it.provisional || it.textTruncated }
                        }
                        if (pair != null && !incomplete) {
                            state=ScopedDecisionState.PRECAUTION_CANDIDATE; reason="SENSITIVE_REQUEST_SCOPED_PRESSURE_DECLARED_PURPOSE_UNVERIFIED"
                            if (pair != entry) supports += support(pair)
                        }
                    }
                }
            }
            ScopedDecision(state,fact,supports,reason)
        }
        val states=decisions.map { it.state }
        val state=when {
            incomplete -> ScopedDecisionState.INSUFFICIENT
            ScopedDecisionState.PRECAUTION_CANDIDATE in states -> ScopedDecisionState.PRECAUTION_CANDIDATE
            ScopedDecisionState.INSUFFICIENT in states -> ScopedDecisionState.INSUFFICIENT
            ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED in states -> ScopedDecisionState.REQUEST_OBSERVED_PURPOSE_UNVERIFIED
            else -> ScopedDecisionState.OBSERVATION_ONLY
        }
        val behavior=ScopedBehaviorDetector().detect(snapshot,decisions)
        val possible=PossibleRiskContextDetector().detect(snapshot,decisions)
        return ScopedEvaluation(state,decisions,incomplete,(snapshot.unknownReasons + extractions.flatMap { it.reasons } + continuityReasons +
            if(behavior.overflow || possible.overflow) listOf("BEHAVIOR_WARNING_BOUND_REACHED") else emptyList()).distinct(),
            behaviorWarnings=(behavior.warnings+possible.warnings).take(64),
            behaviorWarningsOverflow=behavior.overflow || possible.overflow || behavior.warnings.size+possible.warnings.size>64)
    }
}
