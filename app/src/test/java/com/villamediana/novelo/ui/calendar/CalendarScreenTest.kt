package com.villamediana.novelo.ui.calendar

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.villamediana.novelo.NoveloApplication
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.Status
import com.villamediana.novelo.data.Step
import com.villamediana.novelo.mind.Steps
import com.villamediana.novelo.settings.ThemeMode
import com.villamediana.novelo.ui.Filter
import com.villamediana.novelo.ui.Nav
import com.villamediana.novelo.ui.Screen
import com.villamediana.novelo.ui.library.LibraryScreen
import com.villamediana.novelo.ui.theme.NoveloTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Hoje › the calendar: the month with marks on the days with tasks, a day's tasks below, ticking and adding there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarScreenTest {
    @get:Rule val compose = createComposeRule()
    private val graph get() = NoveloApplication.graph
    private val zone = ZoneId.systemDefault()
    private val now = System.currentTimeMillis()
    private val today = LocalDate.now(zone)
    /** A day of this month a few days from today (the grid of this month has it). */
    private val other = if (today.dayOfMonth <= 25) today.plusDays(3) else today.minusDays(3)

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/novelo-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun seed(): Map<String, Long> = runBlocking {
        val db = graph.db.entries()
        fun at(d: LocalDate, h: Int) = d.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
        mapOf(
            "ipva" to db.insert(Entry(kind = "task", title = "Pagar o IPVA", status = "todo", dueAt = at(today, 18), dueHasTime = true, createdAt = now, updatedAt = now)),
            "dentist" to db.insert(
                Entry(
                    kind = "task", title = "Dentista", status = "todo", dueAt = at(other, 14), dueHasTime = true, category = "Saúde",
                    steps = Steps.write(listOf(Step("levar o exame"), Step("confirmar o horário", true))), createdAt = now, updatedAt = now,
                ),
            ),
            "gift" to db.insert(Entry(kind = "task", title = "Presente da Ana", status = "todo", dueAt = other.atStartOfDay(zone).toInstant().toEpochMilli(), createdAt = now, updatedAt = now)),
            "late" to db.insert(Entry(kind = "task", title = "Renovar a CNH", status = "todo", dueAt = today.minusDays(2).atStartOfDay(zone).toInstant().toEpochMilli(), createdAt = now, updatedAt = now)),
            "loose" to db.insert(Entry(kind = "task", title = "Algum dia: pintar a sala", status = "todo", createdAt = now, updatedAt = now)),
        )
    }

    private val theme = mutableStateOf(ThemeMode.LIGHT)

    @Composable
    private fun Routes(nav: Nav) {
        NoveloTheme(theme.value) {
            when (val s = nav.top) {
                is Screen.Library -> LibraryScreen(nav, s)
                Screen.Calendar -> CalendarScreen(nav)
                else -> Unit
            }
        }
    }

    @Test
    fun fromHojeTheMonthShowsTheDaysWithTasksAndADayItsTasks() {
        val ids = seed()
        val nav = Nav().apply { go(Screen.Library(Filter.TODAY)) }
        compose.setContent { Routes(nav) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("open-calendar").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("open-calendar").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("calendar-month").fetchSemanticsNodes().isNotEmpty() }

        // Opens on today: its task below, no "Hoje" pill (already there).
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Pagar o IPVA").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("calendar-today").assertDoesNotExist()
        compose.onNodeWithText("Algum dia: pintar a sala").assertDoesNotExist()
        shot("100-calendar")

        // Another day: its tasks (the day's first, then by the hour), and the way back to today.
        compose.onNodeWithTag("day-$other").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Dentista").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Presente da Ana").assertExists()
        compose.onNodeWithTag("calendar-today").assertExists()
        shot("101-calendar-day")

        // Ticked there: done in the library (and still on its day, struck).
        compose.onNodeWithTag("calendar-item-1").onChildren().onFirst().performClick()
        compose.waitUntil(5_000) { runBlocking { graph.db.entries().get(ids.getValue("dentist"))!!.statusEnum == Status.DONE } }
        compose.onNodeWithText("Dentista").assertExists()

        // The dark theme too.
        theme.value = ThemeMode.DARK
        shot("102-calendar-dark")
        theme.value = ThemeMode.LIGHT

        // The next month slides in; "Hoje" brings it back.
        compose.onNodeWithTag("calendar-months").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        val next = YearMonth.from(today).plusMonths(1)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("day-${next.atDay(1)}").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("calendar-today").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Pagar o IPVA").fetchSemanticsNodes().isNotEmpty() }

        // A late one (its day went by) is on its day.
        compose.onNodeWithTag("day-${today.minusDays(2)}").let { if (YearMonth.from(today.minusDays(2)) == YearMonth.from(today)) it.performClick() }
        if (YearMonth.from(today.minusDays(2)) == YearMonth.from(today)) {
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Renovar a CNH").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test
    fun thePlusMakesATaskOnTheDayChosen() {
        seed()
        val nav = Nav().apply { go(Screen.Library(Filter.TODAY)); go(Screen.Calendar) }
        compose.setContent { Routes(nav) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("day-$other").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("day-$other").performClick()
        val before = runBlocking { graph.db.entries().all().size }
        compose.onNodeWithContentDescription("Nova tarefa").performClick()
        compose.waitUntil(5_000) { nav.top is Screen.Entry }
        val made = runBlocking { graph.db.entries().get((nav.top as Screen.Entry).id)!! }
        assertEquals(before + 1, runBlocking { graph.db.entries().all().size })
        assertEquals(other.atStartOfDay(zone).toInstant().toEpochMilli(), made.dueAt)
        assertTrue(!made.dueHasTime)
    }
}
