package br.org.vnaacessivel

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Spinner
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.accessibility.AccessibilityChecks
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import br.org.vnaacessivel.ui.CalibrationActivity
import br.org.vnaacessivel.ui.ConnectionActivity
import br.org.vnaacessivel.ui.HistoryActivity
import br.org.vnaacessivel.ui.MarkersActivity
import br.org.vnaacessivel.ui.MeasurementsActivity
import br.org.vnaacessivel.ui.SettingsActivity
import br.org.vnaacessivel.ui.SweepActivity
import br.org.vnaacessivel.ui.ToolsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccessibilityAuditTest {

    @Before
    fun setUp() {
        resetAppState()
    }

    private fun auditActivity(activity: Activity, screen: String) {
        val density = activity.resources.displayMetrics.density
        val views = mutableListOf<View>()
        fun visit(view: View) {
            views.add(view)
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) visit(view.getChildAt(index))
            }
        }
        visit(activity.window.decorView)

        val labelForIds = views.filterIsInstance<TextView>()
            .filter { it.labelFor != View.NO_ID }
            .map { it.labelFor }
            .toSet()

        for (view in views) {
            if (!view.isShown) continue
            val description = "${screen}: ${view.javaClass.simpleName}"
            when {
                view is EditText -> {
                    val hasLabel = labelForIds.contains(view.id) || !view.hint.isNullOrEmpty()
                    assertTrue("$description sem rótulo associado", hasLabel)
                    assertTrue(
                        "$description com altura menor que 48 dp",
                        view.height / density >= 47f,
                    )
                }
                view is Spinner -> {
                    assertTrue(
                        "$description sem rótulo associado",
                        labelForIds.contains(view.id),
                    )
                    assertTrue(
                        "$description com altura menor que 48 dp",
                        view.height / density >= 47f,
                    )
                }
                view is CheckBox -> {
                    assertTrue("$description sem texto", !view.text.isNullOrEmpty())
                }
                view is ImageButton -> {
                    assertTrue(
                        "$description sem descrição acessível",
                        !view.contentDescription.isNullOrEmpty(),
                    )
                    assertTrue(
                        "$description com alvo de toque pequeno",
                        view.height / density >= 47f && view.width / density >= 47f,
                    )
                }
                view is Button -> {
                    val name = view.text?.toString().orEmpty()
                    assertTrue(
                        "$description sem rótulo acessível",
                        name.isNotEmpty() || !view.contentDescription.isNullOrEmpty(),
                    )
                    assertTrue(
                        "$description com alvo de toque pequeno",
                        view.height / density >= 47f && view.width / density >= 47f,
                    )
                }
                view is TextView && view.isClickable -> {
                    assertTrue("$description clicável sem texto", !view.text.isNullOrEmpty())
                    assertTrue(
                        "$description clicável com alvo pequeno",
                        view.height / density >= 47f,
                    )
                }
            }
        }

        val hasBack = views.any {
            it is ImageButton && it.contentDescription?.toString() == "Voltar"
        }
        assertTrue("$screen sem botão Voltar acessível", hasBack)
    }

    private fun <T : Activity> auditScreen(clazz: Class<T>, screen: String) {
        ActivityScenario.launch(clazz).use { scenario ->
            scenario.onActivity { activity -> auditActivity(activity, screen) }
        }
    }

    @Test
    fun allScreensHaveAccessibleLabelsAndTouchTargets() {
        auditScreen(MainActivity::class.java, "Principal")
        auditScreen(ConnectionActivity::class.java, "Conexão")
        auditScreen(SweepActivity::class.java, "Varredura")
        auditScreen(CalibrationActivity::class.java, "Calibração")
        auditScreen(MeasurementsActivity::class.java, "Medições")
        auditScreen(MarkersActivity::class.java, "Marcadores")
        auditScreen(HistoryActivity::class.java, "Histórico")
        auditScreen(ToolsActivity::class.java, "Ferramentas")
        auditScreen(SettingsActivity::class.java, "Configurações")
    }

    @Test
    fun statusViewsAreLiveRegions() {
        fun assertLive(clazz: Class<out Activity>, ids: List<Int>, screen: String) {
            ActivityScenario.launch(clazz).use { scenario ->
                scenario.onActivity { activity ->
                    for (id in ids) {
                        val view = activity.findViewById<View>(id)
                        assertEquals(
                            "$screen: id $id sem região de anúncio",
                            View.ACCESSIBILITY_LIVE_REGION_POLITE,
                            view.accessibilityLiveRegion,
                        )
                    }
                }
            }
        }
        assertLive(ConnectionActivity::class.java, listOf(R.id.statusText), "Conexão")
        assertLive(SweepActivity::class.java, listOf(R.id.statusText, R.id.resultText), "Varredura")
        assertLive(
            CalibrationActivity::class.java,
            listOf(R.id.calStatusText, R.id.logText),
            "Calibração",
        )
        assertLive(
            MeasurementsActivity::class.java,
            listOf(R.id.analysisText, R.id.detailText),
            "Medições",
        )
        assertLive(MarkersActivity::class.java, listOf(R.id.detailText), "Marcadores")
        assertLive(ToolsActivity::class.java, listOf(R.id.statusText), "Ferramentas")
        assertLive(SettingsActivity::class.java, listOf(R.id.statusText), "Configurações")
    }

    @Test
    fun espressoAccessibilityChecksPassOnMainScreens() {
        AccessibilityChecks.enable().setRunChecksFromRootView(true)
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                onView(withId(R.id.button_connection)).perform(click())
                Espresso.pressBack()
                onView(withId(R.id.button_sweep)).perform(click())
                Espresso.pressBack()
                onView(withId(R.id.button_settings)).perform(click())
                Espresso.pressBack()
            }
        } finally {
            AccessibilityChecks.disable()
        }
    }
}
