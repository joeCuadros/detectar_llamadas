package com.app.dectectarllamadas.asr

import java.io.File
import java.util.UUID
import com.app.dectectarllamadas.context.ContextEvent
import com.app.dectectarllamadas.context.ContextWorker
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WhisperAsrStatus(val message: String = "Whisper no iniciado", val text: String = "",
    val incomplete: Boolean = false, val busy: Boolean = false)

internal interface FeatureRecognizer : AutoCloseable {
    fun transcribe(mel: FloatArray, realFrames: Int): String
    fun transcribeDetailed(mel: FloatArray,realFrames: Int) = WhisperResult(transcribe(mel,realFrames))
    fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long) = transcribeDetailed(mel,realFrames)
    fun cancelThrough(jobId: Long) { /* Test/non-native adapters may retain suppression only. */ }
    /** Same job decoded with timestamps (under-transcription retry); null when unsupported. */
    fun transcribeTimestamped(mel: FloatArray,realFrames: Int,jobId: Long): WhisperResult? = null
}
internal data class WhisperModelChoice(val name: String, val file: File)
internal object WhisperModels {
    fun select(filesDir: File, requireBase: Boolean = false): WhisperModelChoice {
        val base = File(filesDir,"models/ggml-base.bin")
        if (base.isFile) return WhisperModelChoice("base",base)
        check(!requireBase) { "Explicit base CPU profile requires the original base model" }
        val tiny = File(filesDir,"models/ggml-tiny.bin")
        check(tiny.isFile) { "Falta modelo local base o tiny multilingüe" }
        return WhisperModelChoice("tiny",tiny)
    }
}
/** Threads for one job: the configured count, capped by the cores online right now. */
internal object WhisperThreadBudget {
    fun forJob(configured: Int, onlineCores: Int): Int = maxOf(1, minOf(configured, onlineCores))
}
private class NativeFeatureRecognizer(model: File, private val threads: Int) : FeatureRecognizer {
    private val handle = WhisperNative.open(model.absolutePath)
    // Re-checked per job: thermal/battery policies can take cores offline mid-call, and the native
    // guard rejects a job that asks for more threads than are online.
    private fun jobThreads() = WhisperThreadBudget.forJob(threads, WhisperNative.cpuThreadCapacity())
    override fun transcribe(mel: FloatArray, realFrames: Int) = transcribeDetailed(mel,realFrames).text
    override fun transcribeDetailed(mel: FloatArray,realFrames: Int) =
        WhisperNative.transcribeMelConfigured(handle,mel,3000,realFrames,jobThreads())
    override fun transcribeCancelable(mel: FloatArray,realFrames: Int,jobId: Long) =
        WhisperNative.transcribeMelCancelable(handle,mel,3000,realFrames,jobThreads(),jobId,false)
    override fun transcribeTimestamped(mel: FloatArray,realFrames: Int,jobId: Long) =
        WhisperNative.transcribeMelCancelable(handle,mel,3000,realFrames,jobThreads(),jobId,true)
    override fun cancelThrough(jobId: Long) { WhisperNative.cancelThrough(handle,jobId) }
    override fun close() = WhisperNative.close(handle)
}

/** The receiver only copies a bounded job. One worker exclusively owns native model lifecycle. */
internal class WhisperAsrWorker(private val filesDir: File,
    private val contextWorker: ContextWorker? = null,
    private val modelProvisioner: WhisperModelProvisioner? = null,
    private val recognizerFactory: ((File) -> FeatureRecognizer)? = null) {
    companion object {
        /** Lower than default (0), above THREAD_PRIORITY_BACKGROUND (10). */
        private const val INFERENCE_NICE = 5
        /** Bound on events held for the next call while the previous call's final finishes. */
        private const val MAX_HELD_EVENTS = 64
        /** Pause between model download attempts while offline. */
        private const val PROVISION_RETRY_MS = 30_000L
        private val publishedStatus = MutableStateFlow(WhisperAsrStatus())
        val statusUpdates: StateFlow<WhisperAsrStatus> = publishedStatus.asStateFlow()
        val status: WhisperAsrStatus get() = publishedStatus.value
        private val statusLock = Any()
        private var nextOwner = 0L
        private var statusOwner = 0L
    }
    private data class Job(val generation: Long, val window: MelEvent.Window, val submittedNs: Long, val id: Long)
    private data class Saved(val session: MelSession, val text: String, val incomplete: Boolean, val ended: Boolean, val model: String, val provisional: Boolean, val runtime: String)
    private val lock = Object()
    private val fileIdentity = UUID.randomUUID().toString().take(8)
    private val owner: Long = synchronized(statusLock) { ++nextOwner; statusOwner = nextOwner; nextOwner }
    @Volatile private var stopped = false
    private var holding = false
    private val heldEvents = ArrayDeque<MelEvent>()
    private var generation = 0L
    private var session: MelSession? = null
    private var pending: Job? = null
    // At most two queued finals, plus one native job. Never block the receiver.
    private var deferredFinal: Job? = null
    private var inFlight = false
    private var activeJob: Job? = null
    private var nextJobId = 0L
    private var cancellationRecognizer: FeatureRecognizer? = null
    /** Last completed provisional: a final over the identical window reuses it instead of re-running Whisper. */
    private class Reusable(val session: MelSession, val generation: Long, val offset: Long, val realFrames: Int,
        val mel: FloatArray, val result: WhisperResult)
    private var reusable: Reusable? = null
    private fun reusableFor(job: Job): WhisperResult? = reusable?.takeIf { r ->
        !job.window.provisional && r.session == job.window.session && r.generation == job.generation &&
            r.offset == job.window.offset && r.realFrames == job.window.realFrames && r.mel.contentEquals(job.window.mel)
    }?.result
    @Volatile private var cancelThroughId = 0L
    @Volatile var cancellationErrors = 0L; private set
    private fun newJob(window: MelEvent.Window) = Job(generation,window,System.nanoTime(),++nextJobId)
    // Called with worker lock held, only for stale work (new session, discontinuity, close).
    // A newer window never cancels an in-flight job: on a hot phone each job takes ~10 s, and
    // cancelling just before it finished left whole calls without text. Native cancellation
    // takes only the short registry lock, never the inference mutex. The watermark also
    // survives cancel-before-native-start.
    private fun cancelActive() {
        val active = activeJob ?: return
        cancelThroughId = maxOf(cancelThroughId,active.id)
        try { cancellationRecognizer?.cancelThrough(active.id) }
        catch (_: Exception) { cancellationErrors++ /* Existing stale-publication guard remains active. */ }
    }
    private var ended = false
    private var incomplete = false
    private var transcript = ""
    private var provisionalText = ""
    private var provisionalOffset = -1L
    private var provisionalFrames = 0
    private var lastCommittedOffset = -1L
    private var modelError: String? = null
    private var modelName = "modelo pendiente"
    private var runtimeProfile: WhisperRuntimeProfile? = null
    private fun runtimeLabel() = runtimeProfile?.let {
        "profile=${it.name}; requested_threads=${it.requestedThreads}; effective_threads=${it.effectiveThreads}; audio_ctx=1500; flash_attention=false"
    } ?: "profile=pending"
    private var savePending: Saved? = null
    @Volatile var metricsErrors = 0L; private set
    private var metricsCapRecorded = false
    private fun displayedText() = if(provisionalText.isBlank()) transcript else
        "$transcript\n[PROVISIONAL ${provisionalFrames*10} ms; recalculable]\n$provisionalText".trim()
    private fun clearProvisional() { provisionalText = ""; provisionalOffset = -1; provisionalFrames = 0 }
    private fun snapshot(): Saved? = session?.let { Saved(it,displayedText(),incomplete,ended && !inFlight && pending == null && deferredFinal == null && provisionalText.isBlank(),modelName,provisionalText.isNotBlank(),runtimeLabel()) }
    init {
        publish("Cargando Whisper local y perfil CPU")
        thread(name = "WhisperFeatures") { run() }
    }
    private fun publish(message: String, busy: Boolean = false) {
        synchronized(statusLock) {
            if (statusOwner == owner) publishedStatus.value = WhisperAsrStatus("[$modelName/es; ${runtimeLabel()}] $message · calidad no validada",displayedText().takeLast(12000),incomplete,busy)
        }
    }
    fun accept(event: MelEvent) = synchronized(lock) {
        if (stopped) return@synchronized
        // A new call arrived while the previous one still had a final to transcribe: hold the new
        // call's events until that final is saved instead of cancelling it (back-to-back calls).
        if (holding) { if (heldEvents.size < MAX_HELD_EVENTS) heldEvents.addLast(event); return@synchronized }
        if (event is MelEvent.Started && session != null && event.session != session && hasPendingFinal()) {
            if (activeJob?.window?.provisional == true) cancelActive()
            if (pending?.window?.provisional == true) { pending = deferredFinal; deferredFinal = null }
            holding = true; heldEvents.addLast(event); lock.notifyAll()
            return@synchronized
        }
        when (event) {
            is MelEvent.Started -> {
                cancelActive()
                generation++; pending = null; deferredFinal = null; session = event.session; ended = false; incomplete = false; transcript = ""; reusable = null
                clearProvisional(); lastCommittedOffset = -1
                contextWorker?.submit(ContextEvent.Started(event.session,generation))
                publish(modelError ?: "Recibiendo mel; Whisper local preparado")
            }
            is MelEvent.Discontinuity -> {
                if (event.session != session) return@synchronized
                cancelActive()
                generation++; pending = null; deferredFinal = null; incomplete = true; reusable = null
                contextWorker?.submit(ContextEvent.Unknown(event.session,generation,event.reason,true))
                clearProvisional()
                transcript = (transcript + "\n[Incompleta: ${event.reason}]\n").takeLast(120000)
                publish("ASR incompleto: ${event.reason}")
                savePending = snapshot(); lock.notifyAll()
            }
            is MelEvent.Incomplete -> {
                if (event.session != session) return@synchronized
                contextWorker?.submit(ContextEvent.Unknown(event.session,generation,event.reason,
                    offset=event.offset,endOffset=event.endOffset))
                incomplete = true
                transcript = (transcript + "\n[Incompleta: ${event.reason}]\n").takeLast(120000)
                publish("ASR incompleto: ${event.reason}",inFlight || pending != null)
                savePending = snapshot(); lock.notifyAll()
            }
            is MelEvent.Window -> {
                if (event.session != session) return@synchronized
                if(event.offset <= lastCommittedOffset) return@synchronized
                if (event.quiet) { contextWorker?.submit(ContextEvent.Unknown(event.session,generation,"quiet_window",offset=event.offset,endOffset=event.endOffset)); publish("Ventana sin señal de voz; no se transcribe"); return@synchronized }
                if (modelError != null) { contextWorker?.submit(ContextEvent.Unknown(event.session,generation,"model_unavailable")); incomplete = true; publish(modelError!!); return@synchronized }
                val queued = pending?.window
                if (queued != null) {
                    if (!queued.provisional) {
                        if(event.provisional) return@synchronized
                        if (event.offset == queued.offset || event.offset == deferredFinal?.window?.offset) return@synchronized
                        if (deferredFinal == null) {
                            deferredFinal = newJob(event)
                            lock.notifyAll(); publish("Finales ASR pendientes conservados",true)
                            return@synchronized
                        }
                        incomplete = true
                        contextWorker?.submit(ContextEvent.Unknown(event.session,generation,"asr_final_queue_overflow",offset=event.offset,endOffset=event.endOffset))
                        transcript = (transcript + "\n[Incompleta: final omitido offset=${event.offset}, duración=${event.realFrames*10} ms; final previo conservado]\n").takeLast(120000)
                        publish("ASR saturado: final pendiente conservado, nuevo final omitido",true)
                        savePending = snapshot(); lock.notifyAll(); return@synchronized
                    }
                    // Latest-wins queue of one pending provisional; a final supersedes it.
                    if(event.provisional && event.offset < queued.offset) return@synchronized
                    if(event.provisional && event.offset == queued.offset && event.realFrames <= queued.realFrames) return@synchronized
                }
                pending = newJob(event); lock.notifyAll()
                publish("Whisper transcribiendo características",true)
            }
            is MelEvent.Ended -> {
                if(event.session != session) return@synchronized
                ended = true; incomplete = incomplete || event.incomplete
                contextWorker?.submit(ContextEvent.Ended(event.session,generation,event.incomplete))
                if(!inFlight && pending == null && deferredFinal == null) contextWorker?.submit(ContextEvent.Drained(event.session,generation))
                publish(if (incomplete) "Llamada terminada: transcripción incompleta" else "Llamada terminada; finalizando ASR",pending != null || inFlight)
                savePending = snapshot()
                lock.notifyAll()
            }
        }
    }
    /** Waits until queued/in-flight windows are transcribed and saved, then closes.
     * Returns false when [timeoutMs] elapsed first; the worker is closed either way. */
    fun closeAfterDrain(timeoutMs: Long): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        fun busy() = inFlight || pending != null || deferredFinal != null || savePending != null
        val drained = synchronized(lock) {
            while (!stopped && busy()) {
                val left = (deadline - System.nanoTime()) / 1_000_000
                if (left <= 0) break
                lock.wait(minOf(left, 200))
            }
            !busy()
        }
        close()
        return drained
    }
    private fun hasPendingFinal() = activeJob?.window?.provisional == false ||
        pending?.window?.provisional == false || deferredFinal != null
    /** Events of the next call, released once the previous call's finals are saved. */
    private fun takeReleasableHeldEvents(): List<MelEvent> = synchronized(lock) {
        if (!holding || inFlight || pending != null || deferredFinal != null || savePending != null) return@synchronized emptyList()
        holding = false
        heldEvents.toList().also { heldEvents.clear() }
    }
    fun close() = synchronized(lock) {
        if (stopped) return@synchronized
        holding = false; heldEvents.clear()
        cancelActive()
        stopped = true; generation++; pending = null; deferredFinal = null; lock.notifyAll()
        publish("Whisper detenido",false)
    }
    private fun run() {
        // Native inference threads inherit this nice value: transcription yields to the Bluetooth reader.
        // Stays above THREAD_PRIORITY_BACKGROUND so the scheduler does not confine it to little cores.
        runCatching { android.os.Process.setThreadPriority(INFERENCE_NICE) }
        var recognizer: FeatureRecognizer? = null
        try {
            val requested = WhisperRuntimeProfile.load(filesDir)
            val capacity = if (recognizerFactory == null) WhisperNative.cpuThreadCapacity()
                else maxOf(1,Runtime.getRuntime().availableProcessors())
            val profile = requested.forHardware(capacity)
            if (modelProvisioner != null && !provisionModel(modelProvisioner)) return
            val selected = WhisperModels.select(filesDir,profile.requireBase)
            synchronized(lock) { modelName = selected.name; runtimeProfile = profile; modelError = null }
            recognizer = recognizerFactory?.invoke(selected.file)
                ?: NativeFeatureRecognizer(selected.file,profile.effectiveThreads)
            synchronized(lock) { cancellationRecognizer = recognizer }
            synchronized(lock) { if (!stopped) publish(if(pending != null) "Whisper transcribiendo características" else "Whisper listo: español, offline",pending != null) }
            while (true) {
                var saved: Saved? = null
                val job = synchronized(lock) {
                    while (!stopped && pending == null && savePending == null) lock.wait()
                    if (stopped) null else {
                        saved = savePending; savePending = null
                        pending.also { pending = deferredFinal; deferredFinal = null; inFlight = it != null; activeJob = it }
                    }
                }
                if (stopped) break
                saved?.let { persist(it) }
                takeReleasableHeldEvents().forEach { accept(it) }
                if (job == null) continue
                val startedNs = System.nanoTime()
                var accepted = false
                var failed = false
                var cancelled = false
                var result: WhisperResult? = null
                var reused = false
                var retried = false
                var retryAccepted = false
                try {
                    val cached = synchronized(lock) { reusableFor(job) }
                    reused = cached != null
                    var decoded = cached ?: recognizer.transcribeCancelable(job.window.mel,job.window.realFrames,job.id)
                    if (!reused && job.window.provisional) synchronized(lock) {
                        if (job.generation == generation) reusable = Reusable(job.window.session,job.generation,
                            job.window.offset,job.window.realFrames,job.window.mel,decoded)
                    }
                    // Finals only: provisionals are recalculated anyway and the retry costs a full decode.
                    if (!job.window.provisional && synchronized(lock) { !stopped && job.generation == generation } &&
                        UnderTranscriptionPolicy.shouldRetry(job.window.realFrames,decoded.text,job.window.quiet)) {
                        recognizer.transcribeTimestamped(job.window.mel,job.window.realFrames,job.id)?.let { retry ->
                            retried = true
                            val chosen = UnderTranscriptionPolicy.choose(job.window.realFrames,decoded,retry)
                            retryAccepted = chosen === retry
                            decoded = chosen
                        }
                    }
                    result = decoded
                    val text = decoded.text.trim()
                    synchronized(lock) {
                        inFlight = false
                        activeJob = null
                        if (!stopped && job.generation == generation && job.window.session == session) {
                            val w = job.window
                            if(w.offset <= lastCommittedOffset || (w.provisional && provisionalOffset == w.offset && w.realFrames < provisionalFrames)) return@synchronized
                            accepted = true
                            contextWorker?.submit(ContextEvent.Revision(w.session,generation,w.offset,w.endOffset,
                                decoded.text,w.provisional,modelName,job.submittedNs,System.nanoTime()))
                            if(w.provisional) {
                                provisionalText = text; provisionalOffset = w.offset; provisionalFrames = w.realFrames
                            } else {
                                if (text.isNotBlank()) transcript = (transcript + "\n" + text).trim().takeLast(120000)
                                lastCommittedOffset = w.offset
                                if(provisionalOffset <= w.offset) clearProvisional()
                            }
                            savePending = snapshot()
                            if(ended && pending == null && deferredFinal == null) contextWorker?.submit(ContextEvent.Drained(w.session,generation))
                            publish(when {
                                pending != null -> "Whisper transcribiendo características"
                                provisionalText.isNotBlank() -> "PROVISIONAL: texto recalculable al crecer el contexto"
                                ended && incomplete -> "Transcripción final incompleta"
                                ended -> "Transcripción final disponible"
                                else -> "Transcripción parcial; esperando más voz"
                            },pending != null)
                        }
                    }
                } catch (_: WhisperInferenceCancelledException) {
                    cancelled = true
                    synchronized(lock) { inFlight = false; activeJob = null; lock.notifyAll() }
                } catch (e: Exception) {
                    failed = true
                    synchronized(lock) {
                        inFlight = false
                        activeJob = null
                        if (!stopped && job.generation == generation) {
                            contextWorker?.submit(ContextEvent.Unknown(job.window.session,generation,"asr_inference_error",offset=job.window.offset,endOffset=job.window.endOffset))
                            if(ended && pending == null && deferredFinal == null) contextWorker?.submit(ContextEvent.Drained(job.window.session,generation))
                            incomplete = true; transcript = (transcript + "\n[Error ASR: ${e.javaClass.simpleName}]\n").takeLast(120000)
                            savePending = snapshot(); publish("Error Whisper: ${e.message ?: e.javaClass.simpleName}")
                        }
                    }
                } finally {
                    metrics(job,startedNs,System.nanoTime(),accepted,failed,cancelled,result,reused,retried,retryAccepted)
                }
            }
        } catch (e: Exception) {
            synchronized(lock) {
                modelError = "Whisper no disponible: ${e.message ?: e.javaClass.simpleName}"
                if (!stopped) publish(modelError!!)
            }
        } catch (e: LinkageError) {
            synchronized(lock) {
                modelError = "Whisper nativo no disponible: ${e.javaClass.simpleName}"
                if (!stopped) publish(modelError!!)
            }
        } finally {
            synchronized(lock) { cancellationRecognizer = null; activeJob = null }
            recognizer?.close()
        }
    }
    /** Downloads the model when missing, retrying until it succeeds; false once the worker stops.
     * While it runs, [modelError] holds the status so incoming windows are marked unavailable. */
    private fun provisionModel(provisioner: WhisperModelProvisioner): Boolean {
        fun show(message: String, busy: Boolean) = synchronized(lock) {
            modelError = message
            if (!stopped) publish(message, busy)
        }
        while (!stopped) {
            try {
                provisioner.ensure(filesDir, { show("Descargando modelo de voz (una sola vez): $it %", true) }) { stopped }
                return true
            } catch (e: Exception) {
                if (stopped) return false
                show("Sin modelo de voz: conéctate a internet; reintentando…", false)
                synchronized(lock) {
                    // accept() notifies on every event: wait out the full pause unless stopped.
                    val deadline = System.nanoTime() + PROVISION_RETRY_MS * 1_000_000
                    while (!stopped) {
                        val left = (deadline - System.nanoTime()) / 1_000_000
                        if (left <= 0) break
                        lock.wait(left)
                    }
                }
            }
        }
        return false
    }
    private fun persist(saved: Saved) {
        val key = saved.session
        val directory = File(filesDir,"transcripts").apply { mkdirs() }
        // Separate service generations cannot overwrite each other's late publications.
        val target = File(directory,"Llamada_${key.boot}_${key.session}_$fileIdentity.txt")
        val partial = File(directory,"${target.name}.part")
        partial.writeText("Whisper ${saved.model}/es; mel externo; beam=5; temperature=0; ${saved.runtime}; incompleta=${saved.incomplete}; final=${saved.ended}; provisional=${saved.provisional}\n${saved.text}",Charsets.UTF_8)
        // Android/POSIX rename atomically replaces the old revision. Windows JVM
        // tests require removing the existing target first (not an Android path).
        if (!partial.renameTo(target)) {
            check(System.getProperty("os.name")?.startsWith("Windows") == true) { "No se pudo publicar transcripción local" }
            // Concurrent JVM test/UI readers briefly hold Windows file locks.
            // Bounded retry on the disk owner only; receiver is never delayed.
            var removed = !target.exists() || target.delete()
            repeat(20) {
                if(!removed) { Thread.sleep(10); removed = !target.exists() || target.delete() }
            }
            check(removed) { "No se pudo reemplazar transcripción local" }
            check(partial.renameTo(target)) { "No se pudo publicar transcripción local" }
        }
    }
    private fun metrics(job: Job, startNs: Long, endNs: Long, accepted: Boolean, failed: Boolean, cancelled: Boolean, result: WhisperResult?,
        reused: Boolean = false, retried: Boolean = false, retryAccepted: Boolean = false) {
        if (metricsCapRecorded) return
        try {
            val folder = File(filesDir,"diagnostics").apply { mkdirs() }
            val file = File(folder,"ASR_metrics_$fileIdentity.jsonl")
            val w = job.window
            val line = """{"model":"$modelName","runtime_profile":"${runtimeProfile?.name ?: "pending"}","requested_threads":${runtimeProfile?.requestedThreads ?: "null"},"effective_threads":${runtimeProfile?.effectiveThreads ?: "null"},"decoder_beam":5,"audio_context":1500,"flash_attention":false,"boot":${w.session.boot},"session":${w.session.session},"generation":${job.generation},"source_offset":${w.offset},"source_end_offset":${w.endOffset},"revision_operation":"${if(w.provisional) "replace_provisional" else "commit_disjoint_prefix"}","frames":${w.realFrames},"is_provisional":${w.provisional},"revision_frames":${w.realFrames},"source_window":${w.offset},"submitted_mono_ns":${job.submittedNs},"started_mono_ns":$startNs,"ended_mono_ns":$endNs,"queue_ms":${(startNs-job.submittedNs)/1_000_000.0},"inference_ms":${(endNs-startNs)/1_000_000.0},"accepted":$accepted,"suppressed_outdated":${!accepted && !failed && !cancelled},"job_id":${job.id},"cancel_requested":${job.id <= cancelThroughId},"cancelled":$cancelled,"reused_provisional":$reused,"timestamp_retry":$retried,"timestamp_retry_accepted":$retryAccepted,"cancellation_errors":$cancellationErrors,"failed":$failed,"quality_calibrated":false,"text_token_count":${result?.textTokenCount ?: 0},"mean_text_logprob":${result?.meanTextLogProb ?: "null"},"no_speech_prob_max":null,"no_speech_available":false,"quality_source":"whisper_cpp_1_7_6_text_token_plog_no_speech_unavailable_multitoken_prompt_logits","asr_window_frames":${MelSessionAssembler.WINDOW_FRAMES},"frontend_lookahead_source_samples":100,"duration_scope":"queue_and_inference_after_window_assembled_not_end_to_end"}"""+"\n"
            if (file.length()+line.toByteArray(Charsets.UTF_8).size <= 256*1024-256) file.appendText(line,Charsets.UTF_8)
            else if (!metricsCapRecorded) {
                file.appendText("{\"type\":\"cap_reached\",\"max_bytes\":262144}\n",Charsets.UTF_8)
                metricsCapRecorded = true
            }
        } catch (_: Exception) { metricsErrors++ /* Diagnostic failure must never abort inference or receiver. */ }
    }
}
