package com.app.dectectarllamadas.history

import com.app.dectectarllamadas.call.CallDirection
import org.json.JSONArray
import org.json.JSONObject

/** JSON form of the call history. Unknown or malformed entries are skipped, never fatal. */
internal object CallRecordCodec {
    private const val VERSION = 1

    fun encode(records: List<CallRecord>): String {
        val calls = JSONArray()
        records.forEach { calls.put(encode(it)) }
        return JSONObject().put("version", VERSION).put("calls", calls).toString()
    }

    fun decode(text: String): List<CallRecord> {
        val calls = JSONObject(text).optJSONArray("calls") ?: return emptyList()
        return (0 until calls.length()).mapNotNull { i -> runCatching { decode(calls.getJSONObject(i)) }.getOrNull() }
    }

    private fun encode(r: CallRecord): JSONObject = JSONObject()
        .put("id", r.id)
        .putOpt("boot", r.boot)
        .putOpt("session", r.session)
        .put("startedAt", r.startedAt)
        .putOpt("endedAt", r.endedAt)
        .putOpt("caller", r.callerNumber)
        .putOpt("direction", r.direction?.name)
        .put("lights", JSONArray().apply {
            r.lightChanges.forEach { c ->
                put(JSONObject().put("at", c.atMillis).put("light", c.light.name).put("patterns", JSONArray(c.patterns)))
            }
        })
        .put("alerts", JSONArray().apply {
            r.alerts.forEach { a ->
                put(JSONObject().put("name", a.recipientName).put("phone", a.phoneDigits).put("level", a.level.name)
                    .put("at", a.atMillis).put("outcome", a.outcome.name).putOpt("error", a.error))
            }
        })
        .putOpt("alertSkipped", r.alertSkipped)
        .putOpt("transcript", r.transcriptFile)
        .put("incomplete", r.coverageIncomplete)
        .put("finalized", r.finalized)
        .put("imported", r.imported)

    private fun decode(o: JSONObject): CallRecord = CallRecord(
        id = o.getString("id"),
        boot = o.optLongOrNull("boot"),
        session = o.optLongOrNull("session"),
        startedAt = o.getLong("startedAt"),
        endedAt = o.optLongOrNull("endedAt"),
        callerNumber = o.optStringOrNull("caller"),
        direction = o.optStringOrNull("direction")?.let { d -> CallDirection.entries.firstOrNull { it.name == d } },
        lightChanges = o.optJSONArray("lights").objects().map { c ->
            LightChange(c.getLong("at"), light(c.optString("light")), c.optJSONArray("patterns").strings())
        },
        alerts = o.optJSONArray("alerts").objects().map { a ->
            AlertAttempt(a.getString("name"), a.optString("phone"), light(a.optString("level")), a.getLong("at"),
                AlertOutcome.entries.firstOrNull { it.name == a.optString("outcome") } ?: AlertOutcome.FAILED,
                a.optStringOrNull("error"))
        },
        alertSkipped = o.optStringOrNull("alertSkipped"),
        transcriptFile = o.optStringOrNull("transcript"),
        coverageIncomplete = o.optBoolean("incomplete"),
        finalized = o.optBoolean("finalized"),
        imported = o.optBoolean("imported"),
    )

    private fun light(name: String) = HistoryLight.entries.firstOrNull { it.name == name } ?: HistoryLight.UNKNOWN
    private fun JSONObject.optLongOrNull(key: String): Long? = if (has(key) && !isNull(key)) getLong(key) else null
    private fun JSONObject.optStringOrNull(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null
    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotEmpty) }
}
