package com.villamediana.novelo.ui.calendar

import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.remind.Repeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The calendar's days: each task on the days it belongs to, in order, with what is late marked. */
class AgendaTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 11, 25)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun startOf(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private val now = at(today, 10)
    private fun task(id: Long, title: String, dueAt: Long? = null, dueHasTime: Boolean = false, remindAt: Long? = null, status: String = "todo", repeat: String? = null, myDay: Long? = null, doneTimes: String = "[]", occursFrom: Long? = null) =
        Entry(id = id, kind = "task", title = title, status = status, dueAt = dueAt, dueHasTime = dueHasTime, remindAt = remindAt, repeat = repeat, myDay = myDay, doneTimes = doneTimes, occursFrom = occursFrom, createdAt = id, updatedAt = id)

    private fun days(vararg e: Entry, first: LocalDate = today.minusDays(10), last: LocalDate = today.plusDays(10)) = Agenda.days(e.toList(), first, last, zone, now)

    @Test fun aTaskIsOnItsDueDayAtItsHour() {
        val d = days(task(1, "Dentista", dueAt = at(today.plusDays(2), 14, 30), dueHasTime = true), task(2, "Pagar a luz", dueAt = startOf(today.plusDays(2))))
        val list = d[today.plusDays(2)]!!
        // The day's first (no hour), then by the hour.
        assertEquals(listOf("Pagar a luz", "Dentista"), list.map { it.entry.title })
        assertNull(list[0].at)
        assertEquals(at(today.plusDays(2), 14, 30), list[1].at)
        assertFalse(list.any { it.late })
    }

    @Test fun aReminderOnAnotherDayShowsThereToo() {
        val e = task(1, "Contrato", dueAt = startOf(today.plusDays(5)), remindAt = at(today.plusDays(3), 9))
        val d = days(e)
        assertFalse(d.getValue(today.plusDays(5)).single().reminder)
        val r = d.getValue(today.plusDays(3)).single()
        assertTrue(r.reminder)
        assertEquals(at(today.plusDays(3), 9), r.at)
        // Only a reminder, with no due day: that is its day.
        val only = days(task(2, "Ligar", remindAt = at(today.minusDays(1), 9))).getValue(today.minusDays(1)).single()
        assertFalse(only.reminder)
        assertTrue("its day went by: late", only.late)
    }

    @Test fun putInHojeByHandIsOnThatDay() {
        val d = days(task(1, "Arrumar o armário", myDay = startOf(today)))
        assertEquals("Arrumar o armário", d.getValue(today).single().entry.title)
    }

    @Test fun withoutADayItIsNowhere() {
        assertTrue(days(task(1, "Algum dia")).isEmpty())
    }

    @Test fun lateIsTheOpenOneWhoseDayWentBy() {
        val d = days(
            task(1, "Ontem", dueAt = startOf(today.minusDays(1))),
            task(2, "Ontem feita", dueAt = startOf(today.minusDays(1)), status = "done"),
            task(3, "Hoje cedo", dueAt = at(today, 7), dueHasTime = true),
            task(4, "Hoje mais tarde", dueAt = at(today, 9), dueHasTime = true),
            task(5, "Hoje sem hora", dueAt = startOf(today)),
        )
        val y = d.getValue(today.minusDays(1)).associateBy { it.entry.title }
        assertTrue(y.getValue("Ontem").late)
        assertFalse(y.getValue("Ontem feita").late)
        val t = d.getValue(today).associateBy { it.entry.title }
        // An hour more than 2 hours gone is late; less, not yet (as in Hoje); the day itself isn't over.
        assertTrue(t.getValue("Hoje cedo").late)
        assertFalse(t.getValue("Hoje mais tarde").late)
        assertFalse(t.getValue("Hoje sem hora").late)
        assertEquals(listOf(Agenda.Mark.LATE, Agenda.Mark.DONE), Agenda.marks(d.getValue(today.minusDays(1))))
    }

    @Test fun oneThatRepeatsIsThereAtEachOfItsTimes() {
        val rule = Repeat.write(Repeat(every = Repeat.WEEK, days = listOf(1, 3), time = "08:00"))
        val start = at(LocalDate.of(2026, 11, 2), 8) // a Monday
        val done = Repeat.writeDone(listOf(at(LocalDate.of(2026, 11, 23), 8)))
        val e = task(1, "Academia", remindAt = start, repeat = rule, occursFrom = start, doneTimes = done)
        val d = days(e, first = LocalDate.of(2026, 11, 16), last = LocalDate.of(2026, 11, 30))
        val on = d.keys.sorted()
        assertEquals(listOf(16, 18, 23, 25, 30).map { LocalDate.of(2026, 11, it) }, on)
        assertTrue(on.all { d.getValue(it).single().time == at(it, 8) })
        assertTrue(on.all { (d.getValue(it).single().entry.dayOfWeek()) in setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY) })
        // The 23rd was ticked; the 18th wasn't (late); today's 08:00 is 2 hours gone at 10:00 → late as well.
        assertTrue(d.getValue(LocalDate.of(2026, 11, 23)).single().done)
        assertTrue(d.getValue(LocalDate.of(2026, 11, 18)).single().late)
        assertFalse(d.getValue(LocalDate.of(2026, 11, 30)).single().late)
    }

    @Test fun theGridStartsOnTheWeeksFirstDay() {
        assertEquals(LocalDate.of(2026, 11, 1), gridStart(YearMonth.of(2026, 11), DayOfWeek.SUNDAY))
        assertEquals(LocalDate.of(2026, 10, 26), gridStart(YearMonth.of(2026, 11), DayOfWeek.MONDAY))
        assertEquals(LocalDate.of(2026, 11, 29), gridStart(YearMonth.of(2026, 12), DayOfWeek.SUNDAY))
    }

    private fun Entry.dayOfWeek(): DayOfWeek = java.time.Instant.ofEpochMilli(remindAt!!).atZone(zone).dayOfWeek
}
