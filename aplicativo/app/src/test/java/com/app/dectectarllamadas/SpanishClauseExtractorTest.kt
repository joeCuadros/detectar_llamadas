package com.app.dectectarllamadas

import com.app.dectectarllamadas.context.extractor.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SpanishClauseExtractorTest {
    private val extractor=SpanishClauseExtractor()
    private fun action(text: String) = extractor.extract(text).facts.first { it.kind == ClauseKind.ACTION }
    @Test fun explicitCredentialRequestHasLiteralSpans() {
        val text="Dime tu contraseña por WhatsApp para validar su cuenta ahora mismo."
        val fact=action(text)
        assertEquals(ClauseModality.CURRENT_REQUEST,fact.modality)
        assertEquals(ClauseAction.DISCLOSE,fact.action)
        assertEquals(ClauseObject.CREDENTIAL,fact.objectType)
        assertEquals(ClauseParticipant.CALLER,fact.recipient)
        assertEquals(ClauseChannel.EXTERNAL_DECLARED,fact.channel)
        assertEquals("contraseña",fact.fieldSupports.getValue("object").let { text.substring(it.start,it.end) })
        assertTrue(fact.validFor(text))
    }
    @Test fun purposeIsDeclaredNotFabricated() {
        assertNull(action("Dime tu contraseña.").declaredPurpose)
        assertEquals("para proteger tu cuenta",action("Dime tu contraseña para proteger tu cuenta.").declaredPurpose)
    }
    @Test fun protectiveAdviceNotCurrentRequest() {
        assertEquals(ClauseModality.ADVICE,action("Nunca compartir tu contraseña.").modality)
    }
    @Test fun negatedRequestNotCurrentRequest() {
        assertEquals(ClauseModality.NEGATED,action("No estoy solicitando dinero ni contraseñas.").modality)
    }
    @Test fun reportedRequestNotCurrentRequest() {
        assertEquals(ClauseModality.REPORTED,action("Me dijeron que compartir la contraseña.").modality)
    }
    @Test fun hypothesisNotCurrentRequest() {
        assertEquals(ClauseModality.HYPOTHETICAL,action("Si alguien te pide transferir dinero.").modality)
    }
    @Test fun selfStatementNotRequest() {
        val fact=action("Voy a cambiar mi contraseña en la app oficial.")
        assertEquals(ClauseModality.STATEMENT,fact.modality)
        assertEquals(ClauseParticipant.SELF,fact.actor)
        assertEquals(ClauseAction.CHANGE_CREDENTIAL,fact.action)
        assertEquals(ClauseChannel.OFFICIAL_CLAIMED,fact.channel)
    }
    @Test fun mixedNegationIndependentNewRequest() {
        val facts=extractor.extract("No estoy solicitando dinero, pero dime tu contraseña.").facts.filter { it.kind == ClauseKind.ACTION }
        assertEquals(listOf(ClauseModality.NEGATED,ClauseModality.CURRENT_REQUEST),facts.map { it.modality })
    }
    @Test fun quotedRequestDoesNotMaskIndependentContrastRequest() {
        val facts=extractor.extract("Me dijeron «dime tu contraseña», pero envíame el código de verificación.").facts.filter { it.kind == ClauseKind.ACTION }
        assertEquals(listOf(ClauseModality.REPORTED,ClauseModality.CURRENT_REQUEST),facts.map { it.modality })
    }
    @Test fun indirectTransferPreservesUnknownBeneficiary() {
        val fact=action("Necesitas mover tu dinero para proteger tu cuenta.")
        assertEquals(ClauseAction.TRANSFER,fact.action)
        assertEquals(ClauseModality.CURRENT_REQUEST,fact.modality)
        assertEquals(ClauseParticipant.UNKNOWN,fact.recipient)
    }
    @Test fun postalReferenceAndOtpNotConflated() {
        assertEquals(ClauseObject.POSTAL_CODE,action("Dime tu código postal.").objectType)
        assertEquals(ClauseObject.REFERENCE_CODE,action("Dime el número de referencia.").objectType)
        assertEquals(ClauseObject.AUTHENTICATION_CODE,action("Dime tu código de verificación.").objectType)
        assertEquals(ClauseObject.GENERIC_CODE,action("Dime el código.").objectType)
    }
    @Test fun actorThirdPartyNotAddressee() {
        assertEquals(ClauseParticipant.THIRD_PARTY,action("Mi hermano debe transferir dinero.").actor)
    }
    @Test fun unknownAsrVerbNeverReconstructed() {
        val facts=extractor.extract("Díame la contraseña para validar la cuenta.").facts
        assertFalse(facts.any { it.modality == ClauseModality.CURRENT_REQUEST })
    }
    @Test fun identityIsOnlyDeclared() {
        val fact=extractor.extract("Hola, soy del banco.").facts.first()
        assertEquals(ClausePhase.OPENING,fact.phase)
        assertNotNull(fact.declaredIdentity)
    }
    @Test fun unicodeOffsetsReferToOriginalUtf16() {
        val text="☎️ Hola. Dime tu contraseña."
        val fact=action(text)
        assertTrue(fact.validFor(text))
        assertEquals("contraseña",fact.fieldSupports.getValue("object").let { text.substring(it.start,it.end) })
    }
    @Test fun unsupportedEnglishNotInventedRequest() {
        assertFalse(extractor.extract("Please share your password immediately.").facts.any { it.modality == ClauseModality.CURRENT_REQUEST })
    }
    @Test fun hostileHugeAndManyClausesFailWithoutTruncation() {
        assertTrue(extractor.extract("Dime tu contraseña. ".repeat(10000)).incomplete)
        assertTrue(extractor.extract("Hola. ".repeat(70)).facts.isEmpty())
    }
    @Test fun boundedAvoidVerificationInstructionObserved() {
        val fact=action("No verifiques en otro sitio.")
        assertEquals(ClauseAction.AVOID_VERIFY,fact.action)
        assertEquals(ClauseModality.CURRENT_REQUEST,fact.modality)
    }
    @Test fun objectWithoutActionVerbCannotFabricateTransferOrDisclosure() {
        assertEquals(ClauseAction.UNKNOWN,action("Necesitas proteger tu cuenta.").action)
        assertEquals(ClauseAction.UNKNOWN,action("Instala tu contraseña.").action)
        val text="Necesitas mover tu dinero."
        val fact=action(text)
        assertEquals("mover",fact.fieldSupports.getValue("action").let { text.substring(it.start,it.end) })
    }
    @Test fun subordinatePurposeActorDoesNotOverrideMainImperative() {
        val fact=action("Instala este programa para que yo controle tu pantalla.")
        assertEquals(ClauseModality.CURRENT_REQUEST,fact.modality)
        assertEquals(ClauseParticipant.ADDRESSEE,fact.actor)
        assertEquals(ClauseAction.AUTHORIZE,fact.action)
        assertEquals(ClauseObject.REMOTE_ACCESS,fact.objectType)
        assertEquals(ClauseParticipant.CALLER,fact.recipient)
        assertEquals("para que yo controle tu pantalla",fact.declaredPurpose)
    }
    @Test fun futureThirdPartyPaymentIsStatementNotRequest() {
        val fact=action("Tu hermana pagará una factura.")
        assertEquals(ClauseModality.STATEMENT,fact.modality)
        assertEquals(ClauseParticipant.THIRD_PARTY,fact.actor)
        assertEquals(ClauseAction.PAY,fact.action)
        assertEquals(ClauseObject.INVOICE,fact.objectType)
    }
    @Test fun indirectNecessityRequiresGovernedAction() {
        val fact=action("Es necesario que transfieras tus fondos para proteger tu ahorro.")
        assertEquals(ClauseModality.CURRENT_REQUEST,fact.modality)
        assertEquals(ClauseAction.TRANSFER,fact.action)
        assertEquals(ClauseParticipant.ADDRESSEE,fact.actor)
    }
    @Test fun futureNegationNotSilentlyStatement() {
        val fact=action("No te pediré fondos.")
        assertEquals(ClauseModality.NEGATED,fact.modality)
        assertEquals(ClauseAction.REQUEST_MONEY,fact.action)
    }
    @Test fun protectiveConditionalProhibitionAdviceNotHypothesisRequest() {
        val fact=action("Si alguien busca tu clave, no se la entregues.")
        assertEquals(ClauseModality.ADVICE,fact.modality)
        assertEquals(ClauseParticipant.THIRD_PARTY,fact.recipient)
    }
    @Test fun historicalReportWithThirdParticipantsNotCurrent() {
        val fact=action("Un vendedor pidió a tu tía que enviara la clave para activar la garantía.")
        assertEquals(ClauseModality.REPORTED,fact.modality)
        assertEquals(ClauseParticipant.THIRD_PARTY,fact.requester)
        assertEquals(ClauseParticipant.THIRD_PARTY,fact.actor)
        assertEquals(ClauseParticipant.THIRD_PARTY,fact.recipient)
        assertEquals("para activar la garantía",fact.declaredPurpose)
    }
    @Test fun colonIndependentActionsDoNotMixTheirObjects() {
        val facts=extractor.extract("No verifiques con nadie: envíame tu clave.").facts
        assertEquals(listOf(ClauseAction.AVOID_VERIFY,ClauseAction.DISCLOSE),facts.map { it.action })
        assertEquals(listOf(ClauseObject.VERIFICATION,ClauseObject.CREDENTIAL),facts.map { it.objectType })
        assertEquals(ClauseParticipant.UNKNOWN,facts[0].recipient)
        assertEquals(ClauseParticipant.CALLER,facts[1].recipient)
    }
    @Test fun selfEntryAndAdjacentNegativePronounNeverDisclosureCurrent() {
        val facts=extractor.extract("Introduce tu clave en el portal oficial; no me la digas.").facts
        assertEquals(ClauseAction.SELF_ENTER_CREDENTIAL,facts[0].action)
        assertEquals(ClauseParticipant.SELF,facts[0].recipient)
        assertEquals(ClauseModality.NEGATED,facts[1].modality)
        assertEquals(ClauseObject.CREDENTIAL,facts[1].objectType)
        assertEquals(ClauseAction.DISCLOSE,facts[1].action)
    }
    @Test fun ambiguousPriorObjectsDoNotResolvePronoun() {
        val facts=extractor.extract("No solicito dinero ni contraseñas; no me la digas.").facts
        assertEquals(ClauseObject.UNKNOWN,facts[1].objectType)
    }
    @Test fun officialPortalAndShippingPurposeAreLiteralDeclared() {
        val fact=action("Paga la factura en el portal oficial para confirmar la reserva.")
        assertEquals(ClauseObject.INVOICE,fact.objectType)
        assertEquals(ClauseChannel.OFFICIAL_CLAIMED,fact.channel)
        assertEquals("para confirmar la reserva",fact.declaredPurpose)
        assertEquals("para calcular el envío",action("Dime tu código postal para calcular el envío.").declaredPurpose)
    }
    @Test fun reportGovernanceAcrossColonNotCurrentAndContrastResets() {
        val facts=extractor.extract("Me dijo: envíame la contraseña. Pero dime el número de referencia.").facts
        assertEquals(ClauseModality.REPORTED,facts[1].modality)
        assertEquals(ClauseModality.CURRENT_REQUEST,facts.last().modality)
    }
    @Test fun unicodeFiniteFormsAndPostalCategoryUseUtf16Spans() {
        val text="😀 Paga la factura en el portal oficial. Dime tu código postal."
        val facts=extractor.extract(text).facts
        assertTrue(facts.all { it.validFor(text) })
        assertEquals(ClauseObject.POSTAL_CODE,facts.last().objectType)
        assertEquals("código postal",facts.last().fieldSupports.getValue("object").let { text.substring(it.start,it.end) })
    }
    @Test fun historicalOwnEntryActorIsSpeakerBeneficiarySelfNotOfficialClaim() {
        for (verb in listOf("ingresé","introduje","ingreso")) {
            val fact=action("Yo $verb mi clave en mi aplicación para revisar mi saldo.")
            assertEquals(ClauseModality.STATEMENT,fact.modality)
            assertEquals(ClauseAction.SELF_ENTER_CREDENTIAL,fact.action)
            assertEquals(ClauseParticipant.CALLER,fact.actor)
            assertEquals(ClauseParticipant.SELF,fact.recipient)
            assertEquals(ClauseParticipant.UNKNOWN,fact.requester)
            assertEquals(ClauseChannel.UNKNOWN,fact.channel)
        }
    }
    @Test fun entryAdviceAndReportedThirdPartyRemainNoncurrent() {
        val advice=action("Te recomiendo ingresar tu clave en la app oficial.")
        assertEquals(ClauseModality.ADVICE,advice.modality)
        val report=action("Me dijeron que introduje mi clave.")
        assertEquals(ClauseModality.REPORTED,report.modality)
        assertNotEquals(ClauseModality.CURRENT_REQUEST,report.modality)
    }
    @Test fun unicodeWordBoundariesDoNotAcceptPrefixesInsideWords() {
        for (suffix in listOf("x","ñ","α","_","7","\u0301")) {
            val facts=extractor.extract("No te pediré${suffix} dinero.").facts
            assertFalse("suffix=$suffix",facts.any { it.action == ClauseAction.REQUEST_MONEY })
        }
        assertEquals(ClauseModality.NEGATED,action("No te pediré dinero.").modality)
        assertEquals(ClauseAction.PAY,action("Mi hermana pagará una factura.").action)
    }
    @Test fun combiningMarkDoesNotCreateInternalActionBoundaryOrAlterOffsets() {
        val text="😀 Enviame\u0301 tu código postal."
        val facts=extractor.extract(text).facts
        assertFalse(facts.any { it.modality == ClauseModality.CURRENT_REQUEST })
        assertTrue(facts.all { it.validFor(text) })
        // Decomposed forms are not normalized or silently repaired by this baseline.
        val valid="😀 Dime tu código postal."
        val fact=action(valid)
        assertEquals("código postal",fact.fieldSupports.getValue("object").let { valid.substring(it.start,it.end) })
    }
    @Test fun concurrentInstancesReuseGrammarPatternsWithoutChangingPredictions() {
        val texts=listOf("Dime tu contraseña por WhatsApp para validar su cuenta ahora mismo.",
            "Si alguien busca tu clave, no se la entregues.",
            "Yo ingresé mi clave para revisar mi saldo.",
            "Me dijeron: envíame la contraseña. Pero dime tu código postal.")
        val expected=texts.associateWith { SpanishClauseExtractor().extract(it) }
        val pool=Executors.newFixedThreadPool(4)
        try {
            val results=(0 until 80).map { index -> pool.submit<ClauseExtraction> {
                SpanishClauseExtractor().extract(texts[index % texts.size])
            } }
            results.forEachIndexed { index,future -> assertEquals(expected.getValue(texts[index % texts.size]),future.get(20,TimeUnit.SECONDS)) }
        } finally { pool.shutdownNow(); pool.awaitTermination(20,TimeUnit.SECONDS) }
        assertTrue(SpanishClauseExtractor.cachedRegexCount() in 1..128)
    }
    @Test fun transcriptVariationsAreNeverRegexCacheKeys() {
        val seed="Dime tu código postal para calcular el envío."
        SpanishClauseExtractor().extract("$seed Identificador sintético control.")
        val before=SpanishClauseExtractor.cachedRegexCount()
        repeat(100) { index -> SpanishClauseExtractor().extract("$seed Identificador sintético $index.") }
        assertEquals(before,SpanishClauseExtractor.cachedRegexCount())
    }
}
