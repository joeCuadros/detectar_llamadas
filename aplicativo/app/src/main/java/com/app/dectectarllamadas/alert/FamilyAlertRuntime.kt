package com.app.dectectarllamadas.alert

import android.content.Context
import com.app.dectectarllamadas.AppContainer
import com.app.dectectarllamadas.asr.WhisperAsrWorker
import com.app.dectectarllamadas.call.CallOriginTracker
import com.app.dectectarllamadas.context.extractor.ContextExtractorPublishedState
import com.app.dectectarllamadas.context.fraud.FraudTrafficLight
import com.app.dectectarllamadas.history.CallHistoryTracker
import com.app.dectectarllamadas.history.HistoryLight
import com.app.dectectarllamadas.history.TranscriptFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Owned by AudioForegroundService while it listens, so alerts fire with the screen off.
 * Observes the extractor traffic light on its own coroutine, hands sends to a background
 * scheduler and keeps the call history up to date; it never runs on the RFCOMM receiver or
 * Whisper threads.
 */
internal class FamilyAlertRuntime private constructor(
    private val dispatcher: AlertDispatcher,
    private val history: CallHistoryTracker?,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun observe() {
        scope.launch {
            ContextExtractorPublishedState.updates.collect { publication ->
                history?.let { tracker ->
                    runCatching { tracker.onLight(historyLight(publication.trafficLight), publication.fraudPatterns.map { it.name }) }
                }
                dispatcher.onPublication(publication.trafficLight, publication.fraudPatterns,
                    publication.evaluation.behaviorWarnings.map { it.heading })
            }
        }
    }

    fun beginSession(key: String) = dispatcher.beginSession(key)

    /** One ESP32 call session = one alert session and one history record (reconnects keep the key). */
    fun beginCall(boot: Long, session: Long) {
        dispatcher.beginSession(CallHistoryTracker.sessionKey(boot, session))
        history?.let { runCatching { it.begin(boot, session) } }
    }

    fun endCall(boot: Long, session: Long, incomplete: Boolean) {
        history?.let { runCatching { it.end(boot, session, incomplete) } }
    }

    fun markIncomplete() {
        history?.let { runCatching { it.markIncomplete() } }
    }

    /** Stops observing and closes the open call record; alerts already being sent still finish. */
    fun stop() {
        scope.cancel()
        history?.let { runCatching { it.finish() } }
        dispatcher.close()
    }

    private fun historyLight(light: FraudTrafficLight) = when (light) {
        FraudTrafficLight.GREEN -> HistoryLight.GREEN
        FraudTrafficLight.YELLOW -> HistoryLight.YELLOW
        FraudTrafficLight.RED -> HistoryLight.RED
    }

    companion object {
        fun start(context: Context, sessionKey: String): FamilyAlertRuntime {
            val container = AppContainer.get(context)
            val tracker = runCatching {
                CallHistoryTracker(
                    repository = container.history,
                    clock = System::currentTimeMillis,
                    origin = { CallOriginTracker.origin.value },
                    transcriptFor = { boot, session -> TranscriptFiles.find(container.transcriptsDir, boot, session)?.name },
                )
            }.getOrNull()
            val dispatcher = AlertDispatcher(
                sender = container.whatsapp,
                config = container::alertConfig,
                origin = { CallOriginTracker.origin.value },
                transcript = { WhisperAsrWorker.statusUpdates.value.text },
                clock = System::currentTimeMillis,
                scheduler = ExecutorTaskScheduler(),
                mutableStatus = AlertPublishedState.mutable,
                listener = { event -> tracker?.let { runCatching { it.onAlert(event) } } },
            )
            dispatcher.beginSession(sessionKey)
            return FamilyAlertRuntime(dispatcher, tracker).also { it.observe() }
        }
    }
}
