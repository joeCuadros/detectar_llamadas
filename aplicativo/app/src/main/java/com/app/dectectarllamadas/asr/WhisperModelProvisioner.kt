package com.app.dectectarllamadas.asr

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** Bytes of [url] starting at [startsAt] (0 when the server ignored the requested range). */
internal class ModelStream(val startsAt: Long, val totalLength: Long?, val input: InputStream,
    private val onClose: () -> Unit = {}) : Closeable {
    override fun close() { try { input.close() } finally { onClose() } }
}

/** Byte-source seam so model provisioning is testable without network. */
internal fun interface ModelSource {
    @Throws(IOException::class)
    fun open(url: String, fromByte: Long): ModelStream
}

/** HTTPS source; resumes with `Range` and follows the HuggingFace https->https CDN redirect. */
internal class HttpModelSource(private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000) : ModelSource {
    override fun open(url: String, fromByte: Long): ModelStream {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeoutMs; connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = true
        if (fromByte > 0) connection.setRequestProperty("Range", "bytes=$fromByte-")
        val length = { connection.contentLengthLong.takeIf { it >= 0 } }
        return when (val code = connection.responseCode) {
            HttpURLConnection.HTTP_PARTIAL -> ModelStream(fromByte,
                totalFromContentRange(connection.getHeaderField("Content-Range")) ?: length()?.plus(fromByte),
                connection.inputStream, connection::disconnect)
            HttpURLConnection.HTTP_OK -> ModelStream(0, length(), connection.inputStream, connection::disconnect)
            // Range starts at the end: the partial file is already whole; the hash decides.
            416 -> { connection.disconnect(); ModelStream(fromByte, fromByte, ByteArrayInputStream(ByteArray(0))) }
            else -> { connection.disconnect(); throw IOException("HTTP $code al descargar el modelo") }
        }
    }
    companion object {
        /** Total size from `bytes a-b/total`; null when absent or `*`. */
        fun totalFromContentRange(header: String?): Long? = header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()
    }
}

/** Downloads the multilingual base model once, resuming partials and verifying SHA-1 before publishing it. */
internal class WhisperModelProvisioner(
    private val source: ModelSource = HttpModelSource(),
    private val url: String = BASE_URL,
    private val expectedSha1: String = BASE_SHA1,
    private val expectedBytes: Long? = BASE_BYTES,
) {
    companion object {
        const val BASE_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin"
        const val BASE_SHA1 = "465707469ff3a37a2b9b8d8f89f2f99de7299dac"
        const val BASE_BYTES = 147_951_465L
        private const val BUFFER_BYTES = 64 * 1024
    }

    /** Returns an existing base/tiny model, or downloads base. Throws [IOException] on network or
     * integrity failure and [CancellationException] when [isCancelled]; a partial is kept for resume
     * unless its hash was wrong. */
    fun ensure(filesDir: File, onProgress: (percent: Int) -> Unit, isCancelled: () -> Boolean): File {
        val dir = File(filesDir, "models")
        val target = File(dir, "ggml-base.bin")
        if (target.isFile) return target
        File(dir, "ggml-tiny.bin").takeIf { it.isFile }?.let { return it }
        dir.mkdirs()
        val partial = File(dir, "ggml-base.bin.download")
        var offset = if (partial.isFile) partial.length() else 0L
        if (expectedBytes != null && offset > expectedBytes) { partial.delete(); offset = 0 }
        if (isCancelled()) throw CancellationException("Descarga del modelo cancelada")
        var lastPercent = -1
        source.open(url, offset).use { stream ->
            if (stream.startsAt != 0L && stream.startsAt != offset) throw IOException("Rango inesperado ${stream.startsAt} != $offset")
            var written = stream.startsAt
            val total = stream.totalLength ?: expectedBytes
            fun report() {
                if (total == null || total <= 0) return
                val percent = (written * 100 / total).toInt().coerceIn(0, 100)
                if (percent != lastPercent) { lastPercent = percent; onProgress(percent) }
            }
            FileOutputStream(partial, stream.startsAt > 0).use { out ->
                val buffer = ByteArray(BUFFER_BYTES)
                report()
                while (true) {
                    if (isCancelled()) throw CancellationException("Descarga del modelo cancelada")
                    val read = stream.input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read); written += read
                    report()
                }
            }
            // A silently dropped connection keeps the partial so the next attempt resumes.
            if (total != null && written < total) throw IOException("Descarga incompleta: $written de $total bytes")
        }
        if (sha1(partial) != expectedSha1.lowercase()) {
            partial.delete()
            throw IOException("El modelo descargado no coincide con el hash esperado")
        }
        if (!partial.renameTo(target)) throw IOException("No se pudo publicar el modelo descargado")
        return target
    }

    private fun sha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
