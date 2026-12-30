package br.org.vnaacessivel.ui

import android.content.Context
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R
import br.org.vnaacessivel.VnaApplication
import com.google.android.material.appbar.MaterialToolbar

fun AppCompatActivity.setupToolbar(title: String) {
    val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
    toolbar.title = title
    toolbar.setNavigationIcon(R.drawable.ic_arrow_back)
    toolbar.setNavigationContentDescription(R.string.back)
    toolbar.setNavigationOnClickListener { finish() }
}

fun Context.vnaApp(): VnaApplication = applicationContext as VnaApplication

fun AppCompatActivity.showErrorDialog(message: String, report: Boolean = true) {
    if (report) {
        // Todo erro mostrado ao usuário é enviado automaticamente ao GitHub,
        // sem precisar abrir a tela de diagnóstico.
        try {
            val text = message.lowercase()
            val category = when {
                "usb" in text || "nanovna encontrado" in text -> "usb_connect"
                "atualiza" in text -> "update_error"
                "calibra" in text || " open" in text || " short" in text || " load" in text || " thru" in text || "isoln" in text -> "calibration_error"
                "varredura" in text -> "scan_error"
                "cartão sd" in text || "arquivo" in text -> "export_error"
                else -> "app_error"
            }
            vnaApp().controller.reportError(category, javaClass.simpleName, message)
        } catch (_: Exception) {
        }
    }
    AlertDialog.Builder(this)
        .setTitle("Erro")
        .setMessage(message)
        .setPositiveButton("OK", null)
        .show()
}

fun AppCompatActivity.showInfoDialog(title: String, message: String) {
    AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton("OK", null)
        .show()
}

fun AppCompatActivity.runBackground(block: () -> Unit) {
    Thread(block, "vna-worker").start()
}

fun View.announce(text: String) {
    announceForAccessibility(text)
}

/** Converte texto em MHz para Hz aceitando vírgula ou ponto. */
fun parseMhz(text: String, label: String): Long {
    val cleaned = text.trim().replace(",", ".")
    if (cleaned.isEmpty()) {
        throw IllegalArgumentException("Informe $label em MHz.")
    }
    val value = cleaned.toDoubleOrNull()
        ?: throw IllegalArgumentException("Valor inválido para $label em MHz.")
    if (!value.isFinite() || value <= 0) {
        throw IllegalArgumentException("Valor inválido para $label em MHz.")
    }
    return kotlin.math.round(value * 1_000_000.0).toLong()
}

fun formatMhzValue(hz: Long): String =
    if (hz % 1_000_000L == 0L) (hz / 1_000_000L).toString()
    else String.format(java.util.Locale.US, "%.6f", hz / 1_000_000.0)
