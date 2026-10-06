package com.app.dectectarllamadas.context.semantic

import com.app.semanticbridge.LocalWindowModel.EvaluationProfile
import java.util.Collections

internal enum class SemanticWindowOmissionReason { COMPONENT_EXCLUDED, MODEL_BUDGET_OMITTED }
internal data class SemanticWindowOmission(val reason: SemanticWindowOmissionReason,
    val originals: List<SemanticSegment>)
internal enum class SemanticWindowFailure {
    INPUT_CONTEXT_OVERFLOW, OUTPUT_CAP, ERROR, CANCELLED, INSUFFICIENT
}
internal enum class SemanticPlanUnknown {
    INVALID_SOURCE, AUTHORITY_CHANGED, NOT_RETRYABLE, RETRY_EXHAUSTED, NEWEST_FRAGMENT_OVERSIZE
}
/** A selected ORIGINAL window, never a claim about the entire call. Aggregate input flags
 * retain their existing ambiguous meaning: this API cannot distinguish ledger eviction
 * from lost capture. Omission records cover ONLY originals visible in the parent input.
 * No token-fit prediction, semantic anchors, generated summary or SDK operation lives here.
 * Inputs are validated SemanticInput originals, NOT raw replay-body JSON: blank ASR
 * fragments are rejected rather than converted into fictional complete coverage. */
internal class SemanticWindowPlan internal constructor(
    val parentAuthoritySequence: Long,
    val parentAuthority: SemanticInput,
    val selectedBinding: SemanticOriginalWindow,
    val omissions: List<SemanticWindowOmission>,
    val attempt: Int
) {
    val parentAuthorityFingerprint: String get() = parentAuthority.fingerprint
    val selectedOriginals: List<SemanticSegment> get() = selectedBinding.fragments
    val scopeStart: Long get() = selectedOriginals.first().start
    val scopeEnd: Long get() = selectedOriginals.last().end
    // Even no omission proves only coverage of a bounded SemanticInput, not a whole call.
    val wholeCallConclusionAllowed: Boolean get() = false
    /** Metadata only: never journal original text or generated early-call identities. */
    fun journalFields():Map<String,Any?> = mapOf(
        "parent_authority_fingerprint" to parentAuthorityFingerprint,"parent_authority_sequence" to parentAuthoritySequence,
        "selected_request_key" to selectedBinding.requestKey,"plan_attempt" to attempt,
        "selected_scope_start" to scopeStart,"selected_scope_end" to scopeEnd,
        "selected_source_starts" to selectedOriginals.map{it.start},"selected_source_ends" to selectedOriginals.map{it.end},
        "selected_revision_ns" to selectedOriginals.map{it.revisionNs},
        "selected_original_sha256s" to selectedOriginals.map { java.security.MessageDigest.getInstance("SHA-256")
            .digest(it.text.toByteArray(Charsets.UTF_8)).joinToString(""){b->"%02x".format(b.toInt() and 255)} },
        "visible_omitted_starts" to omissions.flatMap{it.originals}.map{it.start},
        "visible_omitted_ends" to omissions.flatMap{it.originals}.map{it.end},
        "visible_omission_reasons" to omissions.flatMap{o->o.originals.map{o.reason.name}},
        "selected_capture_incomplete" to selectedBinding.input.incomplete,
        "selected_window_truncated" to selectedBinding.input.truncated,
        "aggregate_capture_vs_eviction_unknown" to true,"whole_call_conclusion_allowed" to false)

}
internal data class SemanticPlanningResult(val plan: SemanticWindowPlan? = null,
    val unknown: SemanticPlanUnknown? = null)

/** Pure planner. Experimental coordinator/scorer integration gets at most
 * one smaller suffix; success/actual token safety must still be established by the caller.
 * Authority must be checked again at send/publication linearization, not just here. */
internal object SemanticWindowPlanner {
    private fun <T> frozen(values: List<T>): List<T> = Collections.unmodifiableList(ArrayList(values))
    private fun freeze(input: SemanticInput) = input.copy(components = frozen(input.components.map {
        SemanticComponent(frozen(it.segments))
    }))
    private fun valid(input: SemanticInput): Boolean {
        val all = input.components.flatMap { it.segments }
        return input.session != null && !input.closed && input.generation >= 0 &&
            input.fingerprint.isNotBlank() && input.components.isNotEmpty() &&
            input.components.none { it.segments.isEmpty() } &&
            all.map { it.id }.distinct().size == all.size &&
            all.all { it.id.isNotBlank() && it.text.isNotBlank() && it.start >= 0 && it.end > it.start } &&
            input.components.all { c -> c.segments.zipWithNext().all { (a,b) -> a.end == b.start } } &&
            input.components.zipWithNext().all { (a,b) -> a.segments.last().end < b.segments.first().start }
    }
    fun first(parent: SemanticInput, authoritySequence: Long,
        profile: EvaluationProfile): SemanticPlanningResult {
        if(authoritySequence < 0 || !valid(parent)) return SemanticPlanningResult(unknown=SemanticPlanUnknown.INVALID_SOURCE)
        val source = freeze(parent)
        val omissions = source.components.dropLast(1).map {
            SemanticWindowOmission(SemanticWindowOmissionReason.COMPONENT_EXCLUDED,it.segments)
        }
        return build(source,authoritySequence,source.components.last().segments,omissions,0,profile)
    }
    private fun build(parent: SemanticInput, sequence: Long, selected: List<SemanticSegment>,
        omissions: List<SemanticWindowOmission>, attempt: Int, profile: EvaluationProfile): SemanticPlanningResult {
        val originals = frozen(selected)
        val selectedInput = parent.copy(components=frozen(listOf(SemanticComponent(originals))),
            truncated=parent.truncated || omissions.isNotEmpty())
        val binding = SemanticWindowBinding.bind(selectedInput,profile)
            ?: return SemanticPlanningResult(unknown=SemanticPlanUnknown.INVALID_SOURCE)
        // Binding copies its list; freeze the copy too so source/plan cannot be modified externally.
        return SemanticPlanningResult(SemanticWindowPlan(sequence,parent,binding.copy(fragments=frozen(binding.fragments)),
            frozen(omissions.map { it.copy(originals=frozen(it.originals)) }),attempt))
    }
    /** Exact parent content/provenance AND caller sequence; fingerprint alone is not sufficient. */
    fun authorityIsCurrent(plan: SemanticWindowPlan, current: SemanticInput, sequence: Long): Boolean =
        sequence == plan.parentAuthoritySequence && valid(current) && current == plan.parentAuthority

    fun retry(plan: SemanticWindowPlan, failure: SemanticWindowFailure,
        current: SemanticInput, authoritySequence: Long): SemanticPlanningResult {
        if(!authorityIsCurrent(plan,current,authoritySequence))
            return SemanticPlanningResult(unknown=SemanticPlanUnknown.AUTHORITY_CHANGED)
        if(failure != SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW)
            return SemanticPlanningResult(unknown=SemanticPlanUnknown.NOT_RETRYABLE)
        if(plan.attempt != 0) return SemanticPlanningResult(unknown=SemanticPlanUnknown.RETRY_EXHAUSTED)
        val selected = plan.selectedOriginals
        if(selected.size == 1) return SemanticPlanningResult(unknown=SemanticPlanUnknown.NEWEST_FRAGMENT_OVERSIZE)
        val removedCount = (selected.size + 1) / 2
        val omitted = SemanticWindowOmission(SemanticWindowOmissionReason.MODEL_BUDGET_OMITTED,
            frozen(selected.take(removedCount)))
        return build(plan.parentAuthority,plan.parentAuthoritySequence,selected.drop(removedCount),
            plan.omissions + omitted,1,plan.selectedBinding.profile)
    }
    fun supports(profile:EvaluationProfile):Boolean = profile in setOf(EvaluationProfile.V12,EvaluationProfile.V14,EvaluationProfile.V15)
    /** Reconstruct the plan from its exact parent to reject forged selection/omissions. */
    fun validForParent(plan:SemanticWindowPlan,parent:SemanticInput,sequence:Long?=null):Boolean {
        if(!supports(plan.selectedBinding.profile) || plan.parentAuthority!=parent ||
            (sequence!=null && sequence!=plan.parentAuthoritySequence)) return false
        val first=first(parent,plan.parentAuthoritySequence,plan.selectedBinding.profile).plan ?: return false
        val expected=when(plan.attempt) {
            0->first
            1->retry(first,SemanticWindowFailure.INPUT_CONTEXT_OVERFLOW,parent,plan.parentAuthoritySequence).plan
            else->null
        } ?: return false
        return expected.selectedBinding==plan.selectedBinding && expected.omissions==plan.omissions
    }
    /** Original presence ONLY, not current authority or semantic-context compatibility.
     * It may support a clearly HISTORICAL record after append-only updates, never promote
     * an old category to CURRENT or infer who/why from omitted originals. Gaps, corrections
     * and component changes inside the selected interval fail this exact contiguous check. */
    fun selectedOriginalsStillPresent(plan: SemanticWindowPlan, current: SemanticInput): Boolean {
        val parent = plan.parentAuthority
        if(!valid(current) || current.session != parent.session || current.generation != parent.generation ||
            current.incomplete != parent.incomplete || current.truncated != parent.truncated) return false
        val before = plan.selectedOriginals
        return current.components.any { component ->
            component.segments.windowed(before.size).any { it == before }
        }
    }
}
