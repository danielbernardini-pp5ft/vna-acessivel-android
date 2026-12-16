package br.org.vnaacessivel.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class CalibrationSlotRecord(
    val slot: Int,
    val name: String,
    val startHz: Long,
    val stopHz: Long,
    val points: Int,
    val savedAt: String,
)

/** Codificação JSON pura do registro local de calibrações por slot. */
object CalibrationSlotCodec {

    fun encode(records: List<CalibrationSlotRecord>): String {
        val array = JSONArray()
        for (record in records.sortedBy { it.slot }) {
            array.put(
                JSONObject()
                    .put("slot", record.slot)
                    .put("name", record.name)
                    .put("startHz", record.startHz)
                    .put("stopHz", record.stopHz)
                    .put("points", record.points)
                    .put("savedAt", record.savedAt)
            )
        }
        return array.toString()
    }

    fun decode(text: String?): List<CalibrationSlotRecord> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(text)
            val records = mutableListOf<CalibrationSlotRecord>()
            for (index in 0 until array.length()) {
                val obj = array.optJSONObject(index) ?: continue
                val slot = obj.optInt("slot", -1)
                if (slot !in 0..4) continue
                val name = obj.optString("name").trim()
                val startHz = obj.optLong("startHz", -1L)
                val stopHz = obj.optLong("stopHz", -1L)
                val points = obj.optInt("points", -1)
                val savedAt = obj.optString("savedAt").trim()
                if (name.isEmpty() || startHz <= 0L || stopHz <= startHz ||
                    points < 2 || savedAt.isEmpty()
                ) {
                    continue
                }
                records.add(CalibrationSlotRecord(slot, name, startHz, stopHz, points, savedAt))
            }
            records.sortedBy { it.slot }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun formatSavedAt(savedAt: String): String = try {
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.systemDefault())
            .format(Instant.parse(savedAt))
    } catch (_: Exception) {
        savedAt
    }
}
