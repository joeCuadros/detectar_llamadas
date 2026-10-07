package com.app.dectectarllamadas.alert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WhapiClientTest {
    private class FakeTransport(var response: () -> HttpResponse) : HttpTransport {
        var url = ""; var headers = emptyMap<String, String>(); var body = ""
        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
            this.url = url; this.headers = headers; this.body = body
            return response()
        }
    }

    private val transport = FakeTransport { HttpResponse(200, "{\"sent\":true}") }
    private val client = WhapiClient(transport)

    @Test fun postsTextMessageWithBearerToken() {
        assertEquals(SendResult.Sent, client.sendText("tok-123", "51987654321", "Hola"))
        assertEquals("https://gate.whapi.cloud/messages/text", transport.url)
        assertEquals("Bearer tok-123", transport.headers["Authorization"])
        assertEquals("application/json", transport.headers["Content-Type"])
        assertEquals("{\"to\":\"51987654321\",\"body\":\"Hola\"}", transport.body)
    }

    @Test fun escapesJson() {
        client.sendText("t", "51987654321", "Dijo: \"clave\"\nruta C:\\x\ttab\u0001 ñ")
        assertEquals("{\"to\":\"51987654321\",\"body\":\"Dijo: \\\"clave\\\"\\nruta C:\\\\x\\ttab\\u0001 ñ\"}", transport.body)
    }

    @Test fun recipientIsDigitsOnly() {
        client.sendText("t", "+51 987-654-321", "x")
        assertTrue(transport.body.startsWith("{\"to\":\"51987654321\""))
    }

    @Test fun missingTokenFailsWithoutCallingNetwork() {
        transport.response = { throw AssertionError("must not call") }
        val result = client.sendText(" ", "51987654321", "x") as SendResult.Failed
        assertEquals(FailureReason.NO_TOKEN, result.reason)
        assertFalse(result.retryable)
    }

    private fun failureFor(code: Int): SendResult.Failed {
        transport.response = { HttpResponse(code, "{}") }
        return client.sendText("t", "51987654321", "x") as SendResult.Failed
    }

    @Test fun mapsHttpErrors() {
        assertEquals(FailureReason.UNAUTHORIZED, failureFor(401).reason)
        assertEquals("El token de Whapi.Cloud no es válido. Revísalo en Ajustes.", failureFor(401).message)
        assertEquals(FailureReason.PAYMENT_REQUIRED, failureFor(402).reason)
        assertEquals(FailureReason.FORBIDDEN, failureFor(403).reason)
        assertEquals(FailureReason.RATE_LIMITED, failureFor(429).reason)
        assertEquals(FailureReason.SERVER, failureFor(500).reason)
        assertEquals(FailureReason.SERVER, failureFor(503).reason)
        assertEquals(FailureReason.REJECTED, failureFor(400).reason)
    }

    @Test fun onlyTransientErrorsAreRetryable() {
        assertFalse(failureFor(401).retryable)
        assertFalse(failureFor(402).retryable)
        assertFalse(failureFor(403).retryable)
        assertFalse(failureFor(400).retryable)
        assertTrue(failureFor(429).retryable)
        assertTrue(failureFor(502).retryable)
    }

    @Test fun networkErrorIsRetryable() {
        transport.response = { throw IOException("timeout") }
        val result = client.sendText("t", "51987654321", "x") as SendResult.Failed
        assertEquals(FailureReason.NETWORK, result.reason)
        assertTrue(result.retryable)
        assertEquals("No hay conexión a internet o Whapi.Cloud no respondió.", result.message)
    }
}
