package com.app.dectectarllamadas.context.extractor

import com.app.dectectarllamadas.context.ContextSnapshot

/** Literal evidence primitives over one current clause, not a trained fraud model. */
internal class ScopedBehaviorDetector {
    companion object {
        private const val WORD="[\\p{L}\\p{M}\\p{N}_]"
        private fun bounded(pattern:String)=Regex("(?<!$WORD)(?:$pattern)(?!$WORD)",RegexOption.IGNORE_CASE)
        private val literalRequest=bounded("comp[aá]rteme|comp[aá]rtame|facil[ií]tame|facil[ií]teme|dicta|dicte|entrega|entregue|m[aá]ndame|m[aá]ndeme|mu[eé]strame|mu[eé]streme|l[eé]eme|l[eé]emelo|l[eé]amelo|deposita|deposite|activa|active|autor[ií]zame|autor[ií]ceme|(?:necesito|quiero|te pido|le pido|hace falta|es necesario|es preciso) que\\s+(?:(?:me|nos)\\s+)?(?:compartas|comparta|dictes|dicte|entregues|entregue|env[ií]es|env[ií]e|facilites|facilite|comuniques|proporciones|indiques|pases|digas|transfieras|instales|autorices)|dime|d[ií]game|dame|comparte|comparta|env[ií]a(?:me)?|env[ií]e(?:me)?|facilita|facilite|transfiere|transfiera|mueve|mueva|paga|pague|instala|instale|autoriza|autorice|permite|permita|abre|abra|manda|mande|comun[ií]came|proporci[oó]name|ind[ií]came|entr[eé]game|p[aá]same|d[ií]ctame|necesitas|debes|te pido|le pido|quiero que|puedes")
        private val deadline=bounded("(?:antes de|en|dentro de)\\s+(?:un|una|uno|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|[1-9][0-9]?|1[01][0-9]|120)\\s+(?:minutos?|segundos?)")
        private val consequence=bounded("(?:o\\s+)?(?:perder[aá]s\\s+(?:el|tu|su)\\s+(?:acceso|cuenta|dinero|saldo|reserva|servicio)|bloquearemos\\s+(?:tu|su|la)\\s+cuenta|se bloquear[aá]\\s+(?:tu|su|la)\\s+cuenta|ser[aá]s\\s+detenido|cortaremos\\s+(?:tu|su|el)\\s+servicio)")
        // Local polarity belongs to each primitive, not only to the request verb.
        // A bounded negative governor suppresses evidence; it never rewrites text.
        private val negativeGovernor=Regex("(?<!$WORD)(?:no|nunca|jam[aá]s|tampoco|ni)(?:\\s+[\\p{L}\\p{M}]+){0,3}\\s*$",RegexOption.IGNORE_CASE)
        private val pressure=setOf(ClauseTactic.URGENCY,ClauseTactic.THREAT,ClauseTactic.SECRECY,ClauseTactic.ISOLATION,ClauseTactic.OBSTRUCTION)
        private const val MAX_WARNINGS=64
    }
    fun detect(snapshot:ContextSnapshot,decisions:List<ScopedDecision>):ScopedBehaviorResult {
        if(snapshot.closed) return ScopedBehaviorResult(emptyList())
        val warnings=mutableListOf<ScopedBehaviorWarning>()
        var overflow=false
        for(decision in decisions) {
            val fact=decision.fact
            if(fact.kind!=ClauseKind.ACTION || fact.modality!=ClauseModality.CURRENT_REQUEST ||
                fact.requester==ClauseParticipant.UNKNOWN || fact.actor==ClauseParticipant.UNKNOWN ||
                decision.reason=="BOUNDARY_GOVERNANCE_UNCONFIRMED") continue
            val ownSupport=decision.supports.firstOrNull() ?: continue
            val revision=snapshot.revisions.singleOrNull { it.offset==ownSupport.sourceStart && it.endOffset==ownSupport.sourceEnd } ?: continue
            if(revision.session!=snapshot.session || revision.generation!=snapshot.generation) continue
            if(revision.textTruncated || revision.rawText.isBlank() || !fact.validFor(revision.rawText)) continue
            if(snapshot.unknownRanges.any { unknown ->
                val start=unknown.offset;val end=unknown.endOffset
                start==null || end==null || (start<revision.endOffset && revision.offset<end)
            }) continue
            val requestSpan=fact.fieldSupports["request"] ?: continue
            if(!literalRequest.matches(revision.rawText.substring(requestSpan.start,requestSpan.end))) continue
            fun evidence(kind:BehaviorEvidenceKind,span:Utf16Span)=BehaviorEvidence(kind,
                ScopedSupport(revision.offset,revision.endOffset,revision.provisional,span))
            val base=listOf(evidence(BehaviorEvidenceKind.REQUEST_VERB,requestSpan),
                evidence(BehaviorEvidenceKind.REQUESTER,fact.fieldSupports["requester"] ?: requestSpan),
                evidence(BehaviorEvidenceKind.ACTOR,fact.fieldSupports["actor"] ?: fact.fieldSupports["actor:third"] ?: requestSpan))
            val clause=revision.rawText.substring(fact.clauseSpan.start,fact.clauseSpan.end)
            fun locallyNegatedAt(start:Int)=negativeGovernor.containsMatchIn(clause.substring(maxOf(0,start-128),start))
            fun matchingSpan(pattern:Regex):Utf16Span? = pattern.findAll(clause).firstOrNull {
                !locallyNegatedAt(it.range.first)
            }?.let { Utf16Span(fact.clauseSpan.start+it.range.first,fact.clauseSpan.start+it.range.last+1) }
            val deadlineSpan=matchingSpan(deadline);val consequenceSpan=matchingSpan(consequence)
            val pressureSpans=fact.tactics.filter { it in pressure }.mapNotNull { fact.fieldSupports["tactic:$it"] }
                .filterNot { locallyNegatedAt(it.start-fact.clauseSpan.start) }
            val objectEvidence=fact.fieldSupports["object"]?.let { listOf(evidence(BehaviorEvidenceKind.OBJECT,it)) } ?: emptyList()
            fun add(kind:BehaviorWarningKind,heading:String,detail:String,extra:List<BehaviorEvidence>) {
                if(warnings.size>=MAX_WARNINGS) { overflow=true; return }
                warnings += ScopedBehaviorWarning(kind,heading,detail,revision.provisional,fact.action,fact.objectType,(base+extra).distinct())
            }
            if(deadlineSpan!=null && consequenceSpan!=null) {
                add(BehaviorWarningKind.COERCIVE_REQUEST,"Solicitud con coacción observable · no confirma fraude",
                    if(fact.objectType==ClauseObject.UNKNOWN) "Dato solicitado no reconocido; se observa una petición con plazo y consecuencia adversa. No confirma fraude."
                    else "Se observa una petición con plazo y consecuencia adversa. Su legitimidad no está verificada.",
                    objectEvidence+listOf(evidence(BehaviorEvidenceKind.DEADLINE,deadlineSpan),evidence(BehaviorEvidenceKind.ADVERSE_CONSEQUENCE,consequenceSpan)))
            }
            if(fact.action==ClauseAction.DISCLOSE && fact.objectType in setOf(ClauseObject.CREDENTIAL,ClauseObject.AUTHENTICATION_CODE) &&
                fact.requester==ClauseParticipant.CALLER && fact.actor==ClauseParticipant.ADDRESSEE && objectEvidence.isNotEmpty()) {
                add(BehaviorWarningKind.SENSITIVE_DISCLOSURE,"Precaución: solicitud de información sensible · no confirma fraude",
                    "Se solicita comunicar una credencial o código de autenticación. Finalidad e identidad no verificadas; no compartas información sensible sin verificar el canal.",objectEvidence)
            }
            if(fact.action in setOf(ClauseAction.TRANSFER,ClauseAction.PAY) && fact.objectType==ClauseObject.MONEY && fact.channel==ClauseChannel.EXTERNAL_DECLARED && pressureSpans.isNotEmpty()) {
                val channel=fact.fieldSupports.entries.firstOrNull { it.key.startsWith("channel:") }?.value
                if(channel!=null) add(BehaviorWarningKind.PAYMENT_PRESSURE,"Transferencia con presión observable · no confirma fraude",
                    "Se solicita una transferencia por un canal declarado externo junto con presión. Verifica el destinatario por un medio independiente.",
                    objectEvidence+listOf(evidence(BehaviorEvidenceKind.EXTERNAL_CHANNEL,channel))+pressureSpans.map { evidence(BehaviorEvidenceKind.PRESSURE,it) })
            }
            if(fact.action==ClauseAction.AUTHORIZE && fact.objectType==ClauseObject.REMOTE_ACCESS && pressureSpans.isNotEmpty()) {
                add(BehaviorWarningKind.REMOTE_CONTROL_PRESSURE,"Control remoto con presión observable · no confirma fraude",
                    "Se solicita acceso remoto junto con presión u obstaculización. Identidad y propósito no verificados.",
                    objectEvidence+pressureSpans.map { evidence(BehaviorEvidenceKind.PRESSURE,it) })
            }
        }
        return ScopedBehaviorResult(warnings.toList(),overflow)
    }
}
