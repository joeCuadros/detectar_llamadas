package com.app.dectectarllamadas.asr

/** Per-call user hint for long Bluetooth feature cuts (e.g. WhatsApp over 2.4 GHz Wi-Fi
 * stalling SPP). Sums real missing source spans from [MelEvent.Incomplete]; zero-length
 * pause boundaries and unknown ranges do not count. Not thread-safe: receiver loop only. */
internal class BluetoothGapAdvisor(private val thresholdSamples: Long = THRESHOLD_SAMPLES) {
    private var missing = 0L
    var active = false; private set

    /** Returns true only when the hint becomes active. */
    fun onEvent(event: MelEvent): Boolean {
        when (event) {
            is MelEvent.Started -> { missing = 0; active = false }
            is MelEvent.Incomplete -> {
                val start = event.offset ?: return false
                val end = event.endOffset ?: return false
                if (end <= start) return false
                missing += end-start
                if (!active && missing > thresholdSamples) { active = true; return true }
            }
            else -> Unit
        }
        return false
    }

    fun decorate(status: String): String = if (active) "$HINT · $status" else status

    companion object {
        internal const val THRESHOLD_SAMPLES = 16000L // 2 s at 8 kHz
        internal const val HINT = "Bluetooth se cortó durante la llamada. " +
            "Si usas WhatsApp con Wi-Fi, cambia a datos móviles o a Wi-Fi de 5 GHz."
    }
}
