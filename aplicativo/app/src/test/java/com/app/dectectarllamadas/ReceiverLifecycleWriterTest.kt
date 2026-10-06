package com.app.dectectarllamadas

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ReceiverLifecycleWriterTest {
    @Test fun privateMetadataFlushesAndKeepsMonotonicAndWallTime() {
        val root=Files.createTempDirectory("receiver-metadata").toFile()
        try {
            val w=ReceiverLifecycleWriter(root)
            w.offer(ReceiverLifecycleRecord("socket_error",12,1,2,"IOException",wallTimeMs=1234))
            w.close();assertTrue(w.awaitClosed(4000))
            val text=root.listFiles()!!.single().readText()
            assertTrue(text.contains("\"monotonic_ms\":12"))
            assertTrue(text.contains("\"wall_time_ms\":1234"))
            assertTrue(text.contains("\"reason\":\"IOException\""))
            assertEquals(0L,w.errors)
        } finally { root.deleteRecursively() }
    }
    @Test fun boundedQueueNeverWaitsForDiskAndPreservesAcceptedRecords() {
        val root=Files.createTempDirectory("receiver-metadata-queue").toFile()
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val w=ReceiverLifecycleWriter(root,capacity=2,writerFactory={ f ->
            entered.countDown();check(release.await(4,TimeUnit.SECONDS));f.bufferedWriter()
        })
        try {
            assertTrue(entered.await(4,TimeUnit.SECONDS))
            repeat(4) { w.offer(ReceiverLifecycleRecord("event",it.toLong(),1,1)) }
            assertEquals(2L,w.drops)
            w.close();release.countDown();assertTrue(w.awaitClosed(4000))
            assertEquals(2,root.listFiles()!!.single().readLines().size)
        } finally { release.countDown();w.close();root.deleteRecursively() }
    }
    @Test fun directoryQuotaPreservesExistingFilesAndReportsFailure() {
        val root=Files.createTempDirectory("receiver-metadata-quota").toFile()
        try {
            val old=root.resolve("RECEIVER_LIFECYCLE_old.jsonl");old.writeText("preserved")
            val w=ReceiverLifecycleWriter(root,maxFiles=1)
            w.close();assertTrue(w.awaitClosed(4000))
            assertEquals(1L,w.errors);assertEquals("preserved",old.readText())
            assertEquals(1,root.listFiles()!!.size)
        } finally { root.deleteRecursively() }
    }
    @Test fun diskFailureIsContainedAndCapIsExplicit() {
        val root=Files.createTempDirectory("receiver-metadata-failure").toFile()
        try {
            val failed=ReceiverLifecycleWriter(root,writerFactory={ throw java.io.IOException("synthetic") })
            failed.close();assertTrue(failed.awaitClosed(4000));assertEquals(1L,failed.errors)
            val capped=ReceiverLifecycleWriter(root,maxBytes=1)
            capped.offer(ReceiverLifecycleRecord("event",1,1,1))
            capped.close();assertTrue(capped.awaitClosed(4000));assertEquals(1L,capped.drops)
        } finally { root.deleteRecursively() }
    }
}
