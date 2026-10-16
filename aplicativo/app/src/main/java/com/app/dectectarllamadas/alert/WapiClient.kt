package com.app.dectectarllamadas.alert

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class HttpResponse(val code: Int, val body: String)

/** Minimal HTTP seam so the WhatsApp client is testable without network. */
interface HttpTransport {
    @Throws(IOException::class)
    fun post(url: String, headers: Map<String, String>, body: String): HttpResponse
}

enum class FailureReason { NO_TOKEN, UNAUTHORIZED, PAYMENT_REQUIRED, FORBIDDEN, RATE_LIMITED, SERVER, NETWORK, REJECTED }

sealed interface SendResult {
    data object Sent : SendResult
    data class Failed(val reason: FailureReason, val message: String, val retryable: Boolean) : SendResult
}

interface AlertSender {
    fun sendText(token: String, to: String, body: String): SendResult
}

/**
 * wapi (WasenderAPI-compatible) `POST /api/send-message`, authenticated with the per-session API key.
 * The account Personal Access Token (`wapi_pat_…`) only manages sessions and is refused here.
 * Maps HTTP failures to typed results with Spanish UI text.
 */
class WapiClient(
    private val transport: HttpTransport,
    private val endpoint: String = ENDPOINT,
) : AlertSender {
    override fun sendText(token: String, to: String, body: String): SendResult {
        if (token.isBlank()) return failure(FailureReason.NO_TOKEN)
        if (token.trim().startsWith(PAT_PREFIX)) return SendResult.Failed(FailureReason.UNAUTHORIZED,
            "Pegaste el token personal (wapi_pat_…). Usa la API key de la sesión de wapi.", false)
        val payload = "{\"to\":${jsonString("+" + to.filter(Char::isDigit))},\"text\":${jsonString(body)}}"
        val response = try {
            transport.post(endpoint, mapOf("Authorization" to "Bearer ${token.trim()}", "Content-Type" to "application/json"), payload)
        } catch (e: IOException) {
            return failure(FailureReason.NETWORK)
        }
        return when (response.code) {
            in 200..299 -> SendResult.Sent
            401 -> failure(FailureReason.UNAUTHORIZED)
            402 -> failure(FailureReason.PAYMENT_REQUIRED)
            403 -> failure(FailureReason.FORBIDDEN)
            422 -> SendResult.Failed(FailureReason.REJECTED,
                "wapi rechazó el mensaje: revisa el número del familiar.", false)
            429 -> failure(FailureReason.RATE_LIMITED)
            503 -> SendResult.Failed(FailureReason.SERVER,
                "La sesión de wapi no está conectada. Vincula el WhatsApp con el código QR.", true)
            in 500..599 -> failure(FailureReason.SERVER)
            else -> SendResult.Failed(FailureReason.REJECTED,
                "wapi rechazó el mensaje (código ${response.code})" +
                    (reason(response.body)?.let { ": $it" } ?: "") + ".", false)
        }
    }

    /** wapi puts the cause in `error` (route handlers) or `message` (middleware). Bounded for the UI. */
    private fun reason(body: String): String? =
        Regex("\"(?:error|message)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.){1,400})\"").find(body)
            ?.groupValues?.get(1)?.replace("\\\"", "\"")?.trim()?.take(160)?.ifEmpty { null }

    private fun failure(reason: FailureReason): SendResult.Failed = when (reason) {
        FailureReason.NO_TOKEN -> SendResult.Failed(reason, "Falta la API key de wapi. Agrégala en Ajustes.", false)
        FailureReason.UNAUTHORIZED -> SendResult.Failed(reason, "La API key de la sesión de wapi no es válida. Revísala en Ajustes.", false)
        FailureReason.PAYMENT_REQUIRED -> SendResult.Failed(reason, "La cuenta de wapi no tiene saldo o el plan venció.", false)
        FailureReason.FORBIDDEN -> SendResult.Failed(reason, "wapi no permite este envío. Revisa que la sesión esté activa.", false)
        FailureReason.RATE_LIMITED -> SendResult.Failed(reason, "wapi recibió demasiados mensajes. Intenta en unos minutos.", true)
        FailureReason.SERVER -> SendResult.Failed(reason, "wapi no está disponible en este momento.", true)
        FailureReason.NETWORK -> SendResult.Failed(reason, "No hay conexión a internet o wapi no respondió.", true)
        FailureReason.REJECTED -> SendResult.Failed(reason, "wapi rechazó el mensaje.", false)
    }

    companion object {
        const val ENDPOINT = "https://api.wapi.crafter.run/api/send-message"
        const val PAT_PREFIX = "wapi_pat_"

        fun jsonString(value: String): String = buildString(value.length + 2) {
            append('"')
            for (c in value) when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u").append(String.format(java.util.Locale.ROOT, "%04x", c.code))
                else -> append(c)
            }
            append('"')
        }
    }
}

/** Real transport over HttpURLConnection with 10 s timeouts. Call off the main thread. */
class UrlConnectionTransport(private val timeoutMs: Int = 10_000) : HttpTransport {
    override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.doOutput = true
            connection.useCaches = false
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(4_096) }.orEmpty()
            return HttpResponse(code, text)
        } finally {
            connection.disconnect()
        }
    }
}
