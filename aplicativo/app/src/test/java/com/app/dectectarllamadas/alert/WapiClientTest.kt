package com.app.dectectarllamadas.alert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WapiClientTest {
    private class FakeTransport(var response: () -> HttpResponse) : HttpTransport {
        var url = ""; var headers = emptyMap<String, String>(); var body = ""
        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
            this.url = url; this.headers = headers; this.body = body
            return response()
        }
    }

    private val transport = FakeTransport { HttpResponse(200, "{\"success\":true,\"data\":{\"msgId\":1,\"jid\":\"x\",\"status\":\"sent\"}}") }
    private val client = WapiClient(transport)

    @Test fun postsTextToWapiSendMessageWithSessionKey() {
        assertEquals(SendResult.Sent, client.sendText("key-123", "51987654321", "Hola"))
        assertEquals("https://api.wapi.crafter.run/api/send-message", transport.url)
        assertEquals("Bearer key-123", transport.headers["Authorization"])
        assertEquals("application/json", transport.headers["Content-Type"])
        assertEquals("{\"to\":\"+51987654321\",\"text\":\"Hola\"}", transport.body)
    }

    @Test fun escapesJson() {
        client.sendText("k", "51987654321", "Dijo: \"clave\"\nruta C:\\x\ttab\u0001 ñ")
        assertEquals("{\"to\":\"+51987654321\",\"text\":\"Dijo: \\\"clave\\\"\\nruta C:\\\\x\\ttab\\u0001 ñ\"}", transport.body)
    }

    @Test fun recipientIsInternationalWithPlus() {
        client.sendText("k", "+51 987-654-321", "x")
        assertTrue(transport.body.startsWith("{\"to\":\"+51987654321\""))
    }

    @Test fun missingKeyFailsWithoutCallingNetwork() {
        transport.response = { throw AssertionError("must not call") }
        val result = client.sendText("  ", "51987654321", "x") as SendResult.Failed
        assertEquals(FailureReason.NO_TOKEN, result.reason)
        assertFalse(result.retryable)
    }

    @Test fun personalAccessTokenIsRejectedBeforeSending() {
        transport.response = { throw AssertionError("must not call") }
        val result = client.sendText("wapi_pat_abc", "51987654321", "x") as SendResult.Failed
        assertEquals(FailureReason.UNAUTHORIZED, result.reason)
        assertTrue(result.message.contains("API key de la sesión"))
    }

    private fun failureFor(code: Int): SendResult.Failed {
        transport.response = { HttpResponse(code, "{}") }
        return client.sendText("k", "51987654321", "x") as SendResult.Failed
    }

    @Test fun mapsHttpFailures() {
        assertEquals(FailureReason.UNAUTHORIZED, failureFor(401).reason)
        assertEquals(FailureReason.FORBIDDEN, failureFor(403).reason)
        assertEquals(FailureReason.REJECTED, failureFor(422).reason)
        assertFalse(failureFor(422).retryable)
        assertTrue(failureFor(429).retryable)
        assertEquals(FailureReason.SERVER, failureFor(503).reason)
        assertTrue(failureFor(503).message.contains("conectada"))
        assertTrue(failureFor(500).retryable)
        assertTrue(failureFor(404).message.contains("404"))
    }

    @Test fun unexpectedStatusShowsWapiReason() {
        transport.response = { HttpResponse(409, "{\"success\":false,\"error\":\"Session is not connected\"}") }
        val result = client.sendText("k", "51987654321", "x") as SendResult.Failed
        assertTrue(result.message, result.message.contains("409"))
        assertTrue(result.message, result.message.contains("Session is not connected"))
    }

    @Test fun middlewareMessageFieldIsAlsoShownAndBounded() {
        transport.response = { HttpResponse(409, "{\"message\":\"" + "x".repeat(500) + "\"}") }
        val result = client.sendText("k", "51987654321", "x") as SendResult.Failed
        assertTrue(result.message.length < 260)
    }

    @Test fun networkErrorIsRetryable() {
        transport.response = { throw IOException("down") }
        val result = client.sendText("k", "51987654321", "x") as SendResult.Failed
        assertEquals(FailureReason.NETWORK, result.reason)
        assertTrue(result.retryable)
        assertEquals("No hay conexión a internet o wapi no respondió.", result.message)
    }
}
