package com.app.dectectarllamadas.context.extractor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ExtractorPublication(val sequence: Long = 0,
    val evaluation: ScopedEvaluation = ScopedEvaluation(ScopedDecisionState.INSUFFICIENT, emptyList(),true,emptyList()),
    val summary: String = "Información insuficiente · pendiente de transcripción",
    val computeNs: Long = 0, val queueDrops: Long = 0,
    val trafficLight: com.app.dectectarllamadas.context.fraud.FraudTrafficLight =
        com.app.dectectarllamadas.context.fraud.FraudTrafficLight.GREEN,
    /** Matched call-level fraud patterns, strongest first (empty while GREEN). */
    val fraudPatterns: List<com.app.dectectarllamadas.context.fraud.FraudPattern> = emptyList())

/** Independent owner and latest-request guard. Never publishes the baseline detector. */
internal object ContextExtractorPublishedState {
    private var owner: Any?=null
    private var requested=0L
    private val mutable=MutableStateFlow(ExtractorPublication())
    val updates=mutable.asStateFlow()
    val value get()=mutable.value
    @Synchronized fun claim(token: Any) { owner=token; requested=0; mutable.value=ExtractorPublication() }
    @Synchronized fun reserve(token: Any, sequence: Long): Boolean {
        if(owner!==token || sequence<=requested) return false
        requested=sequence; return true
    }
    @Synchronized fun publish(token: Any, publication: ExtractorPublication): Boolean {
        if(owner!==token || publication.sequence!=requested) return false
        mutable.value=publication; return true
    }
    @Synchronized fun close(token: Any, sequence: Long, drops: Long) {
        if(owner!==token) return
        mutable.value=ExtractorPublication(sequence,summary="Información insuficiente · extractor detenido",queueDrops=drops)
        owner=null
    }
}
