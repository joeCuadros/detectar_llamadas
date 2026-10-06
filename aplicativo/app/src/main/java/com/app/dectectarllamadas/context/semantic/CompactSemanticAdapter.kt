package com.app.dectectarllamadas.context.semantic

import java.nio.ByteBuffer
import java.security.MessageDigest

/** V6 output has no identities, probabilities, generated quotes or inferred ASR repairs. */
internal enum class CompactSemanticCategory { ORDINARY, PROTECTIVE_OR_REPORTED, RISKY_CURRENT, INSUFFICIENT }
internal data class CompactSemanticOutput(val category: CompactSemanticCategory, val supportIds: List<Int>)
internal data class CompactSemanticAlias(val id: Int, val component: Int, val source: SemanticSegment)
internal enum class CompactSupportGranularity { WHOLE_ORIGINAL_SEGMENT }
/** Bounds are local UTF16; sourceStart/sourceEnd are the original audio-source interval. */
internal data class CompactOriginalSupport(
    val alias: Int, val component: Int, val segmentId: String,
    val utf16Start: Int, val utf16End: Int, val originalText: String,
    val sourceStart: Long, val sourceEnd: Long, val revisionNs: Long, val provisional: Boolean,
    val granularity: CompactSupportGranularity = CompactSupportGranularity.WHOLE_ORIGINAL_SEGMENT)
internal class CompactSemanticWindow internal constructor(
    val input: SemanticInput, val aliases: List<CompactSemanticAlias>, val requestKey: String)
internal data class CompactSemanticAssessment(
    val result: SemanticModelResult, val category: CompactSemanticCategory?,
    val supports: List<CompactOriginalSupport>, val requestKey: String,
    val incomplete: Boolean, val truncated: Boolean)

/** Host-side typed adapter ONLY: no model, JSON parser, alerts or scorer is installed here.
 * Aliases are globally zero-based but retain components: callers must transmit boundaries,
 * incomplete/truncated flags, and exact source text, never flatten disconnected components.
 * Request identity and protocol/prompt version are host metadata, not generated model fields.
 * Whole-segment support is provenance, NOT a localized quotation or semantic verification.
 * ORDINARY/protective categories are observations, never guarantees that a call is safe.
 */
internal object CompactSemanticAdapter {
    const val PROTOCOL_VERSION = "v6-original-segment-aliases-1"
    const val PROMPT_SHA256 = "12496221112a827da6c3ca27daaf6432c9685902537e51a4fba964257155a277"

    fun window(input: SemanticInput): CompactSemanticWindow? {
        if (input.session == null || input.closed || input.generation < 0 || input.fingerprint.isBlank()) return null
        val components = input.components.map { SemanticComponent(it.segments.toList()) }
        val segments = components.flatMap { it.segments }
        if (segments.isEmpty() || segments.size > 64 || segments.sumOf { it.text.length.toLong() } > 12000 ||
            components.any { it.segments.isEmpty() } || segments.map { it.id }.distinct().size != segments.size ||
            segments.any { it.id.isBlank() || it.text.isBlank() || it.start < 0 || it.end <= it.start }) return null
        // Verify actual source continuity, not merely a claimed component number.
        if (components.any { c -> c.segments.zipWithNext().any { (a,b) -> a.end != b.start } } ||
            components.zipWithNext().any { (a,b) -> a.segments.last().end > b.segments.first().start }) return null
        val frozen = input.copy(components = components)
        val aliases = mutableListOf<CompactSemanticAlias>()
        components.forEachIndexed { component, c -> c.segments.forEach { aliases.add(CompactSemanticAlias(aliases.size,component,it)) } }
        val hash = MessageDigest.getInstance("SHA-256")
        fun field(value: Any?) {
            val bytes=value.toString().toByteArray(Charsets.UTF_8)
            hash.update(ByteBuffer.allocate(4).putInt(bytes.size).array()); hash.update(bytes)
        }
        field(PROTOCOL_VERSION); field(PROMPT_SHA256); field(frozen.session); field(frozen.generation)
        field(frozen.fingerprint); field(frozen.incomplete); field(frozen.truncated); field(frozen.closed)
        aliases.forEach { a -> field(a.id); field(a.component); field(a.source.id); field(a.source.start)
            field(a.source.end); field(a.source.text); field(a.source.provisional); field(a.source.revisionNs) }
        val key=hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        return CompactSemanticWindow(frozen,aliases.toList(),key)
    }

    /** responseKey comes from the host job envelope, NEVER from a model-generated claim. */
    fun adapt(window: CompactSemanticWindow, active: SemanticInput, responseKey: String,
        output: CompactSemanticOutput, model: SemanticModelIdentity): CompactSemanticAssessment {
        fun invalid() = CompactSemanticAssessment(SemanticModelResult(SemanticStatus.INVALID_RESULT),
            null,emptyList(),window.requestKey,window.input.incomplete,window.input.truncated)
        val rebuilt=window(window.input)
        if (responseKey != window.requestKey || window(active)?.requestKey != window.requestKey ||
            rebuilt?.requestKey != window.requestKey || rebuilt.aliases != window.aliases) return invalid()
        val identityCheck=SemanticResultValidator.validate(window.input,
            SemanticModelResult(SemanticStatus.AVAILABLE,model=model))
        if(identityCheck.status != SemanticStatus.AVAILABLE) return invalid()
        val ids=output.supportIds.toList()
        if(ids.isEmpty() && output.category == CompactSemanticCategory.INSUFFICIENT)
            return CompactSemanticAssessment(identityCheck.copy(status=SemanticStatus.UNKNOWN),
                output.category,emptyList(),window.requestKey,window.input.incomplete,window.input.truncated)
        if (ids.isEmpty() || ids.size > 8 || ids.distinct().size != ids.size ||
            ids.any { it !in window.aliases.indices }) return invalid()
        val selected=ids.map { window.aliases[it] }
        if (selected.map { it.component }.distinct().size != 1) return invalid()
        val supports=selected.map { a -> CompactOriginalSupport(a.id,a.component,a.source.id,0,
            a.source.text.length,a.source.text,a.source.start,a.source.end,a.source.revisionNs,a.source.provisional) }
        val findings=if (output.category == CompactSemanticCategory.RISKY_CURRENT) listOf(
            SemanticFinding(SemanticIntent.UNKNOWN,SemanticModality.CURRENT,SemanticRisk.INDICATION,
                supports.map { SemanticEvidence(it.segmentId,it.utf16Start,it.utf16End,it.originalText) })) else emptyList()
        val status=if(output.category == CompactSemanticCategory.INSUFFICIENT) SemanticStatus.UNKNOWN else SemanticStatus.AVAILABLE
        // Validate declared model identity even for INSUFFICIENT; never attach an invented backend.
        val validated=SemanticResultValidator.validate(window.input,SemanticModelResult(SemanticStatus.AVAILABLE,findings,model))
        if(validated.status != SemanticStatus.AVAILABLE) return invalid()
        return CompactSemanticAssessment(validated.copy(status=status),output.category,supports,
            window.requestKey,window.input.incomplete,window.input.truncated)
    }
}
