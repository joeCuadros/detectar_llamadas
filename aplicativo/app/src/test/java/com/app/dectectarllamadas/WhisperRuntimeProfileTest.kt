package com.app.dectectarllamadas

import com.app.dectectarllamadas.asr.WhisperModels
import com.app.dectectarllamadas.asr.WhisperRuntimeProfile
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class WhisperRuntimeProfileTest {
    @Test fun absentConfigurationKeepsFourThreadsAndLegacyModelSelection() {
        val root = Files.createTempDirectory("asr-profile-default").toFile()
        try {
            val profile = WhisperRuntimeProfile.load(root)
            assertEquals(4,profile.requestedThreads)
            assertFalse(profile.requireBase)
            assertEquals(4,profile.forHardware(8).effectiveThreads)
        } finally { root.deleteRecursively() }
    }
    @Test fun explicitEightRequiresOriginalBaseAndRecordsHardwareCap() {
        val profile = WhisperRuntimeProfile.parse("profile=base-cpu-8\n")
        assertTrue(profile.requireBase)
        assertEquals(8,profile.requestedThreads)
        assertEquals(8,profile.forHardware(8).effectiveThreads)
        assertEquals(4,profile.forHardware(4).effectiveThreads)
        assertEquals(1,profile.forHardware(1).effectiveThreads)
        assertEquals(8,profile.forHardware(16).effectiveThreads)
    }
    @Test fun explicitFourDoesNotAcquireExtraThreads() {
        assertEquals(4,WhisperRuntimeProfile.parse("# local profile\nprofile=base-cpu-4").forHardware(8).effectiveThreads)
    }
    @Test fun unsupportedDuplicateAndMalformedPropertiesFailClearly() {
        for (text in listOf("", "profile=base-cpu-6", "threads=8", "profile=base-cpu-8\nbeam=3",
            "profile=base-cpu-8\nprofile=base-cpu-8", "# only comment", "profile=base-cpu-8\u0000", "é")) {
            try { WhisperRuntimeProfile.parse(text); fail("Invalid profile accepted") }
            catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun oversizedConfigurationIsRejected() {
        val root = Files.createTempDirectory("asr-profile-cap").toFile()
        try {
            root.resolve("asr-runtime.properties").writeText("x".repeat(513))
            try { WhisperRuntimeProfile.load(root); fail("Oversized profile accepted") }
            catch (_: IllegalArgumentException) { }
        } finally { root.deleteRecursively() }
    }
    @Test fun explicitBaseDoesNotSilentlyFallBackToTiny() {
        val root = Files.createTempDirectory("asr-profile-model").toFile()
        try {
            root.resolve("models").mkdirs()
            root.resolve("models/ggml-tiny.bin").writeBytes(byteArrayOf(1))
            assertEquals("tiny",WhisperModels.select(root).name)
            try { WhisperModels.select(root,true); fail("Explicit base silently fell back") }
            catch (_: IllegalStateException) { }
            root.resolve("models/ggml-base.bin").writeBytes(byteArrayOf(2))
            assertEquals("base",WhisperModels.select(root,true).name)
        } finally { root.deleteRecursively() }
    }
    @Test fun invalidHardwareCapacityFailsRatherThanMislabeling() {
        try { WhisperRuntimeProfile.parse("profile=base-cpu-8").forHardware(0); fail("Invalid capacity accepted") }
        catch (_: IllegalArgumentException) { }
    }
}
