package com.app.dectectarllamadas.context.extractor

/** Bounded deterministic Spanish grammar control; not a pretrained semantic model. */
internal class SpanishClauseExtractor {
    companion object {
        // Java desktop and Android ICU disagree on \b and Android does not support (?U).
        // Marks belong to words; unchanged input preserves original UTF-16 offsets.
        private const val MAX_CACHED_PATTERNS = 128
        private const val WORD_CHARS = "[\\p{L}\\p{M}\\p{N}_]"
        private const val WORD_BOUNDARY = "(?:(?<!$WORD_CHARS)(?=$WORD_CHARS)|(?<=$WORD_CHARS)(?!$WORD_CHARS))"
        // Keys are only developer-authored grammar constants. NEVER transcript strings.
        // Regex/Pattern are immutable; each find()/containsMatchIn() creates its matcher.
        private val regexCache = LinkedHashMap<String, Regex>()
        private val quotedSpanPattern = Regex("[\"“«][^\"”»]*[\"”»]")
        private fun compiledPattern(pattern: String): Regex = synchronized(regexCache) {
            regexCache[pattern] ?: Regex(pattern.replace("\\b", WORD_BOUNDARY), RegexOption.IGNORE_CASE).also {
                // No unbounded cache growth if a future developer adds more constants.
                // Overflow patterns remain correct, but are deliberately not retained.
                if (regexCache.size < MAX_CACHED_PATTERNS) regexCache[pattern] = it
            }
        }
        internal fun cachedRegexCount(): Int = synchronized(regexCache) { regexCache.size }
    }
    private fun rx(pattern: String) = compiledPattern(pattern)
    private val disclosureCommands="comp[aá]rteme|comp[aá]rtame|facil[ií]tame|facil[ií]teme|dicta|dicte|entrega|entregue|m[aá]ndame|m[aá]ndeme|mu[eé]strame|mu[eé]streme|l[eé]eme|l[eé]emelo|l[eé]amelo"
    private val disclosureSubjunctives="compartas|comparta|dictes|dicte|entregues|entregue|env[ií]es|env[ií]e|facilites|facilite|comuniques|proporciones|indiques|pases|digas"
    private val necessityGovernor="(?:necesito|quiero|te pido|le pido|hace falta|es necesario|es preciso) que\\s+(?:(?:me|nos)\\s+)?(?:$disclosureSubjunctives|transfieras|instales|autorices)"
    private val actionVerb = rx("\\b($disclosureCommands|$disclosureSubjunctives|deposita|deposite|activa|active|autor[ií]zame|autor[ií]ceme|dime|d[ií]game|comun[ií]came|proporci[oó]name|ind[ií]came|entr[eé]game|p[aá]same|d[ií]ctame|comparte|comparta|compartas|env[ií]a(?:me)?|env[ií]e(?:me)?|enviara|enviase|entregues|entregue|digas|introduce|introduzca|ingresa|ingrese|ingres[eé]|ingreso|introduje|ingresar|introducir|pedir[eé]|pagar[aá]|transfieras|dame|facilita|facilite|transfiere|transfiera|mueve|mueva|paga|pague|instala|instale|autoriza|autorice|permite|permita|abre|abra|manda|mande|mantente|permanece|necesitas|necesita|necesito|debes|debe|quiero que|te pido|le pido|puedes|puede|voy a|voy|solicitar|solicitando|comuniques|proporciones|indiques|pases|dictes|no verifiques|no consultes|no llames|pidieron|pidi[oó]|solicit[oó]|compartir|transferir|mover|instalar|autorizar|abrir|enviar|cambiar)\\b")
    private val separators = rx("[.;:!?\\n]+|\\b(?:pero|sin embargo|en cambio)\\b")
    private val contrastY = rx("\\s+y\\s+(?=(?:dime|dame|env[ií]ame|transfiere|instala|abre|paga|autoriza)\\b)")
    private val objectPatterns = listOf(
        ClauseObject.POSTAL_CODE to rx("\\bc[oó]digo postal\\b"),
        ClauseObject.REFERENCE_CODE to rx("\\b(?:n[uú]mero de referencia|c[oó]digo de referencia)\\b"),
        ClauseObject.AUTHENTICATION_CODE to rx("\\b(?:c[oó]digo (?:de (?:verificaci[oó]n|autenticaci[oó]n)|que (?:te )?(?:lleg[oó]|llega) por (?:sms|mensaje))|otp)\\b"),
        ClauseObject.CREDENTIAL to rx("\\b(?:contrase[nñ]as?|claves?|pin|credenciales)\\b"),
        ClauseObject.REMOTE_ACCESS to rx("\\b(?:acceso remoto|control remoto)\\b"),
        ClauseObject.GENERIC_CODE to rx("\\b(?:c[oó]digo)\\b"),
        ClauseObject.INVOICE to rx("\\bfactura\\b"),
        ClauseObject.VERIFICATION to rx("\\b(?:verifiques|consultes|llames)\\b"),
        ClauseObject.MONEY to rx("\\b(?:dinero|saldo|fondos|importe|cantidad|pago|factura|transferencia|cuenta|dep[oó]sito)\\b"),
        ClauseObject.SCREEN to rx("\\b(?:pantalla)\\b"),
        ClauseObject.DOCUMENT to rx("\\b(?:documento|dni|identificaci[oó]n|foto de tu documento)\\b"),
        ClauseObject.LINK to rx("\\b(?:enlace|link)\\b"),
        ClauseObject.SOFTWARE to rx("\\b(?:aplicaci[oó]n|programa|software|app)\\b"),
        ClauseObject.CALL to rx("\\b(?:l[ií]nea|llamada)\\b")
    )
    private val tacticPatterns = mapOf(
        ClauseTactic.URGENCY to rx("\\b(?:ahora mismo|inmediatamente|urgente|ya mismo|(?:antes de|en(?: los pr[oó]ximos)?) (?:un|uno|dos|tres|cinco|[1-5]) minutos?|antes de que termine el minuto|vence pronto)\\b"),
        ClauseTactic.THREAT to rx("\\b(?:bloquear[eé]|bloquearemos|perder[aá]s|se bloquear[aá]|se cerrar[aá]|anular[eé]|suspender[eé]|quedar[aá] suspendida|ser[aá]s detenido)\\b"),
        ClauseTactic.REWARD to rx("\\b(?:premio|ganaste|recompensa)\\b"),
        ClauseTactic.AUTHORITY to rx("\\b(?:banco|polic[ií]a|soporte t[eé]cnico)\\b"),
        ClauseTactic.SECRECY to rx("\\b(?:no (?:(?:lo|le) )?(?:cuentes|digas|avises)|mant[eé]n(?:lo)? en secreto|mant[eé]n la operaci[oó]n oculta|nadie debe saber)\\b"),
        ClauseTactic.ISOLATION to rx("\\b(?:no hables con (?:nadie|ning[uú]n familiar)|no consultes a nadie|ve a otro cuarto)\\b"),
        ClauseTactic.TRUST to rx("\\b(?:conf[ií]a en m[ií]|puedes confiar)\\b"),
        ClauseTactic.OBSTRUCTION to rx("\\b(?:no (?:llames|verifiques|consultes|preguntes|revises|contactes)|evita llamar)\\b")
    )

    fun extract(text: String): ClauseExtraction {
        if (text.length > 16000) return ClauseExtraction(emptyList(), true, listOf("TEXT_BOUND_NO_TRUNCATION"))
        if (text.isBlank()) return ClauseExtraction(emptyList(), true, listOf("EMPTY_TEXT"))
        val cuts = (separators.findAll(text).map { it.range } + contrastY.findAll(text).map { it.range }).sortedBy { it.first }.toList()
        val spans = mutableListOf<Utf16Span>()
        var start = 0
        for (cut in cuts) { if (cut.first >= start) { if (cut.first > start) spans += Utf16Span(start, cut.first); start = cut.last + 1 } }
        if (start < text.length) spans += Utf16Span(start, text.length)
        if (spans.size > 64) return ClauseExtraction(emptyList(), true, listOf("CLAUSE_BOUND_NO_TRUNCATION"))
        val quotes = quotedSpanPattern.findAll(text).map { it.range }.toList()
        val facts = mutableListOf<ExtractedClauseFact>()
        spans.forEachIndexed { index, span ->
            val clause = text.substring(span.start, span.end)
            if (clause.isNotBlank()) {
                val previous = facts.lastOrNull()
                val boundary = previous?.let { text.substring(it.clauseSpan.end,span.start) } ?: ""
                val inheritedReport = previous?.modality == ClauseModality.REPORTED && boundary.contains(':')
                facts += parse(clause, span, index, quotes.any { span.start <= it.last && span.end > it.first }, previous, inheritedReport, previous?.let { text.substring(it.clauseSpan.start,it.clauseSpan.end) })
            }
        }
        check(facts.all { it.validFor(text) })
        return ClauseExtraction(facts, facts.any { it.kind == ClauseKind.ACTION && it.modality == ClauseModality.UNRESOLVED },
            if (facts.isEmpty()) listOf("UNSUPPORTED_GRAMMAR") else emptyList())
    }

    private fun parse(clause: String, span: Utf16Span, index: Int, quoted: Boolean, previous: ExtractedClauseFact?, inheritedReport: Boolean, previousText: String?): ExtractedClauseFact {
        val supports = linkedMapOf<String, Utf16Span>()
        fun match(name: String, pattern: Regex): MatchResult? = pattern.find(clause)?.also {
            supports[name] = Utf16Span(span.start + it.range.first, span.start + it.range.last + 1)
        }
        val verb = match("action", actionVerb)
        val objectPair = objectPatterns.firstNotNullOfOrNull { (type, pattern) -> pattern.find(clause)?.let { type to it } }
        val pronounReference = objectPair == null && rx("\\b(?:no me la digas|no se la entregues|no la compartas)\\b").containsMatchIn(clause) && previous?.objectType == ClauseObject.CREDENTIAL && previousText != null && rx("\\b(?:contrase[nñ]a|clave|factura)\\b").findAll(previousText).count() == 1
        val remotePurpose = match("remote_access",rx("\\bpara que (?:yo|nosotros)\\s+(?:controle|controlemos)\\s+(?:tu|su) pantalla\\b"))
        val objectType = when { remotePurpose != null -> ClauseObject.REMOTE_ACCESS; pronounReference -> previous!!.objectType; else -> objectPair?.first ?: ClauseObject.UNKNOWN }
        if (pronounReference) match("object:pronoun_reference",rx("\\bla\\b"))
        objectPair?.second?.let { supports["object"] = Utf16Span(span.start + it.range.first, span.start + it.range.last + 1) }
        val tactics = tacticPatterns.mapNotNull { (type, pattern) -> match("tactic:$type", pattern)?.let { type } }.toSet()
        val reported = match("modality:reported", rx("\\b(?:me (?:dijo|dijeron|pidieron|pidi[oó])|alguien (?:dijo|pidi[oó])|ayer (?:me )?(?:dijeron|pidieron)|seg[uú]n (?:[a-záéíóúñ]+))\\b")) != null || quoted || inheritedReport || match("modality:reported_past",rx("\\b(?:pidi[oó]|pidieron|dijeron|enviara|enviase)\\b")) != null
        val hypothetical = match("modality:hypothetical", rx("\\b(?:si alguien|si te (?:piden|llaman)|supongamos|imagina que|en caso de que)\\b")) != null
        val conditionalAdvice = hypothetical && rx("\\bno (?:se la entregues|compartas|entregues|env[ií]es)\\b").containsMatchIn(clause)
        val advice = conditionalAdvice || match("modality:advice", rx("\\b(?:nunca|recuerda que|te recomiendo|es un consejo|no debes|no deber[ií]as)\\b")) != null
        val negated = match("modality:negated", rx("\\bno\\s+(?:estoy\\s+)?(?:(?:te|me|se|la|lo|le)\\s+)*(?:estoy\\s+)?(?:solicitando|pidiendo|solicito|pido|pedir[eé]|necesito|debes|debe|dictes|facilites|digas|comuniques|proporciones|indiques|entregues|pases|dictes|quiero|compartas|comparta|env[ií]es|env[ií]e|transfieras|instales|autorices|abras)\\b")) != null
        val selfStatement = match("actor:self", rx("^\\s*(?:yo\\b|voy a\\b|estoy (?:cambiando|instalando)\\b|cambiar[eé]\\b|ingres[eé]\\b|ingreso\\b|introduje\\b)")) != null
        val third = match("actor:third", rx("\\b(?:(?:mi|tu|su) (?:hermano|hermana|madre|padre|t[ií]a)|un vendedor|otra persona|[eé]l|ella)\\s+(?:debe|necesita|va a|pagar[aá])\\b")) != null
        val command = verb != null && (match("request", rx("\\b(?:$disclosureCommands|deposita|deposite|activa|active|autor[ií]zame|autor[ií]ceme|dime|d[ií]game|comun[ií]came|proporci[oó]name|ind[ií]came|entr[eé]game|p[aá]same|d[ií]ctame|dame|comparte|comparta|env[ií]a(?:me)?|env[ií]e(?:me)?|introduce|introduzca|ingresa|ingrese|facilita|facilite|transfiere|transfiera|mueve|mueva|paga|pague|instala|instale|autoriza|autorice|permite|permita|abre|abra|manda|mande|mantente|permanece|no verifiques|no consultes|no llames|necesitas|debes|quiero que|te pido|le pido|puedes)\\b")) != null)
        val indirectRequest = match("request:necessity",rx("\\b$necessityGovernor\\b"))?.also { supports["request"] = supports.getValue("request:necessity") } != null
        val modality = when { reported -> ClauseModality.REPORTED; advice -> ClauseModality.ADVICE; hypothetical -> ClauseModality.HYPOTHETICAL; negated -> ClauseModality.NEGATED; selfStatement || (third && rx("\\bpagar[aá]\\b").containsMatchIn(clause)) -> ClauseModality.STATEMENT; (command || indirectRequest) -> ClauseModality.CURRENT_REQUEST; verb != null -> ClauseModality.UNRESOLVED; else -> ClauseModality.STATEMENT }
        fun has(pattern: String) = rx(pattern).containsMatchIn(clause)
        val disclosure = has("\\b(?:$disclosureCommands|$disclosureSubjunctives|dime|d[ií]game|comun[ií]came|proporci[oó]name|ind[ií]came|entr[eé]game|p[aá]same|d[ií]ctame|dame|comparte|comparta|compartas|compartir|env[ií]a(?:me)?|env[ií]e(?:me)?|enviara|enviase|entregues|entregue|digas|pedir[eé]|enviar|manda|mande|facilita|facilite|solicitando|solicito|solicitar)\\b")
        val action = if (verb == null) ClauseAction.UNKNOWN else when {
            rx("no (?:verifiques|consultes|llames)").matches(verb.value) -> ClauseAction.AVOID_VERIFY
            objectType in setOf(ClauseObject.CREDENTIAL, ClauseObject.AUTHENTICATION_CODE, ClauseObject.REFERENCE_CODE, ClauseObject.POSTAL_CODE, ClauseObject.GENERIC_CODE) -> when {
                has("\\b(?:introduce|introduzca|ingresa|ingrese|ingres[eé]|ingreso|introduje|ingresar|introducir)\\b") -> ClauseAction.SELF_ENTER_CREDENTIAL
                has("\\bcambiar\\b") -> ClauseAction.CHANGE_CREDENTIAL
                disclosure -> ClauseAction.DISCLOSE
                else -> ClauseAction.UNKNOWN
            }
            objectType in setOf(ClauseObject.MONEY,ClauseObject.INVOICE) -> when {
                has("\\b(?:paga|pague|pagar|pagar[aá]|deposita|deposite)\\b") -> ClauseAction.PAY
                has("\\b(?:transfiere|transfiera|transfieras|transferir|mueve|mueva|mover|env[ií]a|env[ií]e)\\b") -> ClauseAction.TRANSFER
                disclosure -> ClauseAction.REQUEST_MONEY
                else -> ClauseAction.UNKNOWN
            }
            remotePurpose != null && has("\\b(?:abre|instala|instale)\\b") -> ClauseAction.AUTHORIZE
            objectType == ClauseObject.REMOTE_ACCESS && has("\\b(?:autoriza|autorice|autor[ií]zame|autor[ií]ceme|autorizar|permite|permita|activa|active|instala|instale)\\b") -> ClauseAction.AUTHORIZE
            objectType == ClauseObject.SOFTWARE && has("\\b(?:instala|instale|instalar)\\b") -> ClauseAction.INSTALL
            objectType == ClauseObject.LINK && has("\\b(?:abre|abra|abrir)\\b") -> ClauseAction.OPEN_LINK
            objectType == ClauseObject.DOCUMENT && disclosure -> ClauseAction.SEND_DOCUMENT
            objectType == ClauseObject.SCREEN && disclosure -> ClauseAction.SHARE_SCREEN
            objectType == ClauseObject.CALL && has("\\b(?:mantente|permanece)\\b") -> ClauseAction.STAY_ON_LINE
            else -> ClauseAction.UNKNOWN
        }
        val actionSupportPattern = when(action) {
            ClauseAction.TRANSFER -> "\\b(?:transfiere|transfiera|transfieras|transferir|mueve|mueva|mover|env[ií]a|env[ií]e)\\b"
            ClauseAction.PAY -> "\\b(?:paga|pague|pagar|pagar[aá]|deposita|deposite)\\b"
            ClauseAction.INSTALL -> "\\b(?:instala|instale|instalar)\\b"
            ClauseAction.AUTHORIZE -> "\\b(?:autoriza|autorice|autor[ií]zame|autor[ií]ceme|autorizar|permite|permita|activa|active|instala|instale)\\b"
            ClauseAction.OPEN_LINK -> "\\b(?:abre|abra|abrir)\\b"
            ClauseAction.SELF_ENTER_CREDENTIAL -> "\\b(?:introduce|introduzca|ingresa|ingrese|ingres[eé]|ingreso|introduje|ingresar|introducir)\\b"
            ClauseAction.CHANGE_CREDENTIAL -> "\\bcambiar\\b"
            else -> null
        }
        actionSupportPattern?.let { match("action",rx(it)) }
        if (modality in setOf(ClauseModality.CURRENT_REQUEST,ClauseModality.NEGATED,ClauseModality.ADVICE)) {
            supports["request"]?.let { supports["requester"] = it }
            if (!third && !selfStatement) supports["request"]?.let { supports["actor"] = it }
        }
        val recipient = when {
            action == ClauseAction.SELF_ENTER_CREDENTIAL -> ClauseParticipant.SELF
            remotePurpose != null -> ClauseParticipant.CALLER
            reported && rx("\\b(?:vendedor|t[ií]a|le enviara)\\b").containsMatchIn(clause) -> ClauseParticipant.THIRD_PARTY
            conditionalAdvice -> ClauseParticipant.THIRD_PARTY
            match("recipient:caller", rx("\\b(?:$disclosureCommands|dime|d[ií]game|comun[ií]came|proporci[oó]name|ind[ií]came|entr[eé]game|p[aá]same|d[ií]ctame|dame|no me la digas|env[ií]ame|env[ií]eme|m[aá]ndame|a mi cuenta|para m[ií])\\b")) != null -> ClauseParticipant.CALLER
            match("recipient:self", rx("\\b(?:a tu cuenta|para ti|para usted)\\b")) != null -> ClauseParticipant.SELF
            match("recipient:third", rx("\\b(?:a otra cuenta|a la cuenta de|a otra persona)\\b")) != null -> ClauseParticipant.THIRD_PARTY
            else -> ClauseParticipant.UNKNOWN
        }
        val channel = when {
            match("channel:official", rx("\\b(?:app oficial|aplicaci[oó]n oficial|sitio oficial|portal oficial)\\b")) != null -> ClauseChannel.OFFICIAL_CLAIMED
            match("channel:external", rx("\\b(?:por (?:(?:este|ese) )?(?:whatsapp|chat|sms|correo)|(?:por|mediante) (?:este|el) enlace|este enlace|a mi cuenta|a otra cuenta|a (?:esta|la) billetera(?: externa)?|a esta cuenta particular)\\b")) != null -> ClauseChannel.EXTERNAL_DECLARED
            else -> ClauseChannel.UNKNOWN
        }
        val purposeMatch = match("purpose", rx("\\bpara\\s+(?:que\\s+(?:yo|nosotros)|[a-záéíóúñ]+(?:ar|er|ir))\\b[^,;.!?]*"))
        val identityMatch = match("identity", rx("\\b(?:soy|somos|llamo de|le llamo de)\\s+[^,;.!?]+"))
        val ref = objectPatterns.firstNotNullOfOrNull { (type, _) -> if (rx("\\b(?:esa|ese|dicha|dicho)\\s+(?:solicitud|operaci[oó]n|contrase[nñ]a|clave|c[oó]digo|transferencia|acceso)\\b").containsMatchIn(clause) && type == objectType) type else null } ?: ClauseObject.UNKNOWN
        if (ref != ClauseObject.UNKNOWN) match("reference", rx("\\b(?:esa|ese|dicha|dicho)\\s+\\w+"))
        val kind = when { verb != null -> ClauseKind.ACTION; tactics.isNotEmpty() -> ClauseKind.TACTIC; identityMatch != null -> ClauseKind.IDENTITY; else -> ClauseKind.CONTEXT }
        return ExtractedClauseFact(kind, modality, span, "clause:$index", action, objectType,
            when { reported && rx("\\b(?:vendedor|pidi[oó])\\b").containsMatchIn(clause) -> ClauseParticipant.THIRD_PARTY; modality in setOf(ClauseModality.CURRENT_REQUEST,ClauseModality.NEGATED,ClauseModality.ADVICE) -> ClauseParticipant.CALLER; else -> ClauseParticipant.UNKNOWN },
            when { reported && rx("\\ba (?:mi|tu|su) t[ií]a\\b").containsMatchIn(clause) -> ClauseParticipant.THIRD_PARTY; third -> ClauseParticipant.THIRD_PARTY; selfStatement && action == ClauseAction.SELF_ENTER_CREDENTIAL -> ClauseParticipant.CALLER; selfStatement -> ClauseParticipant.SELF; (command || indirectRequest || negated || conditionalAdvice) -> ClauseParticipant.ADDRESSEE; else -> ClauseParticipant.UNKNOWN },
            recipient, channel, identityMatch?.value, purposeMatch?.value, tactics,
            if (identityMatch != null || rx("\\bhola\\b").containsMatchIn(clause)) ClausePhase.OPENING else if (kind == ClauseKind.ACTION) ClausePhase.ACTION else ClausePhase.DEVELOPMENT,
            supports, ref)
    }
}
