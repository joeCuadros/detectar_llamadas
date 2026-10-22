package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Model provisioning with an in-memory byte source: never touches the network. */
class WhisperModelProvisionerTest {
    private val body = ByteArray(10_000) { (it * 31 % 251).toByte() }
    private val sha1 = sha1(body)

    private fun sha1(bytes: ByteArray) = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun root() = Files.createTempDirectory("whisper-provision").toFile()

    /** Serves [content]; honours Range like a 206 unless [ignoreRange]; reads come in small chunks. */
    private class FakeSource(private val content: ByteArray, private val ignoreRange: Boolean = false,
        private val cutAt: Int = Int.MAX_VALUE) : ModelSource {
        val requests = mutableListOf<Long>()
        val urls = mutableListOf<String>()
        override fun open(url: String, fromByte: Long): ModelStream {
            requests += fromByte; urls += url
            val start = if (ignoreRange) 0 else fromByte.toInt()
            val end = minOf(content.size, cutAt)
            val input = object : InputStream() {
                val inner = ByteArrayInputStream(content, start, maxOf(0, end - start))
                override fun read() = inner.read()
                override fun read(b: ByteArray, off: Int, len: Int) = inner.read(b, off, minOf(len, 997))
            }
            return ModelStream(start.toLong(), content.size.toLong(), input)
        }
    }
    private fun provisioner(source: ModelSource, hash: String = sha1) =
        WhisperModelProvisioner(source, url = "mem://base", expectedSha1 = hash, expectedBytes = body.size.toLong())

    @Test fun existingBaseOrTinyIsReturnedWithoutDownloading() {
        for (name in listOf("ggml-base.bin", "ggml-tiny.bin")) {
            val root = root()
            try {
                root.resolve("models").mkdir(); root.resolve("models/$name").writeText("fixture")
                val source = FakeSource(body)
                assertEquals(name, provisioner(source).ensure(root, {}, { false }).name)
                assertTrue(source.requests.isEmpty())
            } finally { root.deleteRecursively() }
        }
    }
    @Test fun fullDownloadVerifiesHashAndPublishesBaseAtomically() {
        val root = root()
        try {
            val source = FakeSource(body)
            val progress = mutableListOf<Int>()
            val file = provisioner(source).ensure(root, { progress += it }, { false })
            assertEquals(root.resolve("models/ggml-base.bin"), file)
            assertArrayEquals(body, file.readBytes())
            assertFalse(root.resolve("models/ggml-base.bin.download").exists())
            assertEquals(listOf(0L), source.requests); assertEquals(listOf("mem://base"), source.urls)
            assertEquals(100, progress.last())
            assertEquals("progress is throttled to integer changes", progress.distinct(), progress)
            assertEquals(progress.sorted(), progress)
        } finally { root.deleteRecursively() }
    }
    @Test fun resumesFromPartialFileWithRangeOffset() {
        val root = root()
        try {
            root.resolve("models").mkdirs(); root.resolve("models/ggml-base.bin.download").writeBytes(body.copyOf(4321))
            val source = FakeSource(body)
            val file = provisioner(source).ensure(root, {}, { false })
            assertEquals(listOf(4321L), source.requests)
            assertArrayEquals(body, file.readBytes())
        } finally { root.deleteRecursively() }
    }
    @Test fun serverIgnoringRangeRestartsFromZero() {
        val root = root()
        try {
            root.resolve("models").mkdirs(); root.resolve("models/ggml-base.bin.download").writeBytes(body.copyOf(4321))
            val source = FakeSource(body, ignoreRange = true)
            val file = provisioner(source).ensure(root, {}, { false })
            assertEquals(listOf(4321L), source.requests)
            assertArrayEquals(body, file.readBytes())
        } finally { root.deleteRecursively() }
    }
    @Test fun hashMismatchDeletesPartialAndPublishesNothing() {
        val root = root()
        try {
            assertThrows(IOException::class.java) { provisioner(FakeSource(body), hash = "0".repeat(40)).ensure(root, {}, { false }) }
            assertFalse(root.resolve("models/ggml-base.bin").exists())
            assertFalse(root.resolve("models/ggml-base.bin.download").exists())
        } finally { root.deleteRecursively() }
    }
    @Test fun droppedConnectionKeepsPartialForTheNextAttempt() {
        val root = root()
        try {
            assertThrows(IOException::class.java) { provisioner(FakeSource(body, cutAt = 6000)).ensure(root, {}, { false }) }
            assertEquals(6000L, root.resolve("models/ggml-base.bin.download").length())
            assertFalse(root.resolve("models/ggml-base.bin").exists())
            val source = FakeSource(body)
            assertArrayEquals(body, provisioner(source).ensure(root, {}, { false }).readBytes())
            assertEquals(listOf(6000L), source.requests)
        } finally { root.deleteRecursively() }
    }
    @Test fun cancellationStopsDownloadAndKeepsPartial() {
        val root = root()
        try {
            var checks = 0
            assertThrows(CancellationException::class.java) {
                provisioner(FakeSource(body)).ensure(root, {}, { ++checks > 3 })
            }
            assertFalse(root.resolve("models/ggml-base.bin").exists())
            assertTrue(root.resolve("models/ggml-base.bin.download").length() in 1 until body.size)
        } finally { root.deleteRecursively() }
    }
    @Test fun contentRangeTotalIsParsed() {
        assertEquals(147951465L, HttpModelSource.totalFromContentRange("bytes 100-147951464/147951465"))
        assertNull(HttpModelSource.totalFromContentRange("bytes 100-200/*"))
        assertNull(HttpModelSource.totalFromContentRange(null))
    }

    @Test fun workerDownloadsMissingModelBeforeLoadingWhisper() {
        val root = root()
        val loaded = CountDownLatch(1); var model: String? = null
        val worker = WhisperAsrWorker(root, null, provisioner(FakeSource(body))) { file ->
            model = file.name; loaded.countDown()
            object : FeatureRecognizer {
                override fun transcribe(mel: FloatArray, realFrames: Int) = "hola"
                override fun close() {}
            }
        }
        try {
            assertTrue(loaded.await(4, TimeUnit.SECONDS))
            assertEquals("ggml-base.bin", model)
            await { WhisperAsrWorker.status.message.contains("Whisper listo") }
        } finally { worker.close(); root.deleteRecursively() }
    }
    @Test fun workerReportsMissingInternetAndKeepsRetryingUntilClosed() {
        val root = root()
        val attempts = CountDownLatch(1)
        val failing = ModelSource { _, _ -> attempts.countDown(); throw IOException("offline") }
        val worker = WhisperAsrWorker(root, null, provisioner(failing)) { error("model must not load") }
        try {
            assertTrue(attempts.await(4, TimeUnit.SECONDS))
            await { WhisperAsrWorker.status.message.contains("Sin modelo de voz: conéctate a internet; reintentando") }
        } finally { worker.close() }
        await { WhisperAsrWorker.status.message.contains("Whisper detenido") }
        root.deleteRecursively()
    }
    private fun await(predicate: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
        while (!predicate() && System.nanoTime() < end) Thread.sleep(10)
        assertTrue("Worker condition deadline: ${WhisperAsrWorker.status}", predicate())
    }
}
