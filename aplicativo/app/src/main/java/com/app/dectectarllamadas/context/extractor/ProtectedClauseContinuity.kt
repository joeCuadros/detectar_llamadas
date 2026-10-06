package com.app.dectectarllamadas.context.extractor

/** Narrow linguistic governance only. Never concatenates an entire call or promotes risk. */
internal object ProtectedClauseContinuity {
    private val conditionStart=Regex("^\\s*si (?:alguien|te (?:piden|llaman))(?=\\s|[,.:;!?]|$)",RegexOption.IGNORE_CASE)
    private val prohibitionStart=Regex("^\\s*no\\s+(?:(?:se|me|la|lo|le)\\s+)*(?:entregues|compartas|env[ií]es|digas)(?=\\s|[,.:;!?]|$)",RegexOption.IGNORE_CASE)
    private val reportedPrefix=Regex("(?:me (?:dijo|dijeron|pidieron|pidi[oó])|(?:alguien|un vendedor) (?:dijo|pidi[oó]))(?=\\s|[,.:;!?]|$)",RegexOption.IGNORE_CASE)
    private val pendingQue=Regex("(?:\\sque|:)\\s*$",RegexOption.IGNORE_CASE)
    private val instructionStart=Regex("^\\s*(?:dime|d[ií]game|env[ií]a(?:me)?|env[ií]e(?:me)?|comparte|comparta|transfiere|transfiera|instala|instale|abre|abra)(?=\\s|[,.:;!?]|$)",RegexOption.IGNORE_CASE)
    private val objectClitic=Regex("^\\s*no\\s+(?:(?:se|me|le)\\s+)*(?:la|lo)\\s+(?:entregues|compartas|env[ií]es|digas)(?=\\s|[,.:;!?]|$)",RegexOption.IGNORE_CASE)
    data class Candidate(val modality: ClauseModality)
    data class Resolved(val fact: ExtractedClauseFact, val leftSpan: Utf16Span, val rightSpan: Utf16Span)

    fun candidate(left: String,right: String): Candidate? {
        val ending=left.trimEnd()
        if (conditionStart.containsMatchIn(left) && ending.endsWith(',') && prohibitionStart.containsMatchIn(right))
            return Candidate(ClauseModality.ADVICE)
        if (reportedPrefix.containsMatchIn(left) && pendingQue.containsMatchIn(left) && instructionStart.containsMatchIn(right))
            return Candidate(ClauseModality.REPORTED)
        return null
    }

    fun resolve(left: String,right: String,leftBase:Int,rightBase:Int,extractor:SpanishClauseExtractor): Resolved? {
        val expected=candidate(left,right) ?: return null
        if(left.length+right.length+1 > 4096) return null
        val joined=left+" "+right
        val boundary=left.length+1
        val facts=extractor.extract(joined).facts.filter { it.clauseSpan.end > boundary }
        // More than one action at the boundary needs a richer parser, never guessing.
        val governed=facts.filter { it.kind == ClauseKind.ACTION && it.modality == expected.modality }
        if(governed.size != 1) return null
        val fact=governed.single()
        if(fact.action == ClauseAction.UNKNOWN || fact.objectType == ClauseObject.UNKNOWN) return null
        val direct=extractor.extract(right).facts.firstOrNull { it.kind==ClauseKind.ACTION } ?: return null
        // Only grammar governance and an explicit object clitic may draw from the
        // combined window. Every other semantic attribute is extracted on the right.
        val inheritedObject=expected.modality==ClauseModality.ADVICE && direct.objectType==ClauseObject.UNKNOWN && objectClitic.containsMatchIn(right)
        val action=if(direct.action!=ClauseAction.UNKNOWN) direct.action else
            if(inheritedObject && fact.action==ClauseAction.DISCLOSE) ClauseAction.DISCLOSE else ClauseAction.UNKNOWN
        val objectType=if(direct.objectType!=ClauseObject.UNKNOWN) direct.objectType else
            if(inheritedObject) fact.objectType else ClauseObject.UNKNOWN
        if(action==ClauseAction.UNKNOWN || objectType==ClauseObject.UNKNOWN) return null
        val rightStart=maxOf(fact.clauseSpan.start,boundary)-boundary
        val rightEnd=minOf(fact.clauseSpan.end,joined.length)-boundary
        if(rightEnd <= rightStart) return null
        val supports=direct.fieldSupports.mapValues { (_,span) -> Utf16Span(rightBase+span.start,rightBase+span.end) }
        val mapped=direct.copy(clauseSpan=Utf16Span(rightBase+rightStart,rightBase+rightEnd),
            scopeKey="protected-boundary",fieldSupports=supports,
            modality=expected.modality,action=action,objectType=objectType,
            // Embedded reported imperatives do not identify today's call participants.
            requester=if(expected.modality == ClauseModality.REPORTED) ClauseParticipant.UNKNOWN else direct.requester,
            actor=if(expected.modality == ClauseModality.REPORTED) ClauseParticipant.UNKNOWN else direct.actor,
            recipient=if(expected.modality == ClauseModality.REPORTED) ClauseParticipant.UNKNOWN else direct.recipient)
        return Resolved(mapped,Utf16Span(leftBase,leftBase+left.length),mapped.clauseSpan)
    }
}
