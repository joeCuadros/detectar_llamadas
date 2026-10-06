package com.app.dectectarllamadas.context

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Conflated immutable snapshots, without user listener callbacks.
 * Owner checks remain atomic. UI collects with dispatched Main and cancels
 * observation with its ViewModel, independently of receiver/worker locks.
 */
internal object ContextPublishedState {
    private var owner: Any? = null
    private val publishedAssessment = MutableStateFlow(ContextAssessment())
    val assessmentUpdates: StateFlow<ContextAssessment> = publishedAssessment.asStateFlow()
    val assessment: ContextAssessment get() = publishedAssessment.value
    @Synchronized fun claim(token: Any) { owner=token; publishedAssessment.value=ContextAssessment() }
    @Synchronized fun publish(token: Any, value: ContextAssessment): Boolean {
        if(owner!==token) return false
        publishedAssessment.value=value
        return true
    }
    @Synchronized fun close(token: Any) {
        if(owner===token) {
            publishedAssessment.value=ContextAssessment(limitations=listOf("Evaluación detenida"))
            owner=null
        }
    }
}
