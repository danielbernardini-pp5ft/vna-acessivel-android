package br.org.vnaacessivel.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import br.org.vnaacessivel.R

class HistoryActivity : AppCompatActivity() {

    private lateinit var historyText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        setupToolbar("Histórico")

        historyText = findViewById(R.id.historyText)
        findViewById<Button>(R.id.buttonCopyHistory).setOnClickListener {
            val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("Histórico", historyText.text.toString()))
            vnaApp().addHistory("Histórico copiado para a área de transferência.", "info")
            historyText.announce("Histórico copiado.")
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        historyText.text = vnaApp().history.joinToString("\n") {
            "[${it.timestamp}] ${it.category.uppercase()}: ${it.message}"
        }
    }
}
