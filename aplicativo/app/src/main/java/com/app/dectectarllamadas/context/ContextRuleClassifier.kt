package com.app.dectectarllamadas.context

import java.text.Normalizer
import java.util.Locale

internal enum class ContextRisk(val label: String) {
    INSUFFICIENT("Información insuficiente"), NO_INDICATIONS("Sin indicios observados"),
    INDICATIONS("Indicios"), ELEVATED("Sospecha elevada")
}
internal data class ContextEvidence(val kind: String, val rawText: String, val offset: Long,
    val endOffset: Long, val provisional: Boolean)
internal data class ContextAssessment(val risk: ContextRisk = ContextRisk.INSUFFICIENT,
    val evidence: List<ContextEvidence> = emptyList(), val limitations: List<String> = emptyList(),
    val observedFacts: List<ContextFact> = emptyList(), val candidates: List<ContextFact> = emptyList(),
    val sufficiency: ContextSufficiency = ContextSufficiency.INSUFFICIENT,
    val reasons: List<String> = emptyList()) {
    val summary: String get() = buildString {
        // Presentation only: raw risk/sufficiency remain unchanged for diagnostics.
        // Absence of a matched pattern must not overrule missing coverage/evidence.
        val limited=sufficiency==ContextSufficiency.INSUFFICIENT || sufficiency==ContextSufficiency.INCOMPLETE
        val heading=when {
            limited -> "Información insuficiente · no permite descartar riesgo"
            risk==ContextRisk.INSUFFICIENT -> "Información insuficiente · interpretación no resuelta"
            risk==ContextRisk.NO_INDICATIONS && sufficiency==ContextSufficiency.PARTIAL -> "Evidencia parcial · sin conclusión sobre el riesgo"
            risk==ContextRisk.NO_INDICATIONS -> "Sin patrón detectado en el texto evaluado · no acredita seguridad"
            else -> risk.label
        }
        append("Evaluación experimental · SHADOW · ").append(heading)
        append("\n").append(sufficiency.label)
        if(limited && risk in setOf(ContextRisk.INDICATIONS,ContextRisk.ELEVATED))
            append("\n").append(risk.label).append(" en el texto disponible; cobertura o evidencia limitada")
        if(reasons.isNotEmpty()) append("\n").append(reasons.joinToString(" · "))
        if(evidence.isNotEmpty()) append("\n").append(evidence.take(4).joinToString("\n") {
            "${it.kind}: «${it.rawText.take(180)}»${if(it.provisional) " (provisional)" else ""}"
        })
        if(candidates.isNotEmpty()) append("\nCandidato ASR débil: no se reconstruye ni cuenta como petición explícita o credencial observada")
        if(evidence.isEmpty() && observedFacts.isNotEmpty()) append("\nHechos parciales sin petición sensible explícita; no bastan para elevar sospecha")
        if(limitations.isNotEmpty()) append("\n").append(limitations.joinToString(" · "))
        append("\nNo determina legitimidad, no bloquea y no identifica robocalls.")
    }
}

/** Deterministic Spanish RULE BASELINE, not a trained fraud classifier or calibrated probability.
 * Raw text stays untouched. Normalization is for matching only; no inferred negation or digits.
 */
internal class ContextRuleClassifier {
    private fun normalized(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT),Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"),"")
    private val action=Regex("\\b(digame|dime|deme|dame|envie|envia|enviame|envieme|envies|enviar|mandame|mande|comparte|comparta|compartas|compartir|solicito|solicitar|solicitando|necesito|necesitamos|transfiera|transfiere|transferir|deposite|deposita|pague|paga|dictame|indique|proporcione)\\b")
    private val credential=Regex("\\b(contrasena|contrasenas|clave|claves|pin|credenciales)\\b")
    private val code=Regex("\\b(codigo|codigos|otp)\\b")
    private val money=Regex("\\b(dinero|transferencia|deposito|pago|cuenta bancaria)\\b")
    private val negatedPrefix=Regex("\\b(no|nunca|jamas|sin)(?:\\s+(?:estoy|estamos|quiero|queremos|que|me|nos|le|te|lo|la|debe|debes|deberia|deberias|es|sea|sera|realmente|ningun|ninguna))*\\s*$")
    private fun negatedBefore(clause: String, start: Int) = negatedPrefix.containsMatchIn(clause.substring(0,start))
    private val spanish=Regex("\\b(el|la|las|los|un|una|de|del|que|no|mi|su|tu|hoy|manana|soy|somos|esto|digame|envie|necesito|solicito)\\b")
    private val noiseMarker=Regex("\\.\\.\\.|\\[(ruido|inaudible|ininteligible)]")
    private val reported=Regex("\\b(consejo|advertencia|ejemplo|cito|cita|me dijo|dijo que|me pidio|me pidieron|el mensaje (dice|decia))\\b")
    private val hypothetical=Regex("\\bsi (alguien|alguna persona|una persona|le|te)\\b")
    // Negation of cessation/refusal is not negation of the underlying requested action.
    private val coercedInfinitive=Regex("\\b(no (?:se niegue|te niegues|deje|dejes) (?:a|de)|debe|debes|tiene que|tienes que|le pido|te pido)\\s*$")
    private val matrixNegation=Regex("\\b(no|nunca|jamas)\\s+(?:necesito|necesitamos|quiero|queremos|solicito)\\s+que\\s+(?:(?:me|nos|le|te)\\s+)?$")
    private val governedSubjunctive=Regex("\\b(?:necesito|necesitamos|quiero|queremos|solicito|le pido|te pido)\\s+que\\s+(?:(?:me|nos|le|te)\\s+)?$")
    private val selfAction=Regex("^\\s+(?:que\\s+yo\\s+)?(?:pagar|transferir|enviar|compartir|depositar|cambiar|recordar|actualizar|recuperar)\\s+(?:mi|mis|yo)\\b")
    // A single substituted letter is a weak surface candidate, NOT a corrected verb.
    // Restricted to clause-initial enclitics + explicit addressee possessive + intact object.
    private val encliticRequests=setOf("digame","enviame","envieme","mandame","dictame")
    private val uncertainRequest=Regex("^\\s*(?:por favor\\s+)?([a-z]{3,10}me)\\s+(?:su|sus|tu|tus)\\s+(contrasenas?|claves?|pin|credenciales|codigos?|otp)\\b")
    private fun oneSubstitution(a: String, b: String) = a.length==b.length &&
        a.indices.count { a[it]!=b[it] }==1
    fun evaluate(snapshot: ContextSnapshot): ContextAssessment {
        val limitations=mutableListOf("Reglas sintéticas; errores y alucinaciones ASR posibles")
        if(snapshot.incomplete || snapshot.unknownRanges.isNotEmpty()) limitations += "Cobertura incompleta o intervalos desconocidos"
        if(!snapshot.resultsComplete) limitations += "Contexto aún abierto; no es una conclusión de llamada"
        if(snapshot.pendingProvisional) limitations += "Transcripción provisional y revisable"
        val failed=snapshot.closed || snapshot.unknownReasons.any {
            it.contains("overflow") || it.contains("truncated") || it.contains("failure") || it.contains("invalid") || it.contains("overlapping") || it.contains("discarded")
        }
        if(failed || snapshot.session==null) return ContextAssessment(limitations=limitations + "Estado no evaluable")
        val evidence=mutableListOf<ContextEvidence>()
        val facts=mutableListOf<ContextFact>()
        val groups=mutableListOf<MutableList<ContextEvent.Revision>>()
        for(r in snapshot.revisions.sortedBy { it.offset }) {
            val previous=groups.lastOrNull()?.lastOrNull()
            val gap=snapshot.unknownRanges.any { u -> u.offset==null || u.endOffset==null ||
                (u.offset < r.endOffset && u.endOffset > (previous?.offset ?: r.offset)) }
            if(previous==null || previous.endOffset!=r.offset || gap || previous.generation!=r.generation ||
                groups.last().sumOf { it.rawText.length } + r.rawText.length > 1800 || groups.last().size >= 3) groups += mutableListOf(r)
            else groups.last() += r
        }
        var understandable=false
        for(group in groups) {
            val raw=group.joinToString(" ") { it.rawText }
            val n=normalized(raw)
            if(Regex("\\b(please|password|send|money|credentials)\\b").containsMatchIn(n)) {
                limitations += "Fragmento de idioma no cubierto por estas reglas"
                continue
            }
            val noisy=noiseMarker.containsMatchIn(n)
            if(noisy) limitations += "Marcadores de audio o texto ininteligible; alcance no inferido"
            if(spanish.containsMatchIn(n) && !noisy) understandable=true
            val start=group.first().offset; val end=group.last().endOffset
            val provisional=group.any { it.provisional }
            fun fact(type: ContextFactType, strength: ContextFactStrength = ContextFactStrength.EXPLICIT_TEXT,
                     actor: ContextActor = ContextActor.UNKNOWN) {
                if(facts.none { it.type==type && it.offset==start })
                    facts += ContextFact(type,raw,start,end,provisional,strength,actor)
            }
            fun add(kind: String, actor: ContextActor = ContextActor.UNKNOWN) {
                if(evidence.none { it.kind==kind && it.offset==start })
                    evidence += ContextEvidence(kind,raw,start,end,provisional)
                when {
                    kind=="Petición de credenciales" -> fact(ContextFactType.CREDENTIAL_REQUEST,actor=actor)
                    kind=="Petición de dinero" -> fact(ContextFactType.MONEY_REQUEST,actor=actor)
                    kind.startsWith("Petición de código") -> fact(ContextFactType.CODE_REQUEST,actor=actor)
                    kind=="ASR ambiguo: posible petición" -> fact(ContextFactType.AMBIGUOUS_REQUEST,ContextFactStrength.WEAK_CANDIDATE)
                    kind=="ASR ambiguo: acción no resuelta" -> fact(ContextFactType.ACTION_UNRESOLVED,ContextFactStrength.WEAK_CANDIDATE)
                    kind.startsWith("ASR") -> fact(ContextFactType.AMBIGUOUS_ASR,ContextFactStrength.WEAK_CANDIDATE)
                }
            }
            // Mask only quoted spans for matching; raw evidence remains unchanged.
            val unquoted=n.replace(Regex("\"[^\"]*\"|“[^”]*”|«[^»]*»")," ")
            // Split independent contrast before masking reported speech: a report is not a
            // shield for a new real demand after 'pero'. Keep the literal evidence unchanged.
            val clauses=unquoted.split(Regex("\\bpero\\b")).flatMap { contrast ->
                contrast.split(Regex("[.!?\\n]")).flatMap { sentence ->
                    val direct=reported.find(sentence)?.let { sentence.substring(0,it.range.first) } ?: sentence
                    direct.split(Regex("[;,:]|\\bsolo\\b"))
                }
            }
            var requested=false
            var sensitiveMention=false
            for(clause in clauses) {
                if(noisy || hypothetical.containsMatchIn(clause)) continue
                // Diagnostic only: keep an intact object separate from an understood request.
                // Conservative exclusions prevent advice/denial/self-service from turning into
                // an unresolved-demand label. This is abstention, not semantic reconstruction.
                val mention=Regex("\\b(su|sus|tu|tus)\\s+(contrasenas?|claves?|pin|credenciales|codigos?|otp)\\b").find(clause)
                if(mention!=null && !Regex("\\b(no|nunca|jamas|sin|cambiar|cambie|cambia|actualizar|actualice|actualiza|recuperar|recupere|recupera|recordar|recuerde|recuerda|proteger|proteja|protege|olvidar|olvide|olvida|evitar|evite|evita|referencia|postal|producto|factura|tercero|cliente|vecino|companero|app oficial|aplicacion oficial|web oficial)\\b").containsMatchIn(clause))
                    sensitiveMention=true
                val weak=uncertainRequest.find(clause)
                if(weak!=null && encliticRequests.any { oneSubstitution(weak.groupValues[1],it) } &&
                    !Regex("\\b(de (el|la|su)|del) (tercero|cliente|vecino|companero|usuario)\\b").containsMatchIn(clause) &&
                    !(code.containsMatchIn(weak.groupValues[2]) && Regex("\\b(referencia|postal|producto)\\b").containsMatchIn(clause)))
                    add("ASR ambiguo: posible petición")
                val actions=action.findAll(clause).filter { match ->
                    (match.value !in setOf("envies","compartas") ||
                        governedSubjunctive.containsMatchIn(clause.substring(0,match.range.first))) &&
                    (match.value !in setOf("enviar","compartir","transferir","solicitar") ||
                        coercedInfinitive.containsMatchIn(clause.substring(0,match.range.first))
                    )
                }.toList()
                for((index,a) in actions.withIndex()) {
                if(negatedBefore(clause,a.range.first)) continue
                // A negated matrix request governs its subordinate action, but not an
                // independent demand in a following conjunction/contrast clause.
                val prefix=clause.substring(0,a.range.first)
                if(matrixNegation.containsMatchIn(prefix)) continue
                val nearby=clause.substring(a.range.first,actions.getOrNull(index+1)?.range?.first ?: clause.length).take(180)
                if(a.value in setOf("necesito","necesitamos") && selfAction.containsMatchIn(nearby.removePrefix(a.value))) continue
                val actor=if(a.value in setOf("necesito","necesitamos","solicito","solicitando"))
                    ContextActor.UNKNOWN else ContextActor.ADDRESSEE
                if(credential.containsMatchIn(nearby)) { add("Petición de credenciales",actor); requested=true }
                if(money.containsMatchIn(nearby)) { add("Petición de dinero",actor); requested=true }
                if(code.containsMatchIn(nearby) && !Regex("\\b(referencia|postal|producto)\\b").containsMatchIn(nearby)) {
                    add("Petición de código (finalidad no verificada)",actor); requested=true
                }
                }
            }
            if(!requested && Regex("\\bno necesito dinero[, ]+solo (el |un )?codigo\\b").containsMatchIn(unquoted)) {
                add("Petición de código (finalidad no verificada)"); requested=true
            }
            // Ellipsis 'solo el código' is a candidate, never a confirmed direct request.
            if(!requested && Regex("\\b(contra\\s+(sena|senas|senal)|con las senas|solo el codigo)\\b").containsMatchIn(unquoted)) add("ASR ambiguo: candidato débil")
            // Collect partial support without pretending identity/urgency alone proves fraud.
            // Only the same bounded connected group can later contribute to convergence.
            if(!noisy) {
                fun supported(pattern: String): Boolean = clauses.any { clause ->
                    if(hypothetical.containsMatchIn(clause)) return@any false
                    Regex(pattern).findAll(clause).any {
                        !negatedBefore(clause,it.range.first)
                    }
                }
                if(supported("\\b(urgente|ahora mismo|inmediatamente|bloquear|bloqueada|bloquearemos|detenido|arresto)\\b")) {
                    fact(ContextFactType.PRESSURE); if(requested) add("Urgencia o amenaza asociada")
                }
                if(supported("\\b(no le diga|no digas|secreto|no cuelgue|no cuelgues)\\b")) {
                    fact(ContextFactType.SECRECY); if(requested) add("Secreto o presión asociada")
                }
                if(supported("\\b(soy del banco|somos del banco|llamo del banco|seguridad del banco|soy de la policia)\\b")) {
                    fact(ContextFactType.DECLARED_IDENTITY); if(requested) add("Identidad declarada no verificada")
                }
                if(supported("\\b(factura|pedido|compra)\\b") && supported("\\b(app oficial|aplicacion oficial|web oficial|caja)\\b"))
                    fact(ContextFactType.DECLARED_PAYMENT_CONTEXT)
                if(!requested && sensitiveMention) fact(ContextFactType.SENSITIVE_MENTION)
                if(!requested && sensitiveMention && facts.none { it.offset==start && it.type==ContextFactType.AMBIGUOUS_REQUEST } &&
                    snapshot.unknownRanges.none { u ->
                        u.offset==null || u.endOffset==null || (u.offset < end && u.endOffset > start) } &&
                    facts.any { it.offset==start && it.type==ContextFactType.DECLARED_IDENTITY } &&
                    facts.any { it.offset==start && it.type in setOf(ContextFactType.PRESSURE,ContextFactType.SECRECY) })
                    add("ASR ambiguo: acción no resuelta")
            }
        }
        val direct=evidence.filter { it.kind.startsWith("Petición") }
        // No lexical timestamps exist inside one ASR revision: an internal unknown boundary
        // cannot safely join its support with its request, even if the text looks fluent.
        fun crossesUnknown(d: ContextEvidence) = snapshot.unknownRanges.any { u ->
            u.offset==null || u.endOffset==null || (u.offset < d.endOffset && u.endOffset > d.offset)
        }
        val elevated=direct.any { d -> !d.provisional && !crossesUnknown(d) && evidence.count { e ->
            e.offset==d.offset && !e.provisional && !e.kind.startsWith("Petición") && !e.kind.startsWith("ASR") } >= 2 }
        val supportedCandidate=facts.any { candidate ->
            candidate.type==ContextFactType.AMBIGUOUS_REQUEST &&
                !crossesUnknown(ContextEvidence("",candidate.rawText,candidate.offset,candidate.endOffset,candidate.provisional)) &&
                facts.any { support -> support.offset==candidate.offset &&
                    support.strength==ContextFactStrength.EXPLICIT_TEXT &&
                    support.type in setOf(ContextFactType.PRESSURE,ContextFactType.SECRECY) }
        }
        val risk=when {
            elevated -> ContextRisk.ELEVATED
            direct.isNotEmpty() || supportedCandidate -> ContextRisk.INDICATIONS
            evidence.isNotEmpty() || !understandable || snapshot.incomplete || snapshot.unknownRanges.isNotEmpty() || !snapshot.resultsComplete -> ContextRisk.INSUFFICIENT
            else -> ContextRisk.NO_INDICATIONS
        }
        val sufficiency=when {
            snapshot.incomplete || snapshot.unknownRanges.isNotEmpty() -> ContextSufficiency.INCOMPLETE
            elevated -> ContextSufficiency.CONVERGENT
            facts.any { it.strength==ContextFactStrength.EXPLICIT_TEXT } -> ContextSufficiency.PARTIAL
            else -> ContextSufficiency.INSUFFICIENT
        }
        val reasons=when {
            elevated -> listOf("Petición sensible y al menos dos apoyos explícitos en un mismo intervalo conectado")
            supportedCandidate && direct.isEmpty() -> listOf("Posible petición ASR incierta con objeto sensible y presión explícita conectada; no es una petición confirmada")
            direct.isNotEmpty() -> listOf("Petición sensible explícita; finalidad y legitimidad no verificadas",
                if(snapshot.pendingProvisional) "Resultado provisional: no se eleva el nivel" else "Apoyos insuficientes para convergencia final")
            else -> listOf("No hay petición sensible explícita convergente en el contexto evaluable")
        }
        val diagnosticReasons=if(risk==ContextRisk.INSUFFICIENT && facts.any { it.type==ContextFactType.ACTION_UNRESOLVED })
            listOf("Mención sensible con identidad y presión; acción no entendida, evidencia insuficiente para afirmar una petición") else reasons
        return ContextAssessment(risk,evidence.take(32),limitations.distinct(),
            facts.filter { it.strength==ContextFactStrength.EXPLICIT_TEXT }.take(32),
            facts.filter { it.strength==ContextFactStrength.WEAK_CANDIDATE }.take(32),sufficiency,diagnosticReasons)
    }
}

