package br.org.vnaacessivel.data

import android.content.Context
import br.org.vnaacessivel.domain.AppSettings

object SettingsStore {
    private const val PREFS = "vna_acessivel_settings"

    fun load(context: Context): AppSettings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val decimalPlaces = prefs.getInt("decimal_places", 3).coerceIn(0, 9)
        var z0 = try {
            prefs.getString("z0", "50")?.replace(",", ".")?.toDoubleOrNull() ?: 50.0
        } catch (_: Exception) {
            50.0
        }
        if (!z0.isFinite() || z0 <= 0) z0 = 50.0
        val announce = prefs.getString("announce_level", "normal") ?: "normal"
        val level = if (announce in listOf("normal", "curto", "nenhum")) announce else "normal"
        val sendDiagnostics = prefs.getBoolean("send_diagnostics", true)
        return AppSettings(
            decimalPlaces = decimalPlaces,
            z0 = z0,
            announceLevel = level,
            sendDiagnostics = sendDiagnostics,
        )
    }

    fun save(context: Context, settings: AppSettings) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("decimal_places", settings.decimalPlaces.coerceIn(0, 9))
            .putString("z0", settings.z0.toString())
            .putString("announce_level", settings.announceLevel)
            .putBoolean("send_diagnostics", settings.sendDiagnostics)
            .apply()
    }
}
