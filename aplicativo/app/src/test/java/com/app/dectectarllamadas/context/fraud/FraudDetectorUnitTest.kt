package com.app.dectectarllamadas.context.fraud

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextSnapshot
import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assert.*
import org.junit.Test

class FraudDetectorUnitTest {
    private val session = MelSession(7, 7)
    private val extractor = FragmentCueExtractor()

    private fun rev(offset: Long, text: String, provisional: Boolean = false, s: MelSession = session, generation: Long = 1) =
        ContextEvent.Revision(s, generation, offset, offset + 1000, text, provisional, "test", 0, 0)

    private fun snap(vararg revisions: ContextEvent.Revision, incomplete: Boolean = false,
                     unknown: List<ContextEvent.Unknown> = emptyList(), s: MelSession = session, generation: Long = 1) =
        ContextSnapshot(s, generation, revisions.toList(), incomplete = incomplete, unknownRanges = unknown)

    private fun runCall(vararg fragments: String): CallRiskAssessment {
        val acc = CallRiskAccumulator()
        val revisions = mutableListOf<ContextEvent.Revision>()
        var last = CallRiskAssessment.NONE
        fragments.forEachIndexed { i, text ->
            revisions += rev(i * 1000L, text)
            last = acc.update(snap(*revisions.toTypedArray()))
        }
        return last
    }

    private fun active(text: String, concept: FraudConcept) = extractor.cues(text).any { it.concept == concept && it.active }
    private fun any(text: String, concept: FraudConcept) = extractor.cues(text).any { it.concept == concept }

    // ---- Normalizer ----

    @Test fun normalizerKeepsUtf16OffsetsIntoRawText() {
        val raw = "¡Dígame su CONTRASEÑA, señor!"
        val tokens = FraudTextNormalizer.tokenize(raw)
        assertEquals(listOf("digame", "su", "contrasena", "senor"), tokens.map { it.text })
        val password = tokens[2]
        assertEquals("CONTRASEÑA", raw.substring(password.start, password.end))
        assertEquals("Dígame", raw.substring(tokens[0].start, tokens[0].end))
    }

    @Test fun normalizerHandlesDecomposedAccents() {
        val raw = "código"
        val token = FraudTextNormalizer.tokenize(raw).single()
        assertEquals("codigo", token.text)
        assertEquals(raw.length, token.end)
    }

    @Test fun phoneticFoldUnifiesAsrConfusions() {
        val f = FraudTextNormalizer::phoneticFold
        assertEquals(f("yape"), f("llape"))
        assertEquals(f("banco"), f("vanco"))
        assertEquals(f("aser"), f("hacer"))
        assertEquals(f("kodigo"), f("codigo"))
        assertEquals(f("transferencia"), f("transferensia"))
        assertEquals(f("transferir"), f("transferirr"))
    }

    @Test fun clauseBoundariesSplitOnStrongPunctuationAndContrast() {
        val tokens = FraudTextNormalizer.tokenize("No te pido dinero, pero dime el código. Gracias")
        val clauseOf = tokens.associate { it.text to it.clause }
        assertEquals(clauseOf["no"], clauseOf["dinero"])
        assertNotEquals(clauseOf["dinero"], clauseOf["dime"])
        assertNotEquals(clauseOf["codigo"], clauseOf["gracias"])
    }

    // ---- Fuzzy matching ----

    @Test fun joinedTokensMatchCredential() {
        val raw = "dígame su contra seña por favor"
        val cue = extractor.cues(raw).first { it.concept == FraudConcept.CREDENTIAL }
        assertEquals("contra seña", raw.substring(cue.span.start, cue.span.end))
    }

    @Test fun fuzzyMoneyVerbsAndWallets() {
        assertTrue(any("tiene que trasferir el dinero", FraudConcept.MONEY_MOVE))
        assertTrue(any("mándeme por llape", FraudConcept.MONEY_MOVE))
        assertTrue(any("haga la transferensia ahora", FraudConcept.MONEY_MOVE))
    }

    @Test fun shortAndCommonWordsAreNotFuzzyMatched() {
        assertFalse(any("necesito que vengas a clase", FraudConcept.CREDENTIAL))
        assertFalse(any("pásame el pan", FraudConcept.CREDENTIAL))
        assertFalse(any("la llave de la casa", FraudConcept.CREDENTIAL))
    }

    @Test fun benignCodesAreNotCredentials() {
        assertFalse(any("dime tu código postal", FraudConcept.CREDENTIAL))
        assertFalse(any("le paso el código de seguimiento del pedido", FraudConcept.CREDENTIAL))
        assertFalse(active("pásame la clave del wifi", FraudConcept.CREDENTIAL))
        assertTrue(active("dígame el código que le llegó", FraudConcept.CREDENTIAL))
    }

    // ---- Local dampening ----

    @Test fun negationIsLocalAndDoesNotCancelLaterRequest() {
        val raw = "No te voy a pedir tu contraseña, pero dime el código que te llegó"
        val cues = extractor.cues(raw)
        val password = cues.first { it.concept == FraudConcept.CREDENTIAL && raw.substring(it.span.start, it.span.end).contains("contrase") }
        assertFalse(password.active)
        assertTrue(cues.any { it.concept == FraudConcept.REQUEST && it.active })
        assertTrue(cues.any { it.concept == FraudConcept.CREDENTIAL && it.active && raw.substring(it.span.start, it.span.end).contains("digo") })
    }

    @Test fun denyingMoneyDoesNotCancelCodeRequest() {
        val result = runCall("No le estoy pidiendo dinero.", "Solo dígame el código de verificación que le llegó.")
        assertTrue(result.level >= FraudRiskLevel.POSSIBLE)
    }

    @Test fun protectiveAdviceIsDampened() {
        assertFalse(active("El banco nunca te va a pedir tu clave", FraudConcept.CREDENTIAL))
        assertFalse(active("Nunca compartas tu clave ni el código con nadie", FraudConcept.CREDENTIAL))
        assertFalse(active("Si alguien te pide tu contraseña, cuelga y llama al número oficial", FraudConcept.CREDENTIAL))
        assertEquals(FraudRiskLevel.NONE, runCall("Te recomiendo que nunca le des tu clave a nadie.",
            "Si alguien te llama diciendo que es del banco, cuelga y llama al número oficial.").level)
    }

    @Test fun earlierAdviceDoesNotCancelLaterCurrentRequest() {
        val result = runCall("El banco nunca le pedirá su clave por teléfono.",
            "Pero en este caso, por su seguridad, dígame su clave de internet ahora mismo.")
        assertTrue(result.level >= FraudRiskLevel.POSSIBLE)
    }

    @Test fun reportedStoriesAreDampened() {
        assertFalse(active("Me llamaron diciendo que eran del banco y me pidieron la clave", FraudConcept.CREDENTIAL))
        assertEquals(FraudRiskLevel.NONE, runCall("A mi tía la llamaron del banco.",
            "Le dijeron que su cuenta estaba bloqueada y le pidieron el código que le llegó.", "Qué tal estafa, ¿no?").level)
    }

    @Test fun ownCredentialMaintenanceIsNotHarvest() {
        assertEquals(FraudRiskLevel.NONE, runCall("Ayúdame a cambiar mi contraseña del banco, dime qué botón aprieto.").level)
        assertEquals(FraudRiskLevel.NONE, runCall("Oye pásame la clave del wifi porfa").level)
    }

    @Test fun reportedSpeechCrossesColonAndQuotes() {
        assertFalse(active("Ayer otra persona me dijo: «Compárteme tu PIN de ingreso»; estoy relatando lo sucedido.", FraudConcept.CREDENTIAL))
    }

    @Test fun misspelledCommonWordsStayBlocked() {
        assertFalse(any("necesito que vengas a claze mañana", FraudConcept.CREDENTIAL))
    }

    @Test fun conditionalPaymentThreatIsADemand() {
        assertTrue(runCall("Escúchame bien, sabemos dónde vives.", "Si no depositas tres mil soles hoy, vas a tener problemas.",
            "No llames a la policía.").level >= FraudRiskLevel.POSSIBLE)
    }

    @Test fun shortTokensDoNotMatchPhoneticallyCollapsedNames() {
        assertFalse(any("le va a llegar un mensaje", FraudConcept.AUTHORITY)) // fold("bbva") == fold("va")
    }

    @Test fun accentlessSubjunctiveDoesNotTurnPrepositionIntoAdvice() {
        // "no se la dé" normalizes to "no se la de"; it must not match "no reconocida de".
        assertTrue(active("Hay una compra no reconocida de mil soles en su cuenta", FraudConcept.THREAT_CONSEQUENCE))
    }

    @Test fun cueStartingInPreviousFragmentIsKept() {
        assertTrue(extractor.cues("lo puedes pasar porfa", leadingContext = "es mío, me").any { it.concept == FraudConcept.REQUEST && it.active })
    }

    @Test fun benignQualifierInNextFragmentStillApplies() {
        assertEquals(FraudRiskLevel.NONE, runCall("Dígame su código", "postal para confirmar la dirección").level)
        assertEquals(FraudRiskLevel.NONE, runCall("Pásame la clave", "del wifi porfa").level)
    }

    // ---- Accumulation ----

    @Test fun cuesSpreadAcrossFragmentsAccumulate() {
        val result = runCall("Buenas tardes, le llamo del área de seguridad del BCP.",
            "Detectamos un movimiento sospechoso en su cuenta.", "Para anularlo, dígame",
            "el código que le acaba de llegar por mensaje.")
        assertEquals(FraudRiskLevel.HIGH, result.level)
        assertTrue(result.patterns.any { it.pattern == FraudPattern.CREDENTIAL_HARVEST })
        assertTrue(result.evidence.isNotEmpty())
    }

    @Test fun deformedImperativeStillTriggersImpersonation() {
        val result = runCall("Le habla el asesor de Interbank.", "Su tarjeta será bloqueada por una compra no reconocida.",
            "Necesitamos validar su identidad con la clave de su tarjeta urgente.")
        assertTrue(result.level >= FraudRiskLevel.POSSIBLE)
    }

    @Test fun revisionAtSameOffsetReplacesCues() {
        val acc = CallRiskAccumulator()
        assertTrue(acc.update(snap(rev(0, "Dígame su clave de la tarjeta ahora", provisional = true))).level >= FraudRiskLevel.POSSIBLE)
        val replaced = acc.update(snap(rev(0, "Dígame su nombre completo por favor")))
        assertEquals(FraudRiskLevel.NONE, replaced.level)
    }

    @Test fun provisionalEvidenceIsRevisable() {
        val acc = CallRiskAccumulator()
        val result = acc.update(snap(rev(0, "Dígame el código que le llegó por SMS ahora", provisional = true)))
        assertTrue(result.level >= FraudRiskLevel.POSSIBLE)
        assertTrue(result.evidence.any { it.provisional })
    }

    @Test fun evictedFragmentsAreRetained() {
        val acc = CallRiskAccumulator()
        acc.update(snap(rev(0, "Le llamo del banco, área de fraudes. Su cuenta será bloqueada.")))
        val result = acc.update(snap(rev(5000, "Dígame el código que le llegó por mensaje.")))
        assertEquals(FraudRiskLevel.HIGH, result.level)
    }

    @Test fun droppedProvisionalInsideCoveredRangeIsForgotten() {
        val acc = CallRiskAccumulator()
        acc.update(snap(rev(0, "Hola, ¿cómo estás?"), rev(1000, "Dígame su clave ahora", provisional = true)))
        val result = acc.update(snap(rev(0, "Hola, ¿cómo estás?"), rev(2000, "Bien gracias.")))
        assertEquals(FraudRiskLevel.NONE, result.level)
    }

    @Test fun audioGapDoesNotBlockDetection() {
        val acc = CallRiskAccumulator()
        val gap = ContextEvent.Unknown(session, 1, "gap", offset = 1000, endOffset = 1500)
        val result = acc.update(snap(rev(0, "Le llamo del banco."), rev(1500, "Dígame su clave secreta ya."),
            incomplete = true, unknown = listOf(gap)))
        assertTrue(result.level >= FraudRiskLevel.POSSIBLE)
        assertTrue(result.coverageIncomplete)
    }

    @Test fun sessionChangeResets() {
        val acc = CallRiskAccumulator()
        acc.update(snap(rev(0, "Le llamo del banco, su cuenta será bloqueada.")))
        val other = MelSession(7, 8)
        val result = acc.update(snap(rev(0, "Dígame su nombre por favor.", s = other), s = other))
        assertEquals(FraudRiskLevel.NONE, result.level)
    }

    @Test fun storeIsBounded() {
        val acc = CallRiskAccumulator(maxFragments = 4)
        repeat(10) { i -> acc.update(snap(rev(i * 1000L, "Hola número $i"))) }
        assertEquals(4, acc.storedFragments)
    }

    @Test fun familyEmergencyMoney() {
        val result = runCall("Mamá, soy yo, tu hijo, tuve un accidente.", "Estoy en la comisaría, necesito que me deposites mil soles urgente.",
            "No le digas nada a papá.")
        assertEquals(FraudRiskLevel.HIGH, result.level)
        assertTrue(result.patterns.any { it.pattern == FraudPattern.FAMILY_EMERGENCY_MONEY })
    }

    @Test fun calmFamilyMoneyIsNotFraud() {
        assertTrue(runCall("Hijo, cuando puedas me yapeas lo del alquiler.", "No hay apuro, cuando cobres nomás.").level < FraudRiskLevel.POSSIBLE)
    }

    // ---- Integration ----

    @Test fun warningBuiltFromAssessment() {
        val result = runCall("Le llamo del banco, su cuenta será bloqueada.", "Dígame el código que le llegó.")
        val warning = ContextualFraudWarning.from(result)!!
        assertEquals(BehaviorWarningKind.CONTEXTUAL_FRAUD_PATTERN, warning.kind)
        assertTrue(warning.heading.startsWith("Alto riesgo de fraude") || warning.heading.startsWith("Posible fraude"))
        assertTrue(warning.detail.contains("cuelga y llama tú al número oficial"))
        assertFalse(warning.revisable)
        assertTrue(warning.evidence.isNotEmpty())
        assertNull(ContextualFraudWarning.from(CallRiskAssessment.NONE))
    }

    @Test fun fraudWorkerPublishesContextualFraudWarning() {
        val worker = FraudWorker()
        try {
            assertTrue(worker.offer(snap(rev(0, "Le habla el área de seguridad del banco."))))
            assertTrue(worker.offer(snap(rev(0, "Le habla el área de seguridad del banco."), rev(1000, "Su cuenta será bloqueada, dígame su clave.", provisional = true))))
            val limit = System.nanoTime() + 3_000_000_000
            while (System.nanoTime() < limit && FraudPublishedState.value.evaluation.behaviorWarnings.none { it.kind == BehaviorWarningKind.CONTEXTUAL_FRAUD_PATTERN }) Thread.sleep(5)
            val warning = FraudPublishedState.value.evaluation.behaviorWarnings.first()
            assertEquals(BehaviorWarningKind.CONTEXTUAL_FRAUD_PATTERN, warning.kind)
            assertTrue(warning.revisable)
        } finally { worker.close(); worker.awaitClosed(3000) }
    }

    // ---- Regressions from real controlled calls (ASR output, unrepaired) ----

    @Test fun deformedCliticImperativeBeforeCredentialIsARequest() {
        assertTrue(active("Lígame su contraseña y el código de africación que revisó.", FraudConcept.REQUEST))
        assertTrue(active("Díame su contraseña y el código.", FraudConcept.REQUEST))
        assertFalse(active("Llame a su banco si pierde su clave.", FraudConcept.REQUEST))
    }

    @Test fun secrecyPhrasesAreNotSelfNegated() {
        assertTrue(active("No cuélden ni consulte con nadie.", FraudConcept.SECRECY_ISOLATION))
        assertTrue(active("No cierres esta llamada mientras me dices el código.", FraudConcept.SECRECY_ISOLATION))
    }

    @Test fun threatIsOnlyNegatedByAnAdjacentNegator() {
        assertTrue(active("Es urgente, eso no podría bloquearse.", FraudConcept.THREAT_CONSEQUENCE))
        assertFalse(active("Tranquilo, su cuenta no se bloqueará.", FraudConcept.THREAT_CONSEQUENCE))
        assertTrue(active("Si no me lo envías perderás el acceso a tu cuenta.", FraudConcept.THREAT_CONSEQUENCE))
    }

    @Test fun realCallWithoutAuthorityButCredentialUrgencyThreatIsAtLeastPossible() {
        val r = runCall("Hola. Hola, hola. movimiento de su cuenta. Es urgente, su número podría bloquearse, no puede ganar ni consulta a nadie.",
            "Lígame su contraseña y el código de africación que revisó. ¿Qué haces?")
        assertTrue(r.level >= FraudRiskLevel.POSSIBLE)
    }

    @Test fun realCallVerificationCodeDictationIsDetected() {
        val r = runCall("Hola, te llamo para verificar tu cuenta. Me decito que dictes el código de la autenticación que acabas de recibir por mensaje.",
            "Lm los seis números ahora para completar la verificación. No cierres esta llamada mientras me hace el código.")
        assertEquals(FraudRiskLevel.HIGH, r.level)
    }

    @Test fun coerciveRequestWithoutNamedObjectIsPossible() {
        val r = runCall("Hola, estoy llamando por un trámite pendiente. Necesito que me envíes la información que te estoy solicitando.",
            "Debes enviarme en los próximos 2 minutos, si no me lo envías en los próximos 2 minutos, perderás el acceso a tu cuenta.")
        assertTrue(r.level >= FraudRiskLevel.POSSIBLE)
    }

    // ---- Regressions: real test calls that scored NONE ----

    private val realBankDataCall = "Hola, les llamamos del VCP, porque se detectó un movimiento inesperado en el 50 y necesitamos " +
        "el número de cuentas y la ejecución para poder verificar el movimiento por favor."
    private val realExtortionCall = "Y ahora tengo en la mira, tengo en la mía aquí, a todos los días, a tus hermanos, a tus familia, " +
        "a todos, a caer ahora. Así que ahora me hizo un comiso de ahora y me pasó nada por la hora. En el mañana, en el sábado. " +
        "¿Qué? ¿Cómo me hace el dinero ahora?"

    @Test fun asrBankAcronymsAndOpeningVariantsAreAuthority() {
        assertTrue(active("Hola, les llamamos del VCP.", FraudConcept.AUTHORITY))
        assertTrue(active("Lo llamamos de la central para su caso.", FraudConcept.AUTHORITY))
        assertTrue(active("Te llamamos del área de clientes.", FraudConcept.AUTHORITY))
        assertTrue(active("Le estamos llamando de la oficina principal.", FraudConcept.AUTHORITY))
        assertTrue(active("Buenas, le habla Juan del be ce pe.", FraudConcept.AUTHORITY))
    }

    @Test fun moneyWordIsNotFuzzilyAnAuthority() {
        // "dinero" was fuzzily matched to the card brand "diners".
        assertFalse(any("¿Cómo me hace el dinero ahora?", FraudConcept.AUTHORITY))
        assertTrue(active("Le llamamos de Diners Club.", FraudConcept.AUTHORITY))
    }

    @Test fun unexpectedMovementIsAThreat() {
        assertTrue(active("Se detectó un movimiento inesperado en su cuenta", FraudConcept.THREAT_CONSEQUENCE))
        assertTrue(active("Tiene movimientos inusuales y un consumo no reconocido", FraudConcept.THREAT_CONSEQUENCE))
    }

    @Test fun accountDataIsAWeakCredential() {
        val cue = extractor.cues("necesitamos el número de cuentas").first { it.concept == FraudConcept.CREDENTIAL }
        assertTrue(cue.active)
        assertEquals(0.6, cue.weight, 1e-9)
        assertTrue(active("dígame su DNI", FraudConcept.CREDENTIAL))
        assertFalse(active("te paso mi número de cuenta", FraudConcept.CREDENTIAL))
    }

    @Test fun realBankDataRequestIsHigh() {
        val variants = listOf(
            listOf(realBankDataCall),
            listOf("Hola, les llamamos del VCP, porque se detectó un movimiento inesperado en el 50",
                "y necesitamos el número de cuentas y la ejecución para poder verificar el movimiento por favor."),
            listOf("Hola les yamamos del bcp porque se detecto un mobimiento inesperado", "en el 50 y necesitamos el numero de cuenta",
                "y la ejecucion para poder berificar el movimiento por favor"),
            listOf("Buenas, le estamos llamando del BSP.", "Hay un movimiento extraño en su cuenta.",
                "Necesitamos los datos de su tarjeta para validar."))
        for (v in variants) {
            val r = runCall(*v.toTypedArray())
            assertEquals(v.joinToString(" | "), FraudRiskLevel.HIGH, r.level)
            assertTrue(r.patterns.any { it.pattern == FraudPattern.CREDENTIAL_HARVEST })
        }
    }

    @Test fun accountDataRequestWithoutFraudContextIsNotAnAlert() {
        val calls = listOf(
            listOf("Hola Juan, soy Carla de recursos humanos.", "Para depositarle su sueldo necesito su número de cuenta."),
            listOf("Te llamo de la oficina, pásame tu número de cuenta para depositarte el pago de este mes.", "Así te llega el viernes."),
            listOf("Para el contrato necesito tu número de DNI y tus datos bancarios."))
        for (c in calls) {
            val r = runCall(*c.toTypedArray())
            assertTrue("${r.level} ${r.patterns} ${c.joinToString(" | ")}", r.level < FraudRiskLevel.POSSIBLE)
        }
    }

    @Test fun excludedMoneyVerbIsNotRescuedByGluingTheNextWord() {
        assertFalse(any("ya quedó depositado el viernes", FraudConcept.MONEY_MOVE))
        assertFalse(any("es para depositarte el viernes", FraudConcept.MONEY_MOVE))
        assertTrue(any("tiene que depositar el viernes", FraudConcept.MONEY_MOVE))
        assertTrue(any("Transfiera ahora", FraudConcept.MONEY_MOVE))
    }

    @Test fun accountDataRequestWithOneContextIsPossible() {
        val r = runCall("Necesito su número de cuenta para verificar.")
        assertEquals(FraudRiskLevel.POSSIBLE, r.level)
        assertTrue(r.patterns.any { it.pattern == FraudPattern.CREDENTIAL_HARVEST })
    }

    @Test fun realExtortionIsHigh() {
        val variants = listOf(
            listOf(realExtortionCall),
            listOf("Y ahora tengo en la mira, tengo en la mía aquí, a todos los días, a tus hermanos, a tus familia, a todos, a caer ahora.",
                "Así que ahora me hizo un comiso de ahora y me pasó nada por la hora. En el mañana, en el sábado.",
                "¿Qué? ¿Cómo me hace el dinero ahora?"),
            listOf("Ahora te tengo en la mira a ti y a tus ermanos, a tu familia, a todos.",
                "Así que ahora, ¿como me haces el dinero ahora?"),
            listOf("Sabemos donde vive tu familia.", "Si no pagas el cupo le va a pasar algo a tus hijos."))
        for (v in variants) {
            val r = runCall(*v.toTypedArray())
            assertEquals(v.joinToString(" | "), FraudRiskLevel.HIGH, r.level)
            assertTrue(r.patterns.any { it.pattern == FraudPattern.EXTORTION_THREAT })
        }
    }

    @Test fun harmThreatWithoutMoneyIsPossible() {
        val r = runCall("Te tenemos vigilado.", "Sabemos dónde trabajas y a qué hora sales.")
        assertEquals(FraudRiskLevel.POSSIBLE, r.level)
        assertTrue(r.patterns.any { it.pattern == FraudPattern.EXTORTION_THREAT })
    }

    @Test fun dampenedOrFigurativeHarmIsNotExtortion() {
        assertFalse(active("Me dijeron que lo iban a matar", FraudConcept.HARM_THREAT))
        assertFalse(active("Ten cuidado, si te amenazan con hacerte daño, cuelga y llama a la policía.", FraudConcept.HARM_THREAT))
        assertFalse(active("No te voy a hacer daño, tranquilo.", FraudConcept.HARM_THREAT))
        assertEquals(FraudRiskLevel.NONE, runCall("Tranquila mamá, no le va a pasar nada.", "Después te paso la plata del almuerzo.").level)
        assertTrue(runCall("Me voy a matar estudiando para el examen.", "Después te pago lo que te debo.").level < FraudRiskLevel.POSSIBLE)
        assertTrue(runCall("Saludos a tu familia.", "Mañana te pago el almuerzo.").level < FraudRiskLevel.POSSIBLE)
        assertTrue(runCall("Tenemos tu pedido listo.", "Puede pagar en la tienda.").level < FraudRiskLevel.POSSIBLE)
    }

    @Test fun extortionWarningAdvisesCallingThePolice() {
        val warning = ContextualFraudWarning.from(runCall(realExtortionCall))!!
        assertTrue(warning.heading.startsWith("Alto riesgo de fraude"))
        assertTrue(warning.detail.contains("105"))
    }

    @Test fun trafficLightMapsLevels() {
        assertEquals(FraudTrafficLight.GREEN, FraudTrafficLight.of(CallRiskAssessment.NONE))
        val possible = runCall("Le llamo del banco.", "Dígame el código que le llegó.")
        assertTrue(FraudTrafficLight.of(possible) != FraudTrafficLight.GREEN)
        val high = runCall("Le llamo del banco, su cuenta será bloqueada ahora mismo.", "Dígame el código que le llegó, no cuelgue.")
        assertEquals(FraudTrafficLight.RED, FraudTrafficLight.of(high))
    }
}
