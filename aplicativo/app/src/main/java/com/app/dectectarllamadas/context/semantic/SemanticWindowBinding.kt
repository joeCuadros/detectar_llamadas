package com.app.dectectarllamadas.context.semantic

import java.nio.ByteBuffer
import java.security.MessageDigest
import com.app.semanticbridge.LocalWindowModel.EvaluationProfile

/** Whole authoritative input-window hypothesis, NOT extracted/model-selected evidence. */
internal data class SemanticWindowHypothesis(val category: CompactSemanticCategory, val requestKey: String,
    val captureIncomplete: Boolean=false,val windowTruncated: Boolean=false,
    val profile:EvaluationProfile=EvaluationProfile.V8)
internal data class SemanticOriginalWindow(val text: String?,val requestKey: String,val input: SemanticInput,
    val fragments:List<SemanticSegment>,val profile:EvaluationProfile=EvaluationProfile.V8)
internal object SemanticWindowBinding {
    fun bind(input: SemanticInput,profile:EvaluationProfile=EvaluationProfile.V8): SemanticOriginalWindow? {
        if(input.session==null || input.closed || input.generation<0 || input.fingerprint.isBlank() || input.components.size!=1) return null
        val segments=input.components.single().segments
        if(segments.isEmpty() || segments.size>32 || segments.any { it.text.isBlank() || it.start<0 || it.end<=it.start } ||
            segments.zipWithNext().any { (a,b) -> a.end!=b.start } || segments.map{it.id}.distinct().size!=segments.size) return null
        if(segments.sumOf{it.text.length}>12000) return null // Never crop authoritative text here.
        // There is no truthful single original String across independent ASR fragments.
        // A separately gated fragments profile must consume these exact originals, not join words.
        val text=segments.singleOrNull()?.text
        val digest=MessageDigest.getInstance("SHA-256")
        fun field(value:Any?) { val bytes=value.toString().toByteArray(Charsets.UTF_8)
            digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array()); digest.update(bytes) }
        field(profile.id); field(profile.promptSha)
        // Preserve historical V8 binding bytes; new profiles bind schema and envelope as well.
        if(profile!=EvaluationProfile.V8) {field(profile.schemaSha);field(profile.envelopeKind)}
        field(input.session)
        field(input.generation); field(input.fingerprint)
        field(input.incomplete); field(input.truncated)
        segments.forEach { field(it.id); field(it.start); field(it.end); field(it.text); field(it.revisionNs); field(it.provisional) }
        val key=digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
        return SemanticOriginalWindow(text,key,input,segments.toList(),profile)
    }
}
internal object LocalSemanticConstants {
    const val PROMPT_SHA="c7dcc6fe072187db31d0f8c98e818041e343f32a3968950e2e3cfc334fda139b"
    const val MODEL_SHA="181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
}
