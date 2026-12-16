package br.org.vnaacessivel

import android.widget.Button
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainNavigationTest {

    private val areas = listOf(
        R.id.button_connection to "Conexão",
        R.id.button_sweep to "Varredura",
        R.id.button_calibration to "Calibração",
        R.id.button_measurements to "Medições",
        R.id.button_markers to "Marcadores",
        R.id.button_history to "Histórico",
        R.id.button_tools to "Ferramentas",
        R.id.button_settings to "Configurações",
    )

    @Before
    fun setUp() {
        resetAppState()
    }

    @Test
    fun mainScreenHasAllEightAccessibleAreas() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val density = activity.resources.displayMetrics.density
                for ((id, title) in areas) {
                    val button = activity.findViewById<Button>(id)
                    assertEquals(title, button.text.toString())
                    assertTrue(
                        "Botão $title não deve ter descrição que repita o texto",
                        button.contentDescription.isNullOrEmpty(),
                    )
                    assertTrue("Botão $title oculto", button.isShown)
                    assertTrue(
                        "Botão $title com alvo pequeno",
                        button.height / density >= 48f,
                    )
                }
            }
        }
    }

    @Test
    fun eachAreaOpensWithTitleAndBackReturns() {
        for ((buttonId, title) in areas) {
            ActivityScenario.launch(MainActivity::class.java).use {
                onView(withId(buttonId)).perform(click())
                onView(withText(title)).check(matches(isDisplayed()))
                Espresso.pressBack()
                onView(withId(R.id.button_connection)).check(matches(isDisplayed()))
            }
        }
    }
}
