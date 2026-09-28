package com.app.dectectarllamadas

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs

private fun read16(b: ByteArray, i: Int): Int =
    ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort().toInt()

private fun peakOf(b: ByteArray): Int {
    var p = 0
    var i = 0
    while (i + 1 < b.size) {
        val a = abs(read16(b, i))
        if (a > p) p = a
        i += 2
    }
    return p
}

class AudioForegroundService : Service() {

    companion object {
        @Volatile
        var isServiceRunning = false

        const val ACTION_START = "START"
        const val ACTION_STOP = "STOP"

        private const val TAG = "UDP_AUDIO"
        private const val PORT = 5005
        private const val SAMPLE_RATE = 8000                         // 8 kHz, 16 bit, mono
        private const val BYTES_PER_MS = SAMPLE_RATE * 2 / 1000      // 16 bytes por ms
        private const val PREBUFFER_MS = 250                         // acumular antes de sonar
        private const val TRACK_BUFFER_MS = 600                      // buffer del AudioTrack
        private const val LIVE_MONITOR = true                        // false = solo guardar

        // --- Deteccion de senal ---
        private const val SIGNAL_PEAK = 400                          // amplitud minima = voz
        private const val CLOSE_AFTER_SILENCE_MS = 3000L             // silencio que cierra el archivo
        private const val NO_PACKET_CLOSE_MS = 1500L                 // sin paquetes UDP = cerrar
        private const val PREROLL_MS = 300                           // audio previo a la voz
        private const val MIN_FILE_BYTES = 8000L                     // menos de 0.5 s se descarta
    }

    @Volatile private var isListening = false
    @Volatile private var socket: DatagramSocket? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val playQueue = LinkedBlockingQueue<ByteArray>(200)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAudio()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, "audio_channel")
            .setContentTitle("Escuchando ESP32")
            .setContentText("Guardando audio UDP (puerto $PORT)")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(1, notification)
        startAudio()
        return START_STICKY
    }

    private fun startAudio() {
        if (isListening) return
        isListening = true
        isServiceRunning = true

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "detectarllamadas:udp")
            .apply { acquire() }

        playQueue.clear()
        thread(name = "UdpReceiver") { receiverLoop() }
        if (LIVE_MONITOR) thread(name = "AudioPlayer") { playerLoop() }
    }

    private fun receiverLoop() {
        var fos: FileOutputStream? = null
        var out: BufferedOutputStream? = null
        var file: File? = null
        var written = 0L
        var lastSignalPos = 0L
        var silentBytes = 0L
        var lastPacketAt = 0L
        val preroll = ArrayDeque<ByteArray>()
        var prerollBytes = 0

        fun openFile() {
            val f = newRecordingFile()
            val stream = FileOutputStream(f)
            file = f
            fos = stream
            out = BufferedOutputStream(stream, 16 * 1024)
            written = 0; lastSignalPos = 0; silentBytes = 0
            Log.i(TAG, "Voz detectada, nueva grabacion: ${f.name}")
        }

        fun writeData(data: ByteArray) {
            out?.write(data, 0, data.size)
            written += data.size
            if (LIVE_MONITOR) playQueue.offer(data)
        }

        fun closeFile() {
            val f = file ?: return
            try {
                out?.flush()
                if (lastSignalPos in 1 until written) fos?.channel?.truncate(lastSignalPos)
            } catch (ignored: Exception) {}
            try { out?.close() } catch (ignored: Exception) {}
            val seconds = f.length() / (BYTES_PER_MS * 1000.0)
            if (f.length() < MIN_FILE_BYTES) {
                f.delete()
            } else {
                Log.i(TAG, "Archivo cerrado: ${f.name} (%.1f s)".format(seconds))
            }
            out = null; fos = null; file = null
        }

        try {
            val s = DatagramSocket(null)
            s.reuseAddress = true
            s.soTimeout = 500
            s.bind(InetSocketAddress(PORT))
            socket = s

            val buf = ByteArray(2048)
            val packet = DatagramPacket(buf, buf.size)
            Log.i(TAG, "Escuchando UDP en puerto $PORT")

            while (isListening) {
                try {
                    packet.length = buf.size
                    s.receive(packet)
                    lastPacketAt = SystemClock.elapsedRealtime()

                    // AUDIO EN CRUDO: Copia los bytes tal cual, sin filtros ni suavizados
                    val proc = buf.copyOfRange(0, packet.length)
                    if (proc.isEmpty()) continue

                    val hasSignal = peakOf(proc) >= SIGNAL_PEAK

                    if (out == null) {
                        if (hasSignal) {
                            openFile()
                            preroll.forEach { writeData(it) }
                            preroll.clear(); prerollBytes = 0
                            writeData(proc)
                            lastSignalPos = written
                        } else {
                            preroll.addLast(proc)
                            prerollBytes += proc.size
                            while (prerollBytes > PREROLL_MS * BYTES_PER_MS && preroll.isNotEmpty()) {
                                prerollBytes -= preroll.removeFirst().size
                            }
                        }
                    } else {
                        writeData(proc)
                        if (hasSignal) {
                            lastSignalPos = written
                            silentBytes = 0
                        } else {
                            silentBytes += proc.size
                            if (silentBytes >= CLOSE_AFTER_SILENCE_MS * BYTES_PER_MS) {
                                Log.i(TAG, "Silencio prolongado, cerrando archivo")
                                closeFile()
                            }
                        }
                    }
                } catch (e: SocketTimeoutException) {
                    if (SystemClock.elapsedRealtime() - lastPacketAt > NO_PACKET_CLOSE_MS) {
                        if (out != null) closeFile()
                        preroll.clear(); prerollBytes = 0
                    }
                }
            }
        } catch (e: Exception) {
            if (isListening) Log.e(TAG, "Error UDP: ${e.message}")
        } finally {
            closeFile()
            try { socket?.close() } catch (ignored: Exception) {}
            socket = null
            stopAudio()
            stopSelf()
        }
    }

    private fun playerLoop() {
        var track: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, TRACK_BUFFER_MS * BYTES_PER_MS))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = t

            var buffered = 0
            var playing = false

            while (isListening) {
                val chunk = playQueue.poll(200, TimeUnit.MILLISECONDS)

                if (chunk == null) {
                    if (playing) {
                        t.pause()
                        t.flush()
                        playing = false
                        buffered = 0
                    }
                    continue
                }

                t.write(chunk, 0, chunk.size)

                if (!playing) {
                    buffered += chunk.size
                    if (buffered >= PREBUFFER_MS * BYTES_PER_MS) {
                        t.play()
                        playing = true
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error reproduciendo: ${e.message}")
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (ignored: Exception) {}
        }
    }

    private fun newRecordingFile(): File {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        return File(filesDir, "Llamada_$ts.pcm")
    }

    private fun stopAudio() {
        isListening = false
        isServiceRunning = false
        try { socket?.close() } catch (ignored: Exception) {}
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (ignored: Exception) {}
        wakeLock = null
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            "audio_channel",
            "Audio Service",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        stopAudio()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}