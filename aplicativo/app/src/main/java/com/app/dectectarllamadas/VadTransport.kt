package com.app.dectectarllamadas

import java.util.zip.CRC32

internal data class VadKey(val boot: Long, val session: Long)
internal data class VadPacket(val key: VadKey, val offset: Long, val samples: ShortArray, val flags: Int) {
    val endSession get() = flags == 1
    val heartbeat get() = flags == 2
}

/** Independent IMA blocks; CRC is verified before any samples reach a worker. */
internal object VadTransport {
    private val steps = intArrayOf(7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767)
    private val changes = intArrayOf(-1,-1,-1,-1,2,4,6,8)
    fun validHeader(a: ByteArray): Boolean {
        if(a.size<32 || !a.copyOfRange(0,4).contentEquals(byteArrayOf(86,65,68,49))) return false
        val count=MelTransport.u16(a,18);val length=MelTransport.u16(a,20);val flags=MelTransport.u16(a,24)
        return MelTransport.u16(a,16)==8000 && a[22]==1.toByte() && a[23]==1.toByte() && MelTransport.u16(a,26)==1 &&
            if(flags==1 || flags==2) count==0 && length==0
            else flags==0 && count in 1..240 && length==4+count/2
    }
    fun validCrc(a: ByteArray): Boolean {
        if(!validHeader(a) || a.size!=32+MelTransport.u16(a,20)) return false
        return CRC32().apply { update(a,0,28);update(a,32,a.size-32) }.value==MelTransport.u32(a,28)
    }
    fun decode(a: ByteArray): VadPacket? {
        if(!validCrc(a)) return null
        val count=MelTransport.u16(a,18);val samples=ShortArray(count)
        if(MelTransport.u32(a,12)+count>0xffffffffL)return null
        if(count>0) {
            var predictor=MelTransport.u16(a,32).toShort().toInt()
            var index=a[34].toInt() and 255
            if(index>88 || a[35]!=0.toByte())return null
            if(count%2==0 && (a.last().toInt() and 240)!=0)return null
            samples[0]=predictor.toShort()
            for(i in 1 until count) {
                val code=(a[36+(i-1)/2].toInt() ushr (4*((i-1)%2))) and 15
                val step=steps[index]
                var diff=step shr 3
                if(code and 4 !=0)diff+=step
                if(code and 2 !=0)diff+=step shr 1
                if(code and 1 !=0)diff+=step shr 2
                predictor=(predictor+if(code and 8 !=0)-diff else diff).coerceIn(-32768,32767)
                index=(index+changes[code and 7]).coerceIn(0,88)
                samples[i]=predictor.toShort()
            }
        }
        return VadPacket(VadKey(MelTransport.u32(a,4),MelTransport.u32(a,8)),MelTransport.u32(a,12),samples,MelTransport.u16(a,24))
    }
}
