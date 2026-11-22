package com.villamediana.novelo.mind

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.NoveloDatabase
import com.villamediana.novelo.data.Step
import com.villamediana.novelo.remind.Repeat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

/** Hoje › "Vale adiantar" (1.82): what the model points to, read safely, and asked as little as it can be. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdviceTest {
    private lateinit var db: NoveloDatabase
    private val zone = ZoneId.of("America/Sao_Paulo")
    private var now = LocalDateTime.of(2026, 11, 22, 9, 0).atZone(zone).toInstant().toEpochMilli()
    private val prefs get() = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("advice-test", Context.MODE_PRIVATE)

    @Before fun open() { db = NoveloDatabase.inMemory(ApplicationProvider.getApplicationContext()); prefs.edit().clear().commit() }
    @After fun close() = db.close()

    private class Asked(var answer: String, val net: Boolean = false) : Thinker {
        val prompts = mutableListOf<Pair<String, String>>()
        override suspend fun seesImages() = false
        override suspend fun needsNet() = net
        override suspend fun answer(system: String, user: String, image: ByteArray?): String { prompts += system to user; return answer }
    }

    private fun advisor(t: Thinker, on: Boolean = true, online: Boolean = true) =
        Advisor(db, t, prefs, on = { on }, online = { online }, clock = { now }, zone = { zone }, lang = { "Português" })

    private fun trip(): Long = runBlocking {
        db.entries().insert(
            Entry(
                kind = "task", title = "Viagem pra Floripa", status = "todo", dueAt = now + 5 * DAY,
                steps = Steps.write(listOf(Step("reservar o hotel"), Step("comprar a passagem", done = true))), createdAt = now - DAY, updatedAt = now - DAY,
            ),
        )
    }

    @Test fun whatTheModelPointsToIsReadSafely() = runBlocking {
        val trip = trip()
        val open = db.entries().openTasks()
        val tips = Advisor.parse(
            """```json
{"tips":[{"id":"#$trip","step":"Reservar o hotel","why":"a viagem é em 5 dias e lota rápido"},{"id":999,"why":"não existe"},{"id":$trip,"step":"comprar a passagem","why":"já feita: vira a tarefa"},{"id":$trip,"why":""},{"id":$trip,"step":"outra coisa","why":"x"}]}
```""",
            open,
        )
        // Its own step (in its words), a step done or unknown points to the task; the same twice once; no reason, none.
        assertEquals(listOf(Tip(trip, "reservar o hotel", "a viagem é em 5 dias e lota rápido"), Tip(trip, null, "já feita: vira a tarefa")), tips)
        assertEquals(emptyList<Tip>(), Advisor.parse("nada", open))
    }

    @Test fun aLookADayAgainOnlyWhenTheTasksChangedAndNotTooSoon() = runBlocking {
        val trip = trip()
        val t = Asked("""{"tips":[{"id":$trip,"step":"reservar o hotel","why":"lota rápido"}]}""")
        val a = advisor(t)
        a.refresh()
        assertEquals(1, t.prompts.size)
        assertEquals(listOf("reservar o hotel"), a.tips.value.map { it.step })
        // What it sees: the language, the moment and the open tasks with their steps — not one that repeats.
        db.entries().insert(Entry(kind = "task", title = "Tomar água", status = "todo", repeat = Repeat.write(Repeat(Repeat.DAY, time = "09:00", times = listOf("09:00"))), remindAt = now + 3_600_000, createdAt = now, updatedAt = now))
        val (system, user) = t.prompts.single()
        assertTrue(system.contains("em Português"))
        // What changes least first, the moment last (the start of the prompt is reused by a server that caches it).
        assertTrue(user, user.startsWith("IDIOMA DO APP: Português\n\nTAREFAS ABERTAS FORA DO HOJE:\n#$trip tarefa[todo]"))
        assertTrue(user, user.endsWith("\nAGORA: domingo, 2026-11-22 09:00 (America/Sao_Paulo)\n"))
        assertTrue(user, user.contains("[ ] reservar o hotel") && !user.contains("Tomar água"))
        // The same tasks (the one that repeats doesn't count): not asked again.
        a.refresh()
        assertEquals(1, t.prompts.size)
        // Changed, but less than 3 hours after: not yet; after: asked again.
        db.entries().insert(Entry(kind = "task", title = "Renovar o passaporte", status = "todo", createdAt = now, updatedAt = now))
        now += 60 * 60_000L
        a.refresh()
        assertEquals(1, t.prompts.size)
        now += Advisor.MIN_GAP_MS
        a.refresh()
        assertEquals(2, t.prompts.size)
        // Never more than 3 a day.
        repeat(3) { i ->
            db.entries().insert(Entry(kind = "task", title = "Mais $i", status = "todo", createdAt = now, updatedAt = now))
            now += Advisor.MIN_GAP_MS
            a.refresh()
        }
        assertEquals(Advisor.MAX_A_DAY, t.prompts.size)
        // A new day: one look again.
        now = LocalDateTime.of(2026, 11, 23, 8, 0).atZone(zone).toInstant().toEpochMilli()
        a.refresh()
        assertEquals(Advisor.MAX_A_DAY + 1, t.prompts.size)
    }

    @Test fun whatIsInHojeAlreadyIsntSentNorRepeated() = runBlocking {
        val trip = trip()
        val soon = db.entries().insert(Entry(kind = "task", title = "Pagar a luz", status = "todo", dueAt = now + 2 * DAY, createdAt = now, updatedAt = now))
        val doing = db.entries().insert(Entry(kind = "task", title = "Relatório", status = "doing", createdAt = now, updatedAt = now))
        val mine = db.entries().insert(Entry(kind = "task", title = "Ligar pra mãe", status = "todo", myDay = DayDiary.bounds(now, zone).first, createdAt = now, updatedAt = now))
        val t = Asked("""{"tips":[]}""")
        advisor(t).refresh()
        val user = t.prompts.single().second
        assertTrue(user, user.contains("#$trip "))
        listOf(soon, doing, mine).forEach { assertTrue(user, !user.contains("#$it ")) }
        // Nothing out of Hoje: nothing to ask.
        db.entries().delete(trip)
        prefs.edit().clear().commit()
        val none = Asked("""{"tips":[]}""")
        advisor(none).refresh()
        assertTrue(none.prompts.isEmpty())
    }

    @Test fun hiddenStaysHiddenTodayAndOffAsksNothing() = runBlocking {
        val trip = trip()
        val t = Asked("""{"tips":[{"id":$trip,"step":"reservar o hotel","why":"lota rápido"},{"id":$trip,"why":"falta pouco"}]}""")
        val a = advisor(t)
        a.refresh()
        a.hide(a.tips.value.first())
        assertEquals(listOf<String?>(null), a.tips.value.map { it.step })
        // The app opened again the same day: still hidden.
        assertEquals(listOf<String?>(null), advisor(t).tips.value.map { it.step })
        a.hideAll()
        assertTrue(a.tips.value.isEmpty())
        // Off in Ajustes (or with no network): nothing asked, nothing shown.
        val other = Asked("""{"tips":[]}""", net = true)
        prefs.edit().clear().commit()
        advisor(other, on = false).refresh()
        advisor(other, online = false).let { it.refresh(); assertTrue(it.tips.value.isEmpty()) }
        assertTrue(other.prompts.isEmpty())
    }

    @Test fun aFailureIsntAskedAgainAtEveryOpening() = runBlocking {
        trip()
        var asked = 0
        val failing = object : Thinker {
            override suspend fun seesImages() = false
            override suspend fun answer(system: String, user: String, image: ByteArray?): String { asked++; throw java.io.IOException("sem rede") }
        }
        val a = advisor(failing)
        a.refresh()
        a.refresh()
        assertEquals(1, asked)
        assertTrue(a.tips.value.isEmpty())
    }

    private companion object { const val DAY = 86_400_000L }
}
