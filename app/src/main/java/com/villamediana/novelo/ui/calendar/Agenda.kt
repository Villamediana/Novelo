package com.villamediana.novelo.ui.calendar

import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.Kind
import com.villamediana.novelo.data.Status
import com.villamediana.novelo.remind.Repeat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A task on one day of the calendar: on its due day, on the day of its reminder (when that's another
 * day), on the day it was put in Hoje by hand, and — one that repeats — at each of its times.
 */
data class DayItem(
    /** The task (one that repeats: as that time of it, ticked or not). */
    val entry: Entry,
    /** Its hour that day; null: the day, with no hour. */
    val at: Long?,
    val done: Boolean,
    /** Its day (or hour, 2 hours after) went by and it isn't done. */
    val late: Boolean,
    /** One that repeats: that time (ticking it ticks that time only). */
    val time: Long? = null,
    /** Only its reminder is on this day (it is due another day). */
    val reminder: Boolean = false,
) {
    val key: String get() = "${entry.id}-${time ?: at ?: 0}-${if (reminder) "r" else "d"}"
}

/** What each day has, for the calendar (Miguel, 1.84: "enxergar as tarefas que têm data"). */
object Agenda {
    /** An hour that went by this long ago without the tick is late (as in Hoje). */
    private const val LATE_AFTER_MS = 2 * 60 * 60_000L

    /** Every day from [first] to [last] (both included) that has something, with its tasks in order: the day's first, then by the hour. */
    fun days(entries: List<Entry>, first: LocalDate, last: LocalDate, zone: ZoneId, now: Long): Map<LocalDate, List<DayItem>> {
        val start = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val out = HashMap<LocalDate, MutableList<DayItem>>()
        fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        fun put(day: LocalDate, item: DayItem) {
            if (day.isBefore(first) || day.isAfter(last)) return
            out.getOrPut(day) { mutableListOf() } += item
        }
        fun late(done: Boolean, day: LocalDate, at: Long?): Boolean = !done && (if (at != null) at + LATE_AFTER_MS < now else day.isBefore(today))

        for (e in entries) {
            if (e.kindEnum != Kind.TASK) continue
            val done = e.statusEnum == Status.DONE
            val rule = if (Repeat.repeats(e)) Repeat.read(e.repeat) else null
            if (rule != null && !done) {
                // Its times in the range (the ones let go aren't there), each ticked on its own.
                val from = e.occursFrom ?: e.remindAt ?: continue
                val doneTimes = Repeat.doneOf(e)
                val skipped = Repeat.skippedOf(e)
                rule.between(maxOf(start, from), end, zone).filter { it !in skipped }.forEach { at ->
                    val d = at in doneTimes
                    val day = dayOf(at)
                    put(day, DayItem(Repeat.at(e, at, d), at, d, late(d, day, at), time = at))
                }
                continue
            }
            val dueDay = e.dueAt?.let(::dayOf)
            if (e.dueAt != null && dueDay != null) {
                val at = e.dueAt.takeIf { e.dueHasTime } ?: e.remindAt?.takeIf { dayOf(it) == dueDay }
                put(dueDay, DayItem(e, at, done, late(done, dueDay, at)))
            }
            val remindDay = e.remindAt?.let(::dayOf)
            if (e.remindAt != null && remindDay != null && remindDay != dueDay) {
                // Only the reminder: due later it isn't late on this day; with no due day, this is its day.
                val own = dueDay == null
                put(remindDay, DayItem(e, e.remindAt, done, own && late(done, remindDay, e.remindAt), reminder = !own))
            }
            val myDay = e.myDay?.let(::dayOf)
            if (myDay != null && myDay != dueDay && myDay != remindDay) put(myDay, DayItem(e, null, done, false))
        }
        return out.mapValues { (_, list) ->
            list.distinctBy { it.key }.sortedWith(compareBy<DayItem>({ it.at != null }, { it.at ?: 0L }, { it.done }, { it.entry.createdAt }))
        }
    }

    /** The marks under a day's number: open (late ones first), then done — at most [max]. */
    fun marks(items: List<DayItem>, max: Int = 3): List<Mark> =
        (items.filter { it.late }.map { Mark.LATE } + items.filter { !it.late && !it.done }.map { Mark.OPEN } + items.filter { it.done }.map { Mark.DONE }).take(max)

    enum class Mark { OPEN, LATE, DONE }
}
