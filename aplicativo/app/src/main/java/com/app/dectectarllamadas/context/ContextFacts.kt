package com.app.dectectarllamadas.context

/** Observed means an explicit ASR-text pattern, NOT verified speech or real-world truth. */
internal enum class ContextFactType {
    CREDENTIAL_REQUEST, MONEY_REQUEST, CODE_REQUEST, DECLARED_IDENTITY, PRESSURE,
    SECRECY, AMBIGUOUS_ASR, AMBIGUOUS_REQUEST, DECLARED_PAYMENT_CONTEXT,
    SENSITIVE_MENTION, ACTION_UNRESOLVED
}
internal enum class ContextFactStrength { EXPLICIT_TEXT, WEAK_CANDIDATE }
internal enum class ContextActor { ADDRESSEE, UNKNOWN }
internal enum class ContextSufficiency(val label: String) {
    INSUFFICIENT("Evidencia insuficiente"), PARTIAL("Evidencia parcial"),
    CONVERGENT("Hechos textuales convergentes"), INCOMPLETE("Captura incompleta")
}
/** Source interval is the bounded group supplying the fact, not an inferred word timestamp.
 * Actor/purpose stay unknown unless explicitly supported; requests are not fraud labels.
 */
internal data class ContextFact(
    val type: ContextFactType,
    val rawText: String,
    val offset: Long,
    val endOffset: Long,
    val provisional: Boolean,
    val strength: ContextFactStrength = ContextFactStrength.EXPLICIT_TEXT,
    val actor: ContextActor = ContextActor.UNKNOWN,
    val purpose: String = "No verificada"
)
