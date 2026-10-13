package com.app.dectectarllamadas

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread
import com.app.dectectarllamadas.asr.MelSessionAssembler
import com.app.dectectarllamadas.asr.WhisperAsrWorker
import com.app.dectectarllamadas.context.ContextWorker

/** One recorder and one RFCOMM socket per generation; stop closes only owned resources. */
class AudioForegroundService : Service() {
    companion object {
        @Volatile var isServiceRunning = false
        @Volatile var statusMessage = "Listo para Bluetooth SPP"
        const val ACTION_START = "START"
        const val ACTION_STOP = "STOP"
        const val EXTRA_DEVICE = "device_address"
        const val PREFS = "audio_bluetooth"
        const val SELECTED = "selected_device"
        private const val TAG = "SPP_AUDIO"
        private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val RECEIVER_JOIN_MS = 5_000L
        /** Upper bound for finishing queued finals (a 30 s window takes ~5-17 s on device). */
        private const val DRAIN_TIMEOUT_MS = 60_000L
    }
    private val lifecycleLock = Any()
    private val ownership = ReceiverOwnership()
    @Volatile private var listening = false
    /** Stop requested: the receiver still forwards its final window so recorded audio is transcribed. */
    @Volatile private var draining = false
    private var receiverThread: Thread? = null
    private var socket: BluetoothSocket? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var asr: WhisperAsrWorker? = null
    private var contextWorker: ContextWorker? = null
    private var semanticShadow: com.app.dectectarllamadas.context.semantic.LocalSemanticShadowWorker? = null
    /** Family WhatsApp alert, owned by the listening lifecycle so it works with the screen off. */
    @Volatile private var familyAlerts: com.app.dectectarllamadas.alert.FamilyAlertRuntime? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopGracefully()
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, BluetoothAccess.requiredPermission(Build.VERSION.SDK_INT)) != PackageManager.PERMISSION_GRANTED) {
            statusMessage = "Concede permiso de dispositivos cercanos para Bluetooth"
            stopSelf(); return START_NOT_STICKY
        }
        val address = intent?.getStringExtra(EXTRA_DEVICE)
            ?: getSharedPreferences(PREFS, MODE_PRIVATE).getString(SELECTED, null)
        if (address == null) { statusMessage = "Selecciona un ESP32 emparejado"; stopSelf(); return START_NOT_STICKY }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("audio_spp", "Audio Bluetooth", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, 1, notification("Conectando Bluetooth SPP"),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        synchronized(lifecycleLock) {
            if (!listening) {
                listening = true; isServiceRunning = true
                wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "detectarllamadas:spp").apply { acquire() }
                val token = ownership.start()
                familyAlerts = runCatching {
                    com.app.dectectarllamadas.alert.FamilyAlertRuntime.start(applicationContext, "service-$token")
                }.onFailure { Log.e(TAG, "Family alert runtime unavailable", it) }.getOrNull()
                val ownedSemanticShadow = com.app.dectectarllamadas.context.semantic.LocalSemanticShadowWorker(applicationContext)
                semanticShadow = ownedSemanticShadow
                contextWorker = ContextWorker(
                    decisionWriter = com.app.dectectarllamadas.context.ContextDecisionWriter(directory = java.io.File(filesDir,"diagnostics")),
                    shadowWorker = com.app.dectectarllamadas.context.extractor.ContextExtractorShadowWorker(
                        journal = com.app.dectectarllamadas.context.extractor.ContextExtractorJournal(java.io.File(filesDir,"diagnostics"))),
                    onSnapshot = { snapshot -> ownedSemanticShadow.offer(snapshot) })
                asr = WhisperAsrWorker(filesDir,contextWorker)
                receiverThread = thread(name = "SppReceiver") {
                    // The SPP reader must keep draining RFCOMM while Whisper saturates every core;
                    // a starved reader stalls the ESP32 link and the gap is lost audio.
                    runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
                    receiverLoop(token, address)
                }
            }
        }
        return START_STICKY
    }
    private fun notification(text: String) = NotificationCompat.Builder(this, "audio_spp")
        .setContentTitle("Audio ESP32 por Bluetooth").setContentText(text)
        .setSmallIcon(android.R.drawable.ic_media_play).setPriority(NotificationCompat.PRIORITY_LOW).build()
    private fun status(token: Long, text: String) = synchronized(lifecycleLock) {
        if (ownership.owns(token) && listening && statusMessage != text) {
            statusMessage = text
            getSystemService(NotificationManager::class.java).notify(1, notification(text))
        }
    }
    private fun running(token: Long) = listening && ownership.owns(token)

    private fun receiverLoop(token: Long, address: String) {
        var backoff = 1000L
        var epoch=0L
        var lastBoot:Long?=null
        var lastSession:Long?=null
        var lastSourceOffset:Long?=null
        var expectedSourceOffset:Long?=null
        val lifecycle=ReceiverLifecycleWriter(java.io.File(filesDir,"diagnostics"))
        fun record(event:String,reason:String?=null) {
            lifecycle.offer(ReceiverLifecycleRecord(event,SystemClock.elapsedRealtime(),token,epoch,reason,
                boot=lastBoot,session=lastSession,offset=lastSourceOffset,endOffset=expectedSourceOffset))
        }
        // Preserve source identity and retired/duplicate guards across sockets.
        // Reconnecting transport is not a new call and must not reset transcript.
        val melAssembler = MelSessionAssembler { event ->
            when(event) {
                is com.app.dectectarllamadas.asr.MelEvent.Started -> {
                    lifecycle.offer(ReceiverLifecycleRecord("mel_started",SystemClock.elapsedRealtime(),token,epoch,
                        boot=event.session.boot,session=event.session.session))
                    // One ESP32 call session = one family alert session and one history record (reconnects keep the same key).
                    familyAlerts?.beginCall(event.session.boot, event.session.session)
                }
                is com.app.dectectarllamadas.asr.MelEvent.Incomplete -> {
                    lifecycle.offer(ReceiverLifecycleRecord("mel_incomplete",SystemClock.elapsedRealtime(),token,epoch,
                        boot=event.session.boot,session=event.session.session,
                        offset=event.offset,endOffset=event.endOffset))
                    familyAlerts?.markIncomplete()
                }
                is com.app.dectectarllamadas.asr.MelEvent.Ended -> {
                    lifecycle.offer(ReceiverLifecycleRecord("mel_ended",SystemClock.elapsedRealtime(),token,epoch,
                        reason=if(event.incomplete)"incomplete" else "complete",
                        boot=event.session.boot,session=event.session.session))
                    familyAlerts?.endCall(event.session.boot, event.session.session, event.incomplete)
                }
                else -> Unit
            }
            if (running(token) || (draining && ownership.owns(token))) asr?.accept(event)
        }
        record("receiver_started")
        try {
        while (running(token)) {
            epoch++
            record("socket_attempt")
            var ownedSocket: BluetoothSocket? = null
            val transport = PcmTransport()
            val diagnostic = MelDiagnosticWriter(java.io.File(filesDir,"diagnostics"))
            val vadDiagnostic = VadDiagnosticWriter(java.io.File(filesDir,"diagnostics"))
            val vadWorker = VadShadowWorker({ SileroOnnxBackend(assets.open("vad/silero_vad.onnx").use { it.readBytes() }) },vadDiagnostic::offer)
            val recorder = PcmSessionRecorder(filesDir) { file, reason ->
                Log.i(TAG, "PCM published ${file.name} bytes=${file.length()} reason=$reason")
            }
            try {
                val adapter = getSystemService(BluetoothManager::class.java).adapter
                    ?: throw IOException("Bluetooth no disponible")
                if (!adapter.isEnabled) throw IOException("Activa Bluetooth")
                val device = adapter.bondedDevices.singleOrNull { it.address == address }
                    ?: throw IOException("Empareja el ESP32 seleccionado")
                val candidate = device.createRfcommSocketToServiceRecord(SPP_UUID)
                ownedSocket = candidate
                synchronized(lifecycleLock) {
                    if (!running(token)) { candidate.close(); return }
                    socket = candidate
                }
                status(token, "Conectando Bluetooth SPP")
                // No discovery is performed; cancelDiscovery requires a separate SCAN permission.
                candidate.connect()
                if (!running(token)) break
                backoff = 1000L
                record("socket_connected")
                status(token, "Bluetooth SPP conectado; esperando llamada")
                val input = candidate.inputStream
                val framer = MelStreamFramer()
                val deadlines = PcmStreamDeadlines(SystemClock.elapsedRealtime())
                val buffer = ByteArray(2048)
                val telemetry = PcmStreamTelemetry()
                var lastReport = SystemClock.elapsedRealtime()
                var lastMel: Long? = null
                var melPackets = 0L
                while (running(token)) {
                    val available = input.available()
                    if (available > 0) {
                        val count = input.read(buffer, 0, minOf(available, buffer.size))
                        if (count < 0) throw IOException("Canal Bluetooth cerrado")
                        telemetry.read(count)
                        for (wire in framer.feed(buffer, count)) {
                            if(wire[0]==86.toByte()) {
                                VadTransport.decode(wire)?.let { packet ->
                                    vadWorker.offer(packet)
                                    deadlines.received(SystemClock.elapsedRealtime(),false)
                                }
                                continue // VAD1 is NEVER fed to recorder, MEL assembler or Whisper
                            }
                            if (wire[0] == 77.toByte()) {
                                val packet = MelTransport.decode(wire) ?: continue
                                if(!packet.heartbeat)vadWorker.melIdentity(packet.boot,packet.session)
                                diagnostic.offer(wire,packet)
                                val now = SystemClock.elapsedRealtime()
                                if (!melAssembler.accept(packet)) continue
                                if(!packet.heartbeat) {
                                    lastBoot=packet.boot;lastSession=packet.session
                                    lastSourceOffset=packet.offset
                                    expectedSourceOffset=packet.offset+packet.frames*80L
                                }
                                deadlines.received(now,false)
                                melPackets++
                                when {
                                    packet.endSession -> { lastMel = null; status(token,"Llamada finalizada; Whisper procesando mel") }
                                    !packet.heartbeat -> {
                                        lastMel = now
                                        status(token,"Características mel recibidas; audio no se reconstruye")
                                    }
                                }
                                continue
                            }
                            val chunk = transport.accept(wire) ?: continue
                            telemetry.accepted(chunk)
                            val now = SystemClock.elapsedRealtime()
                            deadlines.received(now, chunk.pcm.isNotEmpty())
                            when {
                                chunk.heartbeat -> Unit
                                chunk.endSession -> { recorder.accept(chunk); deadlines.recordingClosed() }
                                else -> {
                                    recorder.accept(chunk)
                                    if (chunk.missingSamples > 0) Log.w(TAG, "PCM gap: ${chunk.missingSamples} samples")
                                }
                            }
                        }
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (lastMel?.let { now-it >= 3000 } == true) {
                        record("mel_idle_timeout_3s")
                        melAssembler.pause("pausa de características; continuidad no verificada"); lastMel = null
                        status(token,"Mel interrumpido: transcripción incompleta")
                    }
                    if (deadlines.recordingExpired(now)) {
                        recorder.close("no-pcm-incomplete-eos-missing"); deadlines.recordingClosed()
                    }
                    if (deadlines.connectionWarning(now)) Log.w(TAG, "Bluetooth pausa >=5s: mantener canal hasta deadline12s, raw=${telemetry.rawBytes} PCM=${telemetry.pcmBytes}")
                    if (deadlines.connectionExpired(now)) {
                        record("socket_watchdog_12s")
                        throw IOException("Bluetooth sin datos validos por 12 segundos raw=${telemetry.rawBytes} controls=${telemetry.controls} PCM=${telemetry.pcmBytes}")
                    }
                    if (now - lastReport >= 5000) {
                        Log.i(TAG, "PCM rx packets=${telemetry.packets} bytes=${telemetry.pcmBytes} raw=${telemetry.rawBytes} controls=${telemetry.controls} lost=${transport.lostSamples} rejected=${transport.rejectedPackets} discarded=${framer.discardedBytes}")
                        Log.i(TAG,"MEL rx packets=$melPackets frames=${melAssembler.receivedFrames} rejected=${melAssembler.rejected}")
                        if (diagnostic.errors > 0) Log.w(TAG,"Local MEL diagnostics disk errors=${diagnostic.errors}")
                        Log.i(TAG,"VAD SHADOW no-gating drops=${vadWorker.drops} invalidations=${vadWorker.invalidations} failures=${vadWorker.failures} diskDrops=${vadDiagnostic.drops} diskErrors=${vadDiagnostic.errors}")
                        lifecycle.offer(ReceiverLifecycleRecord("receiver_counters",now,token,epoch,
                            boot=lastBoot,session=lastSession,offset=lastSourceOffset,endOffset=expectedSourceOffset,
                            rawBytes=telemetry.rawBytes,melFrames=melAssembler.receivedFrames,
                            rejected=melAssembler.rejected,framerDiscarded=framer.discardedBytes,
                            vadDrops=vadWorker.drops,vadFailures=vadWorker.failures))
                        if(lifecycle.errors>0 || lifecycle.drops>0) Log.w(TAG,"Receiver metadata drops=${lifecycle.drops} errors=${lifecycle.errors}")
                        lastReport = now
                    }
                    if (available == 0) Thread.sleep(10)
                }
            } catch (e: Exception) {
                record("socket_error",e.javaClass.simpleName)
                if (running(token)) {
                    Log.w(TAG, "Bluetooth receiver: ${e.javaClass.simpleName}: ${e.message}")
                    status(token, "Reconectando SPP: ${e.message}")
                }
            } finally {
                vadWorker.close();vadDiagnostic.close()
                diagnostic.close()
                melAssembler.pause("canal interrumpido; esperando reconexión")
                record("socket_cleanup")
                try { recorder.close("channel-close-or-stop-incomplete-eos-missing") }
                catch (e: Exception) { Log.e(TAG, "Partial recording preserved", e) }
                try { ownedSocket?.close() } catch (_: Exception) {}
                synchronized(lifecycleLock) { if (socket === ownedSocket) socket = null }
            }
            val until = SystemClock.elapsedRealtime() + backoff
            record("reconnect_backoff")
            while (running(token) && SystemClock.elapsedRealtime() < until) Thread.sleep(50)
            backoff = minOf(backoff * 2, 8000)
        }
        } finally {
            melAssembler.close(true)
            record("receiver_stopped")
            lifecycle.close()
        }
    }
    /** Stop capture but finish transcribing what was already recorded before releasing resources. */
    private fun stopGracefully() {
        val (receiver, worker) = synchronized(lifecycleLock) {
            if (!listening || draining) {
                if (!listening && !draining) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
                return
            }
            draining = true; listening = false
            statusMessage = "Finalizando transcripción de lo grabado"
            try { socket?.close() } catch (_: Exception) {}
            receiverThread to asr
        }
        thread(name = "CaptureDrain") {
            try {
                receiver?.join(RECEIVER_JOIN_MS)
                worker?.closeAfterDrain(DRAIN_TIMEOUT_MS)
            } finally {
                stopAudio()
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
            }
        }
    }
    private fun stopAudio() = synchronized(lifecycleLock) {
        draining = false; receiverThread = null
        ownership.invalidate(); listening = false; isServiceRunning = false
        asr?.close(); asr = null
        contextWorker?.close(); contextWorker = null
        semanticShadow?.close(); semanticShadow = null
        familyAlerts?.stop(); familyAlerts = null
        statusMessage = "Captura detenida"
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
    }
    override fun onDestroy() { stopAudio(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}
