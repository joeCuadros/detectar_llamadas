package com.app.dectectarllamadas.context.extractor

/** UTF-16 offsets into the unchanged ASR string, NOT word/audio timestamps. */
internal data class Utf16Span(val start: Int, val end: Int) {
    fun validFor(text: String) = start >= 0 && end > start && end <= text.length
}
internal enum class ClauseKind { IDENTITY, ACTION, TACTIC, CONTEXT }
internal enum class ClauseModality { CURRENT_REQUEST, ADVICE, NEGATED, REPORTED, HYPOTHETICAL, STATEMENT, UNRESOLVED }
internal enum class ClauseParticipant { CALLER, ADDRESSEE, THIRD_PARTY, SELF, UNKNOWN }
internal enum class ClauseAction { DISCLOSE, TRANSFER, PAY, REQUEST_MONEY, INSTALL, AUTHORIZE, OPEN_LINK, SEND_DOCUMENT, SHARE_SCREEN, STAY_ON_LINE, AVOID_VERIFY, CHANGE_CREDENTIAL, SELF_ENTER_CREDENTIAL, UNKNOWN }
internal enum class ClauseObject { CREDENTIAL, AUTHENTICATION_CODE, REFERENCE_CODE, POSTAL_CODE, GENERIC_CODE, INVOICE, VERIFICATION, MONEY, SOFTWARE, REMOTE_ACCESS, LINK, DOCUMENT, SCREEN, CALL, UNKNOWN }
internal enum class ClauseChannel { EXTERNAL_DECLARED, OFFICIAL_CLAIMED, UNKNOWN }
internal enum class ClauseTactic { URGENCY, THREAT, REWARD, AUTHORITY, SECRECY, ISOLATION, TRUST, OBSTRUCTION }
internal enum class ClausePhase { OPENING, DEVELOPMENT, ACTION }
internal enum class ScopedDecisionState { OBSERVATION_ONLY, REQUEST_OBSERVED_PURPOSE_UNVERIFIED, PRECAUTION_CANDIDATE, INSUFFICIENT }

/** Optional clause-level observation. Values are linguistic observations, not identity/purpose verification. */
internal data class ExtractedClauseFact(
    val kind: ClauseKind, val modality: ClauseModality, val clauseSpan: Utf16Span,
    val scopeKey: String,
    val action: ClauseAction = ClauseAction.UNKNOWN,
    val objectType: ClauseObject = ClauseObject.UNKNOWN,
    val requester: ClauseParticipant = ClauseParticipant.UNKNOWN,
    val actor: ClauseParticipant = ClauseParticipant.UNKNOWN,
    val recipient: ClauseParticipant = ClauseParticipant.UNKNOWN,
    val channel: ClauseChannel = ClauseChannel.UNKNOWN,
    val declaredIdentity: String? = null, val declaredPurpose: String? = null,
    val tactics: Set<ClauseTactic> = emptySet(),
    val phase: ClausePhase = ClausePhase.DEVELOPMENT,
    val fieldSupports: Map<String, Utf16Span> = emptyMap(),
    /** Only an explicit demonstrative object-reference may link another clause. */
    val explicitReferenceObject: ClauseObject = ClauseObject.UNKNOWN
) {
    fun validFor(text: String): Boolean = clauseSpan.validFor(text) &&
        fieldSupports.values.all { it.validFor(text) && it.start >= clauseSpan.start && it.end <= clauseSpan.end }
}
internal data class ClauseExtraction(val facts: List<ExtractedClauseFact>,
    val incomplete: Boolean = false, val reasons: List<String> = emptyList())
internal data class ScopedSupport(val sourceStart: Long, val sourceEnd: Long,
    val provisional: Boolean, val span: Utf16Span)
internal data class ScopedDecision(val state: ScopedDecisionState,
    val fact: ExtractedClauseFact, val supports: List<ScopedSupport>, val reason: String)
internal enum class BehaviorWarningKind { COERCIVE_REQUEST, SENSITIVE_DISCLOSURE, PAYMENT_PRESSURE, REMOTE_CONTROL_PRESSURE, POSSIBLE_CONTEXTUAL_REQUEST, CONTEXTUAL_FRAUD_PATTERN }
internal enum class BehaviorEvidenceKind { REQUEST_VERB, REQUESTER, ACTOR, OBJECT, DEADLINE, ADVERSE_CONSEQUENCE, PRESSURE, EXTERNAL_CHANNEL, DECLARED_PURPOSE, DIRECTIONAL_UNRESOLVED_CUE, CONTEXT_PRESSURE, CLAIMED_IDENTITY, MONEY_MOVEMENT, REMOTE_ACCESS, FAMILY_EMERGENCY }
internal data class BehaviorEvidence(val kind:BehaviorEvidenceKind,val support:ScopedSupport)
/** Observable conduct, not a fraud classification, probability or automatic block. */
internal data class ScopedBehaviorWarning(val kind:BehaviorWarningKind,val heading:String,val detail:String,
    val revisable:Boolean,val action:ClauseAction,val objectType:ClauseObject,val evidence:List<BehaviorEvidence>)
internal data class ScopedBehaviorResult(val warnings:List<ScopedBehaviorWarning>,val overflow:Boolean=false)
internal data class ScopedEvaluation(val state: ScopedDecisionState,
    val decisions: List<ScopedDecision>, val incomplete: Boolean,
    val reasons: List<String>, val baseline: String = "NONE",
    val automaticAlert: Boolean = false, val identityVerified: Boolean = false,
    val behaviorWarnings:List<ScopedBehaviorWarning> = emptyList(),val behaviorWarningsOverflow:Boolean=false)
