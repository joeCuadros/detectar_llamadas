package com.app.dectectarllamadas

import org.junit.Assert.*
import org.junit.Test

/** Synthetic-only pinned firmware/Python IMA vectors; no call audio. */
class VadGoldenTest {
    private fun hex(s:String)=s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    @Test fun officialCrossLanguageSyntheticVectors() {
        run { // silence
            val decoded=VadTransport.decode(hex("56414431580000000700000000000000401f09000800010100000100e5d996170000000000000000"))
            assertNotNull(decoded)
            assertArrayEquals(shortArrayOf(0,0,0,0,0,0,0,0,0),decoded!!.samples)
        }
        run { // ramp
            val decoded=VadTransport.decode(hex("56414431580000000700000000000000401f090008000101000001004eb98b9350fb000077777705"))
            assertNotNull(decoded)
            assertArrayEquals(shortArrayOf(-1200,-1189,-1159,-1096,-960,-667,-36,959,1091),decoded!!.samples)
        }
        run { // saturation
            val decoded=VadTransport.decode(hex("56414431580000000700000000000000401f04000600010100000100b5dd87ddff7f58007f0f"))
            assertNotNull(decoded)
            assertArrayEquals(shortArrayOf(32767,-28669,32767,-28669),decoded!!.samples)
        }
        run { // stepindex
            val decoded=VadTransport.decode(hex("56414431580000000700000000000000401f0400060001010000010074c5c3f364002800d106"))
            assertNotNull(decoded)
            assertArrayEquals(shortArrayOf(100,226,-195,534),decoded!!.samples)
        }
        run { // nibbleodd
            val decoded=VadTransport.decode(hex("56414431580000000700000000000000401f02000500010100000100f8ee78dbe80300000f"))
            assertNotNull(decoded)
            assertArrayEquals(shortArrayOf(1000,989),decoded!!.samples)
        }
    }
}
