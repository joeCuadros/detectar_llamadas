package com.app.dectectarllamadas.context.extractor

import com.app.dectectarllamadas.context.ContextSnapshot

/** Bounded possible concern over literal text. Never repairs ASR or assigns action/roles. */
internal class PossibleRiskContextDetector {
    companion object {
        private const val WORD="[\\p{L}\\p{M}\\p{N}_]"
        private const val SECRET="(?:contrase[nñ]as?|claves?|pin|credenciales)"
        private fun rx(pattern:String)=Regex(pattern,RegexOption.IGNORE_CASE)
        private val directional=rx("(?<!$WORD)([\\p{L}\\p{M}]{2,20}me)\\s+((?:tu|su)\\s+($SECRET))(?!$WORD)")
        private val entryPurpose=rx("(?<!$WORD)para\\s+(?:poder\\s+)?(?:entrar|acceder|ingresar|iniciar sesi[oó]n)\\s+(?:a|en)\\s+(?:tu|su)\\s+(?:cuenta|correo|banca)(?!$WORD)")
        private val identity=rx("(?<!$WORD)(?:soy|somos|llamo|llamamos)\\s+(?:del?|desde el|en nombre del)\\s+(?:banco|soporte|servicio t[eé]cnico)(?!$WORD)")
        private val urgency=rx("(?<!$WORD)(?:ahora mismo|inmediatamente|urgente|ya mismo)(?!$WORD)")
        private val secrecy=rx("(?<!$WORD)no\\s+(?:(?:lo|le)\\s+)?(?:comente|comentes|cuentes|digas|avises)(?!$WORD)")
        private val negativePrefix=rx("(?<!$WORD)(?:no|nunca|jam[aá]s|tampoco|ni)(?:\\s+[\\p{L}\\p{M}]+){0,3}\\s*$")
        private val localGuard=rx("(?<!$WORD)(?:nunca|jam[aá]s|te recomiendo|recuerda que|es un consejo|no debes|no deber[ií]as|si alguien|si te piden|supongamos|imagina que|en caso de que|me dijo|me dijeron|me pidieron|me pidi[oó]|ejemplo|curso|noticia|denuncia|citar|citando|cita textual)(?!$WORD)")
        private val quoted=rx("[«\"“][^»\"”]*[»\"”]|[«\"“][^»\"”]*$")
        private val denial=rx("(?<!$WORD)no\\s+(?:(?:te|me|se|lo|la)\\s+)*(?:estoy\\s+)?(?:pidiendo|solicitando|pido|solicito|necesito|quiero|env[ií]es|compartas|entregues)(?!$WORD)")
        private val ownEntry=rx("(?<!$WORD)(?:yo|voy a|introduce|ingresa|ingreso|introduje|cambi[eé]|mi contrase[nñ]a)(?!$WORD)")
        private val pendingGovernor=rx("(?:que|:|,)\\s*$")
        private val retraction=rx("(?<!$WORD)no\\s+(?:(?:te|me)\\s+)*(?:necesito|solicito|pido|env[ií]es|compartas|entregues)\\s+(?:tu|su)\\s+$SECRET(?!$WORD)")
        private val suppressed=setOf(ClauseModality.ADVICE,ClauseModality.NEGATED,ClauseModality.REPORTED,ClauseModality.HYPOTHETICAL)
        private const val MAX_REVISION_CHARS=1800
        private const val MAX_WARNINGS=64
    }
    fun detect(snapshot:ContextSnapshot,decisions:List<ScopedDecision>):ScopedBehaviorResult {
        if(snapshot.closed || snapshot.session==null || snapshot.revisions.size>64 ||
            snapshot.revisions.sumOf { it.rawText.length.toLong() }>16000L) return ScopedBehaviorResult(emptyList())
        val revisions=snapshot.revisions.sortedBy { it.offset }
        if(revisions.any { it.offset<0 || it.endOffset<=it.offset || it.session!=snapshot.session || it.generation!=snapshot.generation } ||
            revisions.zipWithNext().any { (a,b)->a.endOffset>b.offset }) return ScopedBehaviorResult(emptyList())
        val warnings=mutableListOf<ScopedBehaviorWarning>()
        var overflow=false
        for((index,revision) in revisions.withIndex()) {
            val text=revision.rawText
            if(revision.textTruncated || text.length !in 1..MAX_REVISION_CHARS || snapshot.unknownRanges.any {
                    it.session!=snapshot.session || it.generation!=snapshot.generation || it.offset==null || it.endOffset==null ||
                        it.endOffset<=it.offset || (it.offset<revision.endOffset && revision.offset<it.endOffset)
                }) continue
            val local=decisions.filter { it.supports.firstOrNull()?.let { s->s.sourceStart==revision.offset && s.sourceEnd==revision.endOffset }==true }
            val previousRevisionText=revisions.getOrNull(index-1)?.rawText
            if(previousRevisionText!=null && pendingGovernor.containsMatchIn(previousRevisionText.trimEnd()) &&
                (localGuard.containsMatchIn(previousRevisionText) || denial.containsMatchIn(previousRevisionText))) continue
            fun guarded(span:Utf16Span):Boolean {
                if(!span.validFor(text)) return true
                val part=text.substring(span.start,span.end)
                return localGuard.containsMatchIn(part) || denial.containsMatchIn(part) || ownEntry.containsMatchIn(part) ||
                    quoted.findAll(text).any { it.range.first<span.end && span.start<=it.range.last }
            }
            fun acceptableProof(match:MatchResult):Boolean {
                val fact=local.firstOrNull { it.fact.clauseSpan.start<=match.range.first && it.fact.clauseSpan.end>match.range.last } ?: return false
                return fact.fact.modality !in suppressed && !guarded(fact.fact.clauseSpan) &&
                    fact.reason!="BOUNDARY_GOVERNANCE_UNCONFIRMED"
            }
            val authority=identity.findAll(text).firstOrNull { acceptableProof(it) } ?: continue
            val pressure=urgency.findAll(text).firstOrNull {
                acceptableProof(it) && !negativePrefix.containsMatchIn(text.substring(maxOf(0,it.range.first-128),it.range.first))
            } ?: secrecy.findAll(text).firstOrNull { acceptableProof(it) } ?: continue
            for(decision in local) {
                val fact=decision.fact
                // Strict resolved requests remain solely the strict detector's responsibility.
                if(fact.modality in suppressed || fact.modality==ClauseModality.CURRENT_REQUEST ||
                    decision.reason=="BOUNDARY_GOVERNANCE_UNCONFIRMED" || guarded(fact.clauseSpan)) continue
                val clause=text.substring(fact.clauseSpan.start,fact.clauseSpan.end)
                val cue=directional.find(clause) ?: continue
                val purpose=entryPurpose.find(clause) ?: continue
                if(purpose.range.first<=cue.range.last ||
                    negativePrefix.containsMatchIn(clause.substring(0,cue.range.first))) continue
                // A pending protective/report governor cannot disappear just because the
                // following ASR token is unrecognized. Ambiguous governance abstains.
                val previousLocal=local.lastOrNull { it.fact.clauseSpan.end<=fact.clauseSpan.start }
                val preceding=previousLocal?.let { text.substring(it.fact.clauseSpan.start,it.fact.clauseSpan.start) }
                    ?: revisions.getOrNull(index-1)?.rawText
                if(preceding!=null && (localGuard.containsMatchIn(preceding) || denial.containsMatchIn(preceding)) &&
                    pendingGovernor.containsMatchIn(preceding.trimEnd())) continue
                if(retraction.containsMatchIn(text.substring(fact.clauseSpan.end))) continue
                fun proof(kind:BehaviorEvidenceKind,start:Int,end:Int)=BehaviorEvidence(kind,
                    ScopedSupport(revision.offset,revision.endOffset,revision.provisional,Utf16Span(start,end)))
                val base=fact.clauseSpan.start
                val objectSpan=cue.groups[3]!!.range
                val cueSpan=cue.groups[1]!!.range
                if(warnings.size>=MAX_WARNINGS) { overflow=true; break }
                warnings+=ScopedBehaviorWarning(BehaviorWarningKind.POSSIBLE_CONTEXTUAL_REQUEST,
                    "Posible solicitud riesgosa · acción no resuelta",
                    "Indicios contextuales: dato sensible, finalidad declarada de acceso a una cuenta, autoridad alegada y presión. La acción y los participantes no están resueltos; no confirma fraude ni verifica identidad o finalidad. No compartas secretos; verifica por un canal independiente."+
                        if(snapshot.incomplete || snapshot.unknownRanges.isNotEmpty()) " Cobertura parcial de la llamada." else "",
                    revision.provisional,ClauseAction.UNKNOWN,ClauseObject.CREDENTIAL,listOf(
                        proof(BehaviorEvidenceKind.OBJECT,base+objectSpan.first,base+objectSpan.last+1),
                        proof(BehaviorEvidenceKind.DIRECTIONAL_UNRESOLVED_CUE,base+cueSpan.first,base+cueSpan.last+1),
                        proof(BehaviorEvidenceKind.DECLARED_PURPOSE,base+purpose.range.first,base+purpose.range.last+1),
                        proof(BehaviorEvidenceKind.CLAIMED_IDENTITY,authority.range.first,authority.range.last+1),
                        proof(BehaviorEvidenceKind.CONTEXT_PRESSURE,pressure.range.first,pressure.range.last+1)))
            }
        }
        return ScopedBehaviorResult(warnings.toList(),overflow)
    }
}
