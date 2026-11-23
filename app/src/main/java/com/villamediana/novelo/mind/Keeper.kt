package com.villamediana.novelo.mind

import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.Categories
import com.villamediana.novelo.data.EntryTopic
import com.villamediana.novelo.data.NoveloDatabase
import com.villamediana.novelo.data.Kind
import com.villamediana.novelo.data.Link
import com.villamediana.novelo.data.Outcome
import com.villamediana.novelo.data.Progress
import com.villamediana.novelo.data.Status
import com.villamediana.novelo.data.Step
import com.villamediana.novelo.data.Topic
import androidx.room.withTransaction
import java.time.ZoneId

/** Writes a [Plan] into the database: new entries, their topics and links, and changes. */
class Keeper(
    private val db: NoveloDatabase,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val clock: () -> Long = System::currentTimeMillis,
    /** What has a time is born ringing as an alarm, unless she turned that off (Ajustes › Alarme). */
    private val alarmByDefault: () -> Boolean = { true },
) {
    /**
     * What happened, in order; entries whose reminders changed are in [touched]; the medicines made or
     * changed in [meds] ([medsChanged]: any change at all — their reminders go again).
     */
    data class Result(val outcomes: List<Outcome>, val touched: List<Long>, val meds: List<Long> = emptyList(), val medsChanged: Boolean = false)

    /**
     * [sentPhotos] and [sentFiles]: the photos and files she sent with it, in the order the model saw
     * them numbered (1, 2…): an item's numbers become theirs. [photo]: the photo she sent alone (the
     * capture itself), which a medicine made from it keeps. [saidAt]: when she said it — a time from now
     * ("daqui a 10 minutos") counts from there, not from when the answer came. [diaryAt]: the moment whose day a
     * diary made here belongs to — photos sent alone go to the day they were taken, not to today (a diary written
     * "today" about yesterday's photos sat beside yesterday's own, in another language); null: now.
     */
    suspend fun apply(plan: Plan, captureId: Long?, sentPhotos: List<Long> = emptyList(), sentFiles: List<Long> = emptyList(), photo: Long? = null, saidAt: Long? = null, diaryAt: Long? = null): Result = db.withTransaction {
        /** An item's numbers → (all of them, these capture ids). */
        fun picked(nums: List<Int>, ids: List<Long>): Pair<Boolean, List<Long>> =
            if (Picks.ALL in nums) true to emptyList() else false to nums.mapNotNull { ids.getOrNull(it - 1) }.distinct()
        fun outcome(id: Long, action: String, photos: List<Int>, files: List<Int>): Outcome {
            val (allPhotos, pics) = picked(photos, sentPhotos)
            val (allFiles, docs) = picked(files, sentFiles)
            return Outcome(id, action, photos = allPhotos, files = allFiles, pics = pics, docs = docs)
        }
        val now = clock()
        val z = zone()
        val base = saidAt?.coerceAtMost(now) ?: now
        /**
         * A reminder ahead, from what the model wrote. A time from now counts from when she said it, and
         * one that went by while this was being worked out ("em 30 segundos") rings right away, not never.
         */
        fun ahead(text: String?): Long? {
            val at = Brain.remindTime(text, z, base) ?: return null
            return if (Brain.relative(text) != null) maxOf(at, now + 1_000) else at.takeIf { it > now }
        }
        val outcomes = mutableListOf<Outcome>()
        val touched = mutableListOf<Long>()
        val known = HashSet<Long>()
        // The categories there are (and the ones made here): one written another way is that one.
        val categories = db.entries().categories().toMutableList()
        fun category(name: String?): String? = Categories.pick(name, categories)?.also { if (it !in categories) categories += it }

        // Categories renamed, joined or taken off first: what is created or moved here goes by the new names.
        for (c in plan.categories) {
            val from = categories.firstOrNull { Categories.fold(it) == Categories.fold(c.name) } ?: continue
            val others = categories.filter { it != from }
            val to = Categories.pick(c.to, others)
            if (to == from) continue
            db.entries().renameCategory(from, to)
            categories.remove(from)
            if (to != null && to !in categories) categories += to
        }

        // The diary's day: when the photos were taken, or now (never one ahead of now).
        val diaryDay = diaryAt?.coerceAtMost(now) ?: now
        // In Hoje by hand ("today"): today's start, the due day untouched.
        val myDay = DayDiary.bounds(now, z).first
        for (item in distinct(plan.create)) {
            val kind = Kind.of(item.kind) ?: continue
            // One diary a day: the day's story told again goes on in the diary already there.
            if (kind == Kind.DIARY) {
                val day = DayDiary.bounds(diaryDay, z)
                // Hers: a diary a friend shared with her (1.84) is theirs, never where her day goes on.
                val fromFriends = db.social().fromFriends().toSet()
                val today = db.entries().diariesBetween(day.first, day.last).firstOrNull { it.id !in fromFriends }
                if (today != null) {
                    val body = DayDiary.merge(today.body, item.body)
                    // A diary only begun by a photo (the date for a name, nothing told) takes the name told.
                    val title = if (today.body.isBlank() && item.title.isNotBlank()) item.title.trim().take(140) else today.title
                    val e = today.copy(title = title, body = body)
                    // A file or photo that lives in the day's diary is news of it too.
                    if (e != today || item.photos.isNotEmpty() || item.files.isNotEmpty()) {
                        db.entries().update(e.copy(updatedAt = now))
                        outcomes += outcome(today.id, Outcome.UPDATED, item.photos, item.files)
                    }
                    known += today.id
                    tieTopics(today.id, item.entities)
                    item.related.filter { it != today.id && db.entries().get(it) != null }.forEach { other ->
                        db.graph().link(Link(minOf(today.id, other), maxOf(today.id, other)))
                    }
                    continue
                }
            }
            val due = Brain.time(item.due, z, base)
            val status = if (kind == Kind.TASK) (Status.of(item.status) ?: Status.TODO) else null
            val (repeat, remindAt) = repeating(item.repeat, ahead(item.remindAt), now, z)
            // A task just like one still open (the same words): that one, told some more — never a second one.
            val twin = if (kind == Kind.TASK && status != Status.DONE && repeat == null) twinOf(item, known, now, z, due?.first, remindAt) else null
            if (twin != null) {
                var e: Entry = twin
                val steps = Steps.read(e.steps)
                val more = item.steps.filter { a -> a.isNotBlank() && steps.none { Steps.same(a, it.text) } }.map { Step(it.trim()) }
                if (more.isNotEmpty()) e = e.copy(steps = Steps.write(steps + more))
                item.body.trim().takeIf { it.isNotEmpty() && !Words.of(e.body).joinToString(" ").contains(Words.of(it).joinToString(" ")) }?.let { e = e.copy(body = joined(e.body, it)) }
                if (e.dueAt == null && due != null) e = e.copy(dueAt = due.first, dueHasTime = due.second)
                if (remindAt != null && (e.remindAt == null || e.remindAt <= now)) e = e.copy(remindAt = remindAt, rungAt = null, alarm = item.alarm ?: e.alarm)
                if (e.category == null) category(item.category)?.let { e = e.copy(category = it) }
                if (item.today == true) e = e.copy(myDay = myDay)
                val joins = item.photos.isNotEmpty() || item.files.isNotEmpty()
                if (e != twin || joins) db.entries().update(e.copy(updatedAt = now))
                // Changed or not, it is what she asked for: its card is there in the answer.
                outcomes += outcome(e.id, Outcome.UPDATED, item.photos, item.files)
                if (e.remindAt != twin.remindAt) touched += e.id
                known += e.id
                tieTopics(e.id, item.entities)
                item.related.filter { it != e.id && db.entries().get(it) != null }.forEach { other -> db.graph().link(Link(minOf(e.id, other), maxOf(e.id, other))) }
                continue
            }
            val entry = Entry(
                kind = kind.key,
                title = item.title.trim().take(140),
                body = item.body.trim(),
                status = status?.key,
                steps = Steps.write(item.steps.filter { it.isNotBlank() }.map { Step(it.trim()) }),
                tags = Tags.write(item.tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(8)),
                dueAt = due?.first,
                dueHasTime = due?.second ?: false,
                remindAt = remindAt,
                repeat = repeat,
                // A task that repeats: its times count from the first one.
                occursFrom = remindAt.takeIf { repeat != null && kind == Kind.TASK },
                checkInAt = if (kind == Kind.TASK) ahead(item.checkInAt) else null,
                // With a time it rings as an alarm (or only notifies) as she asked; unsaid, as Ajustes says.
                alarm = item.alarm ?: alarmByDefault(),
                sensitive = item.sensitive,
                // A diary of the day the photos were taken is that day's.
                createdAt = if (kind == Kind.DIARY) diaryDay else now,
                updatedAt = now,
                doneAt = if (status == Status.DONE) now else null,
                captureId = captureId,
                category = if (kind == Kind.TASK) category(item.category) else null,
                // A note the model saw worth it: its points too, "Em tópicos" (a task, the diary: never).
                summary = if (kind == Kind.NOTE) Summary.keep(item.summary) else "",
                myDay = myDay.takeIf { kind == Kind.TASK && item.today == true },
            )
            val id = db.entries().insert(entry)
            known += id
            tieTopics(id, item.entities)
            item.related.filter { it != id && db.entries().get(it) != null }.forEach { other ->
                db.graph().link(Link(minOf(id, other), maxOf(id, other)))
            }
            outcomes += outcome(id, if (status == Status.DONE) Outcome.DONE else Outcome.CREATED, item.photos, item.files)
            if (entry.remindAt != null || entry.checkInAt != null) touched += id
        }

        for (change in plan.update) {
            val old = db.entries().get(change.id) ?: continue
            if (change.delete) {
                db.entries().delete(old.id)
                outcomes += Outcome(old.id, Outcome.DELETED)
                touched += old.id
                continue
            }
            var e = old
            val newStatus = Status.of(change.status)?.takeIf { old.kindEnum == Kind.TASK }
            if (newStatus != null && newStatus != old.statusEnum) {
                e = e.copy(status = newStatus.key, doneAt = if (newStatus == Status.DONE) now else null)
            }
            if (change.stepsDone.isNotEmpty() || change.addSteps.isNotEmpty()) {
                var steps = Steps.read(e.steps)
                steps = steps.map { s -> if (change.stepsDone.any { Steps.same(it, s.text) }) s.copy(done = true) else s }
                change.addSteps.filter { a -> a.isNotBlank() && steps.none { Steps.same(a, it.text) } }.forEach { steps = steps + Step(it.trim()) }
                e = e.copy(steps = Steps.write(steps))
            }
            change.title?.takeIf { it.isNotBlank() }?.let { e = e.copy(title = it.trim().take(140)) }
            // In another category: it goes with the ones of that one (out of where it was moved by hand).
            if (e.kindEnum == Kind.TASK) category(change.category)?.takeIf { it != e.category }?.let { e = e.copy(category = it, position = null) }
            // What she said changed what the item is: its text written again.
            change.body?.takeIf { it.isNotBlank() }?.let { e = e.copy(body = it.trim()) }
            // One text per item: what is new joins it (no history kept apart that says the same again).
            change.append?.takeIf { it.isNotBlank() }?.let { e = e.copy(body = if (e.kindEnum == Kind.DIARY) DayDiary.merge(e.body, it) else joined(e.body, it)) }
            // A note's points, whole again; its text written again without them: the old ones went with it.
            // Only joined to (news) without them: the ones it had still hold.
            if (e.kindEnum == Kind.NOTE) {
                val points = Summary.keep(change.summary)
                val rewritten = !change.body.isNullOrBlank() && e.body != old.body
                if (points.isNotEmpty()) e = e.copy(summary = points) else if (rewritten) e = e.copy(summary = "")
            }
            Brain.time(change.due, z, base)?.let { (ms, hasTime) -> e = e.copy(dueAt = ms, dueHasTime = hasTime) }
            // In Hoje today, or out of it — its due day as it was.
            change.today?.takeIf { e.kindEnum == Kind.TASK }?.let { on -> e = e.copy(myDay = if (on) myDay else null) }
            ahead(change.remindAt)?.let { e = e.copy(remindAt = it) }
            ahead(change.checkInAt)?.let { e = e.copy(checkInAt = it) }
            change.alarm?.let { e = e.copy(alarm = it) }
            // It comes back from now on (from its reminder, or from now), or not any more.
            change.repeat?.let { ask ->
                if (ask.every.trim().lowercase() in STOP) e = e.copy(repeat = null, occursFrom = null, doneTimes = "[]", skippedTimes = "[]")
                else repeating(ask, e.remindAt?.takeIf { it > now }, now, z).let { (r, at) ->
                    if (r != null) {
                        // Another rule: its times count from its first one (the same one said again keeps the times it has).
                        val same = r == old.repeat && old.occursFrom != null
                        e = e.copy(repeat = r, remindAt = at, occursFrom = if (same || e.kindEnum != Kind.TASK) e.occursFrom else at, doneTimes = if (same) e.doneTimes else "[]", skippedTimes = if (same) e.skippedTimes else "[]")
                    }
                }
            }
            // Done: nothing left to ask about — or, when it repeats, this time is done and it comes back for the next.
            if (e.statusEnum == Status.DONE && old.statusEnum != Status.DONE && com.villamediana.novelo.remind.Repeat.read(e.repeat) != null) {
                e = com.villamediana.novelo.remind.Repeat.done(e, now, z)
            } else if (e.statusEnum == Status.DONE) {
                // Done keeps its hour (struck in Hoje a while) and never rings.
                e = e.copy(checkInAt = null, rungAt = if (old.statusEnum == Status.DONE) e.rungAt else e.remindAt)
            } else if (old.statusEnum == Status.DONE && e.remindAt != null && e.remindAt > now && e.rungAt == e.remindAt) {
                // Open again: its reminder still to come rings again.
                e = e.copy(rungAt = null)
            }
            val changed = e != old
            // Photos or files joined to it are news too: it comes up as changed now.
            val joins = change.photos.isNotEmpty() || change.files.isNotEmpty()
            if (changed || joins) db.entries().update(e.copy(updatedAt = now))
            if (newStatus != null && newStatus != old.statusEnum) {
                db.progress().insert(Progress(entryId = e.id, at = now, text = "", status = newStatus.key))
            }
            tieTopics(e.id, change.entities)
            if (changed || joins) {
                // Said done: "Feito" — one that repeats too (it is open again for its next time, but this one was done).
                val saidDone = newStatus == Status.DONE && old.statusEnum != Status.DONE
                outcomes += outcome(e.id, if (saidDone || (e.statusEnum == Status.DONE && old.statusEnum != Status.DONE)) Outcome.DONE else Outcome.UPDATED, change.photos, change.files)
                if (e.remindAt != old.remindAt || e.checkInAt != old.checkInAt) touched += e.id
            }
        }
        if (plan.update.any { it.delete }) db.graph().pruneTopics()
        // A medicine's "dei há 20 minutos" counts from when she said it, too.
        val meds = MedKeeper.apply(db, plan.meds, captureId, sentPhotos, photo, base, z, alarmByDefault())
        Result(outcomes.distinctBy { it.entryId to it.action }, touched.distinct(), meds.meds, meds.changed)
    }

    /**
     * A rule the model gave (every day, week on days, month) and the reminder it comes with: the
     * rule (JSON) and its first time — the reminder said, or the next time from now at 9:00. Null
     * rule: no repeat (none asked, or one that says nothing).
     */
    private fun repeating(ask: RepeatAsk?, remind: Long?, now: Long, z: ZoneId): Pair<String?, Long?> {
        val every = ask?.every?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it !in STOP } ?: return null to remind
        val base = remind ?: java.time.Instant.ofEpochMilli(now).atZone(z).toLocalDate().atTime(9, 0).atZone(z).toInstant().toEpochMilli()
        val rule = com.villamediana.novelo.remind.Repeat.from(every, ask.days, base, z, ask.times) ?: return null to remind
        // The first time is the reminder said, when it falls on the rule; otherwise the rule's next.
        val first = rule.next(maxOf(base, now + 1) - 1, z) ?: return null to remind
        return com.villamediana.novelo.remind.Repeat.write(rule) to first
    }

    /**
     * The model saying the same thing twice in one answer (two tasks with the same words): once, the steps,
     * photos and files of both together.
     */
    private fun distinct(items: List<NewItem>): List<NewItem> {
        val out = ArrayList<NewItem>()
        for (item in items) {
            val kind = Kind.of(item.kind)
            val words = Words.of(item.title).joinToString(" ")
            val i = out.indexOfFirst { kind != null && kind != Kind.DIARY && Kind.of(it.kind) == kind && words.isNotEmpty() && Words.of(it.title).joinToString(" ") == words }
            if (i < 0) { out += item; continue }
            val first = out[i]
            out[i] = first.copy(
                steps = first.steps + item.steps.filter { a -> first.steps.none { Steps.same(a, it) } },
                body = first.body.ifBlank { item.body },
                photos = (first.photos + item.photos).distinct(),
                files = (first.files + item.files).distinct(),
                entities = (first.entities + item.entities).distinctBy { Words.of(it.name).joinToString(" ") },
            )
        }
        return out
    }

    /**
     * An open task with the same words as [item] (not one of [known], made or changed in this answer), that
     * this one would only repeat: it doesn't repeat itself, and has no other day ([due]) or reminder ahead
     * ([remind]) than the ones said — another day or hour is another time of it, a task of its own.
     */
    private suspend fun twinOf(item: NewItem, known: Set<Long>, now: Long, z: ZoneId, due: Long?, remind: Long?): Entry? {
        val words = Words.of(item.title).joinToString(" ").takeIf { it.isNotEmpty() } ?: return null
        fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(z).toLocalDate()
        return db.entries().openTasks().firstOrNull { e ->
            e.id !in known && e.repeat == null && Words.of(e.title).joinToString(" ") == words &&
                (due == null || e.dueAt == null || day(due) == day(e.dueAt)) &&
                (remind == null || e.remindAt == null || e.remindAt <= now || remind / 60_000 == e.remindAt / 60_000)
        }
    }

    private suspend fun tieTopics(entryId: Long, topics: List<NamedTopic>) {
        for (t in topics) {
            val name = t.name.trim().take(60)
            val norm = Words.of(name).joinToString(" ")
            if (norm.length < 2) continue
            val id = db.graph().topicByNorm(norm)?.id
                ?: db.graph().insertTopic(Topic(name = name, norm = norm, type = t.type.trim().lowercase().ifEmpty { "topic" })).takeIf { it > 0 }
                ?: db.graph().topicByNorm(norm)?.id
                ?: continue
            db.graph().tie(EntryTopic(entryId, id))
        }
    }
}

/** What the model says to stop a repeat. */
private val STOP = setOf("none", "never", "no", "nunca", "nenhum", "")

/** [body] and what is new about it, a blank line between them. */
fun joined(body: String, news: String): String = listOf(body.trim(), news.trim()).filter { it.isNotEmpty() }.joinToString("\n\n")

fun Steps.same(a: String, b: String): Boolean {
    val x = Words.of(a).joinToString(" ")
    val y = Words.of(b).joinToString(" ")
    return x.isNotEmpty() && (x == y || (x.length >= 6 && y.contains(x)) || (y.length >= 6 && x.contains(y)))
}
