package com.app.dectectarllamadas.context.fraud

import com.app.dectectarllamadas.context.extractor.BehaviorEvidence
import com.app.dectectarllamadas.context.extractor.BehaviorEvidenceKind
import com.app.dectectarllamadas.context.extractor.BehaviorWarningKind
import com.app.dectectarllamadas.context.extractor.ClauseAction
import com.app.dectectarllamadas.context.extractor.ClauseObject
import com.app.dectectarllamadas.context.extractor.ScopedBehaviorWarning
import com.app.dectectarllamadas.context.extractor.ScopedSupport

/** Maps a call-level assessment (level >= POSSIBLE) to the existing behavior-warning UI path. */
internal object ContextualFraudWarning {
    private const val ADVICE = "No compartas claves ni códigos, no transfieras; cuelga y llama tú al número oficial."
    private const val EXTORTION_ADVICE = "No pagues ni des datos; cuelga y llama a la policía (105)."

    private val HEADLINES = mapOf(
        FraudPattern.CREDENTIAL_HARVEST to "piden tu clave o código",
        FraudPattern.IMPERSONATION_PRESSURE to "supuesta entidad presiona por tus datos o tu dinero",
        FraudPattern.PAYMENT_PRESSURE to "presión para transferir dinero",
        FraudPattern.REMOTE_ACCESS_PRESSURE to "piden instalar algo o acceder a tu equipo",
        FraudPattern.FAMILY_EMERGENCY_MONEY to "supuesta emergencia familiar pide dinero",
        FraudPattern.SENSITIVE_DATA_PRESSURE to "presión alrededor de tus claves o códigos",
        FraudPattern.COERCIVE_REQUEST to "te exigen algo con plazo y amenaza",
        FraudPattern.EXTORTION_THREAT to "amenaza de daño o extorsión")

    private val INDICATORS = linkedMapOf(
        FraudConcept.AUTHORITY to "dice ser de un banco, empresa o autoridad",
        FraudConcept.FAMILY_EMERGENCY to "habla de una emergencia de un familiar",
        FraudConcept.HARM_THREAT to "amenaza con hacerte daño a ti o a tu familia",
        FraudConcept.THREAT_CONSEQUENCE to "menciona bloqueos, cargos, deudas u otras consecuencias",
        FraudConcept.PRETEXT to "usa un pretexto (verificar identidad, reembolso, premio, préstamo)",
        FraudConcept.REQUEST to "te pide que entregues o hagas algo",
        FraudConcept.CREDENTIAL to "menciona claves, códigos o datos de tarjeta",
        FraudConcept.MONEY_MOVE to "pide mover dinero (transferencia, depósito, Yape o Plin)",
        FraudConcept.REMOTE_ACCESS to "pide instalar aplicaciones, abrir enlaces o compartir pantalla",
        FraudConcept.URGENCY to "te apura",
        FraudConcept.SECRECY_ISOLATION to "pide no colgar o mantenerlo en secreto")

    fun from(a: CallRiskAssessment): ScopedBehaviorWarning? {
        if (a.level < FraudRiskLevel.POSSIBLE || a.patterns.isEmpty()) return null
        val top = a.patterns.maxWithOrNull(compareBy<FraudPatternHit> { it.level }.thenByDescending { -it.pattern.ordinal })!!.pattern
        val prefix = if (a.level == FraudRiskLevel.HIGH) "Alto riesgo de fraude: " else "Posible fraude: "
        val concepts = a.evidence.map { it.concept }.toSet()
        val indicators = INDICATORS.filterKeys { it in concepts }.values
        val coverage = if (a.coverageIncomplete) " Parte del audio no se entendió; la evaluación puede cambiar." else ""
        val advice = if (top == FraudPattern.EXTORTION_THREAT) EXTORTION_ADVICE else ADVICE
        val detail = "Indicios en la llamada: ${indicators.joinToString("; ")}. $advice$coverage"
        val (action, objectType) = when (top) {
            FraudPattern.CREDENTIAL_HARVEST, FraudPattern.SENSITIVE_DATA_PRESSURE -> ClauseAction.DISCLOSE to ClauseObject.CREDENTIAL
            FraudPattern.COERCIVE_REQUEST -> ClauseAction.UNKNOWN to ClauseObject.UNKNOWN
            FraudPattern.IMPERSONATION_PRESSURE ->
                if (FraudConcept.CREDENTIAL in concepts) ClauseAction.DISCLOSE to ClauseObject.CREDENTIAL else ClauseAction.TRANSFER to ClauseObject.MONEY
            FraudPattern.PAYMENT_PRESSURE, FraudPattern.FAMILY_EMERGENCY_MONEY -> ClauseAction.TRANSFER to ClauseObject.MONEY
            FraudPattern.REMOTE_ACCESS_PRESSURE -> ClauseAction.INSTALL to ClauseObject.REMOTE_ACCESS
            FraudPattern.EXTORTION_THREAT ->
                if (FraudConcept.MONEY_MOVE in concepts) ClauseAction.TRANSFER to ClauseObject.MONEY else ClauseAction.UNKNOWN to ClauseObject.UNKNOWN
        }
        val evidence = a.evidence.map { BehaviorEvidence(evidenceKind(it.concept),
            ScopedSupport(it.fragmentOffset, it.fragmentEnd, it.provisional, it.span)) }
        return ScopedBehaviorWarning(BehaviorWarningKind.CONTEXTUAL_FRAUD_PATTERN, prefix + HEADLINES.getValue(top), detail,
            a.revisable, action, objectType, evidence)
    }

    private fun evidenceKind(c: FraudConcept) = when (c) {
        FraudConcept.AUTHORITY -> BehaviorEvidenceKind.CLAIMED_IDENTITY
        FraudConcept.CREDENTIAL -> BehaviorEvidenceKind.OBJECT
        FraudConcept.REQUEST -> BehaviorEvidenceKind.REQUEST_VERB
        FraudConcept.URGENCY -> BehaviorEvidenceKind.DEADLINE
        FraudConcept.THREAT_CONSEQUENCE -> BehaviorEvidenceKind.ADVERSE_CONSEQUENCE
        FraudConcept.SECRECY_ISOLATION -> BehaviorEvidenceKind.PRESSURE
        FraudConcept.MONEY_MOVE -> BehaviorEvidenceKind.MONEY_MOVEMENT
        FraudConcept.REMOTE_ACCESS -> BehaviorEvidenceKind.REMOTE_ACCESS
        FraudConcept.PRETEXT -> BehaviorEvidenceKind.DECLARED_PURPOSE
        FraudConcept.FAMILY_EMERGENCY -> BehaviorEvidenceKind.FAMILY_EMERGENCY
        FraudConcept.HARM_THREAT -> BehaviorEvidenceKind.ADVERSE_CONSEQUENCE
    }
}
