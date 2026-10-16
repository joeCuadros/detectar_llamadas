package com.app.dectectarllamadas.context.fraud

import com.app.dectectarllamadas.context.extractor.ScopedDecisionState
import com.app.dectectarllamadas.context.extractor.ScopedEvaluation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class FraudPublication(val sequence: Long = 0,
    val evaluation: ScopedEvaluation = ScopedEvaluation(ScopedDecisionState.INSUFFICIENT, emptyList(),true,emptyList()),
    val computeNs: Long = 0, val queueDrops: Long = 0,
    val trafficLight: FraudTrafficLight = FraudTrafficLight.GREEN,
    /** Matched call-level fraud patterns, strongest first (empty while GREEN). */
    val fraudPatterns: List<FraudPattern> = emptyList(),
    /** True once the owning worker closed; the light is reset to GREEN. */
    val stopped: Boolean = false)

/** Single owner and latest-request guard for the call traffic light and fraud warnings. */
internal object FraudPublishedState {
    private var owner: Any?=null
    private var requested=0L
    private val mutable=MutableStateFlow(FraudPublication())
    val updates=mutable.asStateFlow()
    val value get()=mutable.value
    @Synchronized fun claim(token: Any) { owner=token; requested=0; mutable.value=FraudPublication() }
    @Synchronized fun reserve(token: Any, sequence: Long): Boolean {
        if(owner!==token || sequence<=requested) return false
        requested=sequence; return true
    }
    @Synchronized fun publish(token: Any, publication: FraudPublication): Boolean {
        if(owner!==token || publication.sequence!=requested) return false
        mutable.value=publication; return true
    }
    @Synchronized fun close(token: Any, sequence: Long, drops: Long) {
        if(owner!==token) return
        mutable.value=FraudPublication(sequence,queueDrops=drops,stopped=true)
        owner=null
    }
}
