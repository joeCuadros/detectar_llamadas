package com.app.dectectarllamadas

/** Pure SPP liveness deadlines: any valid wire (data or heartbeat) keeps the channel alive. */
internal class ReceiverDeadlines(start: Long) {
    private var lastWire = start
    private var warned = false
    fun received(now: Long) { lastWire = now; warned = false }
    fun connectionWarning(now: Long): Boolean {
        if (now - lastWire < 5000 || warned) return false
        warned = true; return true
    }
    fun connectionExpired(now: Long) = now - lastWire >= 12000

    companion object {
        /** Longer than the ESP32 feature buffer (~3.2 s), so congestion stalls are absorbed, not split. */
        const val MEL_PAUSE_MS = 6000L
        fun melPaused(lastMel: Long?, now: Long) = lastMel != null && now - lastMel >= MEL_PAUSE_MS
    }
}

/** Counts raw RFCOMM bytes consumed: local firmware writes are not peer delivery. */
internal class ReceiverTelemetry {
    var rawBytes = 0L; private set
    fun read(count: Int) { require(count >= 0); rawBytes += count }
}

internal object BluetoothAccess {
    fun requiredPermission(api: Int) = if (api >= 31) "android.permission.BLUETOOTH_CONNECT" else "android.permission.BLUETOOTH"
    /** No name guessing when several paired ESP32 devices are present. */
    fun selectAddress(candidates: List<String>, selected: String?): String? =
        selected?.takeIf { it in candidates } ?: candidates.singleOrNull()
}

/** Old workers may clean up only their own generation. */
internal class ReceiverOwnership {
    private var generation = 0L
    @Synchronized fun start(): Long { generation++; return generation }
    @Synchronized fun owns(token: Long) = token == generation
    @Synchronized fun invalidate() { generation++ }
}
