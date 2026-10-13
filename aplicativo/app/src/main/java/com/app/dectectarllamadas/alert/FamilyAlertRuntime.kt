package com.app.dectectarllamadas.alert

import android.content.Context
import com.app.dectectarllamadas.AppContainer
import com.app.dectectarllamadas.asr.WhisperAsrWorker
import com.app.dectectarllamadas.call.CallOriginTracker
import com.app.dectectarllamadas.context.extractor.ContextExtractorPublishedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Owned by AudioForegroundService while it listens, so alerts fire with the screen off.
 * Observes the extractor traffic light on its own coroutine and hands sends to a background
 * scheduler; it never runs on the RFCOMM receiver or Whisper threads.
 */
internal class FamilyAlertRuntime private constructor(private val dispatcher: AlertDispatcher) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun observe() {
        scope.launch {
            ContextExtractorPublishedState.updates.collect { publication ->
                dispatcher.onPublication(publication.trafficLight,
                    publication.evaluation.behaviorWarnings.map { it.heading })
            }
        }
    }

    fun beginSession(key: String) = dispatcher.beginSession(key)

    /** Stops observing; alerts already being sent still finish in the background. */
    fun stop() {
        scope.cancel()
        dispatcher.close()
    }

    companion object {
        fun start(context: Context, sessionKey: String): FamilyAlertRuntime {
            val container = AppContainer.get(context)
            val dispatcher = AlertDispatcher(
                sender = container.whatsapp,
                config = container::alertConfig,
                origin = { CallOriginTracker.origin.value },
                transcript = { WhisperAsrWorker.statusUpdates.value.text },
                clock = System::currentTimeMillis,
                scheduler = ExecutorTaskScheduler(),
                mutableStatus = AlertPublishedState.mutable,
            )
            dispatcher.beginSession(sessionKey)
            return FamilyAlertRuntime(dispatcher).also { it.observe() }
        }
    }
}
