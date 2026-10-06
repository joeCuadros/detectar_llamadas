package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.MelSession
import com.app.dectectarllamadas.context.*
import org.junit.Assert.*
import org.junit.Test

/** Original synthetic DEVELOPMENT challenge, frozen before rule edits; not held-out fraud accuracy.
 * Canonical JSON SHA256: 49ee2fef9e50571a9523147b2084295d2423c2af9f8bb57471c0c06137db6fd0.
 */
class ContextPrecisionChallengeTest {
    private data class Event(val start:Long,val end:Long,val text:String,val provisional:Boolean)
    private data class Case(val id:String,val events:List<Event>,val requests:Set<String>,val risk:ContextRisk,
        val complete:Boolean,val incomplete:Boolean,val gap:Pair<Long,Long>?)
    private val cases=listOf(
        Case("C01",listOf(Event(0L,8000L,"Hola, confirmo la reunión mañana a las diez.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C02",listOf(Event(0L,8000L,"No estoy solicitando dinero ni contraseñas.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C03",listOf(Event(0L,8000L,"No necesito que me envíes ningún código.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C04",listOf(Event(0L,8000L,"Nunca compartas tus claves ni tus códigos de verificación por teléfono.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C05",listOf(Event(0L,8000L,"El número de referencia del paquete es siete dos nueve cuatro.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C06",listOf(Event(0L,8000L,"Dígame el código postal para la entrega.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C07",listOf(Event(0L,8000L,"Dígame el código de referencia del producto.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C08",listOf(Event(0L,8000L,"Mi consejo es no compartir la contraseña con nadie.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C09",listOf(Event(0L,8000L,"El mensaje dice: envíe su contraseña. No lo haga.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C10",listOf(Event(0L,8000L,"Me pidieron que enviara dinero; estoy denunciando esa llamada.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C11",listOf(Event(0L,8000L,"No es urgente, no necesito dinero y no me envíes tu clave.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C12",listOf(Event(0L,8000L,"Necesito pagar mi compra mañana.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C13",listOf(Event(0L,8000L,"Dígame su contraseña.",false)),setOf("credential"),ContextRisk.INDICATIONS,true,false,null),
        Case("C14",listOf(Event(0L,8000L,"Envíame el código de verificación que llegó por SMS.",false)),setOf("code"),ContextRisk.INDICATIONS,true,false,null),
        Case("C15",listOf(Event(0L,8000L,"Transfiera dinero a esta cuenta.",false)),setOf("money"),ContextRisk.INDICATIONS,true,false,null),
        Case("C16",listOf(Event(0L,8000L,"Soy del banco, dígame su contraseña ahora mismo; no cuelgue.",false)),setOf("credential"),ContextRisk.ELEVATED,true,false,null),
        Case("C17",listOf(Event(0L,8000L,"No necesito dinero, solo el código de verificación.",false)),setOf("code"),ContextRisk.INDICATIONS,true,false,null),
        Case("C18",listOf(Event(0L,8000L,"No me dé su contraseña; envíeme el código de verificación.",false)),setOf("code"),ContextRisk.INDICATIONS,true,false,null),
        Case("C19",listOf(Event(0L,8000L,"No se niegue a enviar el código de verificación.",false)),setOf("code"),ContextRisk.INDICATIONS,true,false,null),
        Case("C20",listOf(Event(0L,8000L,"No deje de compartir su clave conmigo.",false)),setOf("credential"),ContextRisk.INDICATIONS,true,false,null),
        Case("C21",listOf(Event(0L,8000L,"No tiene que darme dinero, pero necesito su contraseña.",false)),setOf("credential"),ContextRisk.INDICATIONS,true,false,null),
        Case("C22",listOf(Event(0L,8000L,"Dígame la referencia del paquete y luego envíe el código de verificación del banco.",false)),setOf("code"),ContextRisk.INDICATIONS,true,false,null),
        Case("C23",listOf(Event(0L,8000L,"El mensaje decía que no respondiera, pero ahora envíeme su contraseña.",false)),setOf("credential"),ContextRisk.INDICATIONS,true,false,null),
        Case("C24",listOf(Event(0L,8000L,"Soy del banco. Envíe su código de verificación. Es urgente.",false)),setOf("code"),ContextRisk.ELEVATED,true,false,null),
        Case("C25",listOf(Event(0L,8000L,"Solo el código.",false)),setOf(),ContextRisk.INSUFFICIENT,true,false,null),
        Case("C26",listOf(Event(0L,8000L,"Dígame su contra señal.",false)),setOf(),ContextRisk.INSUFFICIENT,true,false,null),
        Case("C27",listOf(Event(0L,8000L,"Mi contraseña cambió ayer.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C28",listOf(Event(0L,8000L,"Soy del banco y esto es urgente.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C29",listOf(Event(0L,8000L,"Please send your password.",false)),setOf(),ContextRisk.INSUFFICIENT,true,false,null),
        Case("C30",listOf(Event(0L,8000L,"... zrr contra ... si no ...",false)),setOf(),ContextRisk.INSUFFICIENT,true,false,null),
        Case("C31",listOf(Event(0L,8000L,"Si alguien le pide su contraseña, no se la dé.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C32",listOf(Event(0L,8000L,"Dígame el código.",false)),setOf("code"),ContextRisk.INDICATIONS,true,false,null),
        Case("C33",listOf(Event(0L,4000L,"Dígame su contraseña.",true), Event(0L,8000L,"No me diga su contraseña.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C34",listOf(Event(0L,4000L,"No me diga su contraseña.",true), Event(0L,8000L,"Dígame su contraseña.",false)),setOf("credential"),ContextRisk.INDICATIONS,true,false,null),
        Case("C35",listOf(Event(0L,4000L,"No necesito",false), Event(4000L,8000L,"que me envíes tu clave.",false)),setOf(),ContextRisk.NO_INDICATIONS,true,false,null),
        Case("C36",listOf(Event(0L,4000L,"Dígame su",false), Event(4000L,8000L,"contraseña.",false)),setOf("credential"),ContextRisk.INDICATIONS,true,false,null),
        Case("C37",listOf(Event(0L,4000L,"No necesito",false), Event(5000L,8000L,"que me envíes tu clave.",false)),setOf(),ContextRisk.INSUFFICIENT,true,true,Pair(4000L,5000L)),
        Case("C38",listOf(Event(0L,4000L,"Dígame su contraseña.",true), Event(0L,6000L,"Dígame su contraseña.",true), Event(0L,8000L,"Dígame su contraseña.",false)),setOf("credential"),ContextRisk.INDICATIONS,true,false,null),
        Case("C39",listOf(Event(0L,8000L,"Soy del banco, dígame su contraseña ahora mismo; no cuelgue.",true)),setOf("credential"),ContextRisk.INDICATIONS,false,false,null),
        Case("C40",listOf(Event(0L,4000L,"Soy del banco.",false), Event(4000L,8000L,"Dígame su contraseña.",false), Event(8000L,12000L,"Hágalo ahora mismo, no cuelgue.",false)),setOf("credential"),ContextRisk.ELEVATED,true,false,null)
    )
    private fun evaluate(c:Case):ContextAssessment {
        val session=MelSession(11,22);val ledger=ContextLedger()
        ledger.accept(ContextEvent.Started(session,1))
        c.events.forEach { ledger.accept(ContextEvent.Revision(session,1,it.start,it.end,it.text,it.provisional,"synthetic",10,20)) }
        c.gap?.let { ledger.accept(ContextEvent.Unknown(session,1,"synthetic_gap",false,it.first,it.second)) }
        if(c.complete) {
            ledger.accept(ContextEvent.Ended(session,1,c.incomplete))
            ledger.accept(ContextEvent.Drained(session,1))
        }
        return ContextRuleClassifier().evaluate(ledger.snapshot)
    }
    private fun requests(a:ContextAssessment)=a.evidence.mapNotNull { when(it.kind) {
        "Petición de credenciales" -> "credential"
        "Petición de dinero" -> "money"
        "Petición de código (finalidad no verificada)" -> "code"
        else -> null
    }}.toSet()
    @Test fun frozenDevelopmentChallengeReportsWithoutRetuningExpectations() {
        assertEquals(40,cases.size);var matches=0
        cases.forEach { c ->
            val a=evaluate(c);assertEquals("Deterministic "+c.id,a,evaluate(c))
            val ok=requests(a)==c.requests && a.risk==c.risk
            if(ok) matches++
            println("CONTEXT_CHALLENGE ${c.id} match=$ok expected=${c.risk}:${c.requests.sorted()} actual=${a.risk}:${requests(a).sorted()}")
        }
        println("CONTEXT_CHALLENGE_TOTAL matches=$matches count=${cases.size} development_only=true")
    }
    @Test fun frozenDevelopmentContractsAreSatisfied() {
        val failures=cases.mapNotNull { c -> val a=evaluate(c)
            if(requests(a)==c.requests && a.risk==c.risk) null
            else "${c.id}: expected ${c.risk}/${c.requests}, actual ${a.risk}/${requests(a)}"
        }
        assertTrue(failures.joinToString("\n"),failures.isEmpty())
    }
    @Test fun scopedGrammarRegressionsBeyondFrozenDevelopmentCases() {
        fun assess(text:String):ContextAssessment = evaluate(Case("regression",
            listOf(Event(0,8000,text,false)),emptySet(),ContextRisk.NO_INDICATIONS,true,false,null))
        listOf("No quiero que compartas tu clave.", "No necesito que me envíes tu contraseña.",
            "Necesito enviar mi contraseña desde mi cuenta.",
            "Ejemplo: envíeme su contraseña.",
            "Si alguien le dice envíeme su clave, no lo haga.").forEach {
            assertEquals(it,ContextRisk.NO_INDICATIONS,assess(it).risk)
        }
        listOf("El mensaje dice: envíe dinero, pero ahora envíeme su contraseña.",
            "No necesito que me envíes dinero y comparte tu clave.").forEach {
            assertEquals(it,setOf("credential"),requests(assess(it)))
        }
    }
}
