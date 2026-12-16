package br.org.vnaacessivel.data

import android.content.Context

/** Guarda localmente os metadados das calibrações salvas nos slots do NanoVNA. */
object CalibrationSlotStore {
    private const val PREFS = "vna_calibration_slots"
    private const val KEY_RECORDS = "records_json"

    fun load(context: Context): List<CalibrationSlotRecord> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return CalibrationSlotCodec.decode(prefs.getString(KEY_RECORDS, ""))
    }

    fun record(context: Context, record: CalibrationSlotRecord) {
        val updated = (load(context).filterNot { it.slot == record.slot } + record)
            .sortedBy { it.slot }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_RECORDS, CalibrationSlotCodec.encode(updated))
            .apply()
    }
}
