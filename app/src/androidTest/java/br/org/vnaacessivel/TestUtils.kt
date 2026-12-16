package br.org.vnaacessivel

import android.app.Activity
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import br.org.vnaacessivel.data.SettingsStore
import br.org.vnaacessivel.domain.AppSettings
import java.util.concurrent.atomic.AtomicReference

fun app(): VnaApplication = ApplicationProvider.getApplicationContext()

fun resetAppState() {
    val application = app()
    application.controller.disconnect()
    application.controller.measurement = null
    application.controller.markers = mutableListOf()
    application.controller.settings.decimalPlaces = 3
    application.controller.settings.z0 = 50.0
    application.controller.settings.announceLevel = "normal"
    application.clearHistory()
    SettingsStore.save(
        ApplicationProvider.getApplicationContext(),
        AppSettings(decimalPlaces = 3, z0 = 50.0, announceLevel = "normal"),
    )
}

fun waitUntil(timeoutMs: Long = 10000, condition: () -> Boolean): Boolean {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000
    while (System.nanoTime() < deadline) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        if (condition()) return true
        Thread.sleep(100)
    }
    return condition()
}

fun <T : Activity> textOf(scenario: androidx.test.core.app.ActivityScenario<T>, viewId: Int): String {
    val holder = AtomicReference("")
    scenario.onActivity { activity ->
        holder.set(activity.findViewById<TextView>(viewId).text.toString())
    }
    return holder.get()
}
