package com.villamediana.novelo.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.villamediana.novelo.R
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.Kind
import com.villamediana.novelo.data.Status
import com.villamediana.novelo.mind.Steps
import com.villamediana.novelo.mind.same
import com.villamediana.novelo.ui.components.StitchColor
import com.villamediana.novelo.ui.components.stitched
import com.villamediana.novelo.remind.Repeat
import com.villamediana.novelo.settings.t
import com.villamediana.novelo.ui.components.CheckCircle
import com.villamediana.novelo.ui.components.GroupGap
import com.villamediana.novelo.ui.components.NoveloIcons
import com.villamediana.novelo.ui.components.groupShape
import com.villamediana.novelo.ui.components.kindLabel
import com.villamediana.novelo.ui.components.meta
import com.villamediana.novelo.ui.theme.NoveloColors
import com.villamediana.novelo.ui.theme.NoveloText
import java.time.ZoneId

/**
 * The answer's words, read as the model was asked to write them: short paragraphs (a blank line between
 * them) and, for several things, one per line after "- ". Pure: the screen draws what this says.
 */
internal object Reply {
    sealed interface Block {
        data class Para(val text: String) : Block
        data class Points(val items: List<String>) : Block
    }

    /** "- a", "• a", "* a", "1. a", "2) a". */
    private val POINT = Regex("""^\s*(?:[-•*·–—]|\d{1,2}[.)])\s+(.+)$""")

    /** What the model may still write around words (bold, a heading): only the words stay. */
    private val MARKS = Regex("""\*\*|__|(?m)^\s*#{1,6}\s*""")

    /** A line on its own is a paragraph of its own; lines of points together are one list. */
    fun blocks(text: String): List<Block> {
        val out = ArrayList<Block>()
        val points = ArrayList<String>()
        fun close() { if (points.isNotEmpty()) { out += Block.Points(points.toList()); points.clear() } }
        for (raw in MARKS.replace(text, "").lines()) {
            val line = raw.trim()
            val point = POINT.matchEntire(line)
            when {
                line.isEmpty() -> close()
                point != null -> point.groupValues[1].trim().takeIf { it.isNotEmpty() }?.let { points += it }
                else -> { close(); out += Block.Para(line) }
            }
        }
        close()
        return out
    }

    /** One short sentence: it stays big in the middle, as answers always were. */
    fun short(text: String): Boolean = blocks(text).let { it.size == 1 && (it[0] as? Block.Para)?.text?.length?.let { n -> n <= SHORT } == true }

    /** Up to this long, one paragraph reads at a glance. */
    const val SHORT = 140
}

/**
 * The answer's words on the main screen. One short sentence, big and in the middle; anything more, laid
 * out to read: the first paragraph in the answer's serif, the rest a size down, each thing listed on a
 * line of its own with a bead of the accent — never one long block.
 */
@Composable
internal fun ReplyText(reply: String) {
    val blocks = remember(reply) { Reply.blocks(reply) }
    if (blocks.isEmpty()) return
    if (Reply.short(reply)) {
        Text(
            (blocks[0] as Reply.Block.Para).text,
            style = MaterialTheme.typography.titleLarge,
            color = NoveloColors.Text,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp).testTag("reply"),
        )
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).testTag("reply"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        blocks.forEachIndexed { i, b ->
            when (b) {
                // The first paragraph a size up only when it is short (a long one in the big size read as a wall, 1.83).
                is Reply.Block.Para -> Text(
                    b.text,
                    style = if (i == 0 && b.text.length <= LEAD) MaterialTheme.typography.titleLarge else NoveloText.Diary,
                    color = NoveloColors.Text,
                )
                is Reply.Block.Points -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    b.items.forEach { item ->
                        Row {
                            // The bead sits on the first line's middle.
                            Box(Modifier.padding(top = 10.dp, end = 12.dp).size(6.dp).clip(CircleShape).background(NoveloColors.Accent))
                            Text(item, style = NoveloText.Diary, color = NoveloColors.Text, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** Up to this long, the answer's first paragraph is a size up. */
private const val LEAD = 100

/**
 * What answers, as a list to tick right there, in the order the answer gave (1.83.2): a task whole — its circle ticks
 * it (one that repeats, the time that counts now), with the steps the answer chose under it — or one step of a task
 * alone, its own circle, the task small under it (the model chooses: the task isn't a must). A tap on the words opens
 * it. Notes and diaries, a line to open.
 */
@Composable
internal fun AnswerList(
    refs: List<com.villamediana.novelo.mind.ShowRef>,
    byId: Map<Long, Entry>,
    onOpen: (Long) -> Unit,
    onToggle: (Entry) -> Unit,
    onToggleStep: (Long, Int) -> Unit,
    /** Under each task shown whole, the steps the answer chose (none: none). */
    steps: Map<Long, List<String>> = emptyMap(),
    /** "Hoje" by hand: in Hoje today, or out of it (its due day untouched). */
    onMyDay: (Entry, Boolean) -> Unit = { _, _ -> },
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    // What still is: a step alone that is no more (written again, taken out) has no line.
    val lines = refs.mapNotNull { r ->
        val e = byId[r.id] ?: return@mapNotNull null
        if (r.step == null) Line(r, e, -1) else Steps.read(e.steps).indexOfFirst { Steps.same(r.step, it.text) }.takeIf { it >= 0 }?.let { Line(r, e, it) }
    }.distinctBy { it.ref.id to it.index }
    Column(Modifier.fillMaxWidth().testTag("answer-list"), verticalArrangement = Arrangement.spacedBy(GroupGap)) {
        lines.forEachIndexed { i, (ref, e, k) ->
            val shape = groupShape(i, lines.size)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(NoveloColors.Surface)
                    // The seam the cards have (1.83: the list looked bare without it).
                    .stitched(shape, StitchColor)
                    .padding(end = 16.dp, top = 6.dp, bottom = 6.dp),
            ) {
                when {
                    ref.step != null -> StepAlone(e, k, onOpen, onToggleStep)
                    e.kindEnum == Kind.TASK -> TaskLine(e, steps[e.id].orEmpty(), now, zone, onOpen, onToggle, onToggleStep, onMyDay)
                    else -> OtherLine(e, onOpen)
                }
            }
        }
    }
}

/** One line of the answer's list: [ref] of [e]; [index] the step's place when it is a step alone (-1: the item). */
private data class Line(val ref: com.villamediana.novelo.mind.ShowRef, val e: Entry, val index: Int)

/** A step alone: its circle ticks it in the task; the task, small under it, says whose it is (a tap opens it). */
@Composable
private fun StepAlone(e: Entry, k: Int, onOpen: (Long) -> Unit, onToggleStep: (Long, Int) -> Unit) {
    val s = remember(e.steps, k) { Steps.read(e.steps).getOrNull(k) } ?: return
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp).testTag("answer-alone-${e.id}-$k")) {
        CheckCircle(s.done, NoveloColors.Accent, { onToggleStep(e.id, k) })
        Column(
            Modifier
                .weight(1f)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                .clickable { onOpen(e.id) }
                .padding(vertical = 6.dp),
        ) {
            Text(
                s.text,
                style = MaterialTheme.typography.titleMedium,
                color = if (s.done) NoveloColors.TextMuted else NoveloColors.Text,
                textDecoration = if (s.done) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val due = remember(e.dueAt, e.dueHasTime) { com.villamediana.novelo.ui.components.Dates.due(e) }
            Text(
                listOfNotNull(e.title, due).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = NoveloColors.TextFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Whether a task is in Hoje by its dates (due or reminding today, or before): the "Hoje" by hand is for the others.
 */
internal fun inHojeByDate(e: Entry, now: Long, zone: ZoneId): Boolean {
    val end = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return Repeat.repeats(e) || (e.dueAt != null && e.dueAt < end) || (e.remindAt != null && e.remindAt < end)
}

/** "Hoje": a quiet chip that puts the task in Hoje today (in the accent once it is), or takes it out. */
@Composable
internal fun MyDayChip(e: Entry, now: Long, zone: ZoneId, onMyDay: (Entry, Boolean) -> Unit, modifier: Modifier = Modifier) {
    val day = com.villamediana.novelo.mind.DayDiary.bounds(now, zone)
    val on = e.inMyDay(day.first, day.last + 1)
    Row(
        modifier
            .clip(CircleShape)
            .background(if (on) NoveloColors.Accent.copy(alpha = 0.13f) else NoveloColors.Surface2)
            .clickable { onMyDay(e, !on) }
            .semantics { contentDescription = t(if (on) R.string.today_remove else R.string.today_add) }
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("my-day-${e.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(NoveloIcons.Sun, null, tint = if (on) NoveloColors.Accent else NoveloColors.TextMuted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(t(if (on) R.string.today_chip_on else R.string.today_chip), style = MaterialTheme.typography.labelMedium, color = if (on) NoveloColors.Accent else NoveloColors.TextMuted)
    }
}

@Composable
private fun TaskLine(e: Entry, chosen: List<String>, now: Long, zone: ZoneId, onOpen: (Long) -> Unit, onToggle: (Entry) -> Unit, onToggleStep: (Long, Int) -> Unit, onMyDay: (Entry, Boolean) -> Unit) {
    // One that repeats: the time that counts now, done or not (the task itself stays open).
    val done = if (Repeat.repeats(e)) Repeat.current(e, now, zone)?.let { it in Repeat.doneOf(e) } ?: false else e.statusEnum == Status.DONE
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp).testTag("answer-task-${e.id}")) {
        CheckCircle(done, NoveloColors.Accent, { onToggle(e) })
        Column(
            Modifier
                .weight(1f)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                .clickable { onOpen(e.id) }
                .padding(vertical = 6.dp),
        ) {
            Text(
                e.title,
                style = MaterialTheme.typography.titleMedium,
                color = if (done) NoveloColors.TextMuted else NoveloColors.Text,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val line = remember(e, now / 60_000) { meta(e, named = false, withStatus = true, zone = zone, now = now).filterNot { (text, _) -> STEPS_COUNT.matches(text) } }
            if (line.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    line.forEach { (text, strong) -> Text(text, style = MaterialTheme.typography.labelMedium, color = if (strong) NoveloColors.Accent else NoveloColors.TextFaint, maxLines = 1) }
                }
            }
        }
        // Not in Hoje by its dates: a touch puts it there (its due day stays).
        if (!done && !inHojeByDate(e, now, zone)) MyDayChip(e, now, zone, onMyDay, Modifier.padding(start = 6.dp))
    }
    // Only the steps the answer chose (the next ones, the ones worth doing now), in the task's order — never all of them.
    val steps = remember(e.steps, chosen) { Steps.read(e.steps).withIndex().filter { (_, s) -> chosen.any { c -> Steps.same(c, s.text) } } }
    steps.forEach { (k, s) ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp)
                .heightIn(min = 40.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                .clickable { onToggleStep(e.id, k) }
                .semantics { contentDescription = s.text + " · " + t(if (s.done) R.string.status_done else R.string.status_todo) }
                .testTag("answer-step-${e.id}-$k"),
        ) {
            CheckCircle(s.done, NoveloColors.Accent, { onToggleStep(e.id, k) }, size = 18.dp)
            Text(
                s.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (s.done) NoveloColors.TextMuted else NoveloColors.Text,
                textDecoration = if (s.done) TextDecoration.LineThrough else null,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun OtherLine(e: Entry, onOpen: (Long) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .clickable { onOpen(e.id) }
            .padding(start = 18.dp, top = 8.dp, bottom = 8.dp)
            .testTag("answer-item-${e.id}"),
    ) {
        Column(Modifier.weight(1f)) {
            Text(kindLabel(e.kindEnum), style = MaterialTheme.typography.labelMedium, color = NoveloColors.TextFaint)
            Text(e.title, style = MaterialTheme.typography.titleMedium, color = NoveloColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (e.sensitive) {
            Spacer(Modifier.width(6.dp))
            Icon(NoveloIcons.Lock, t(R.string.sensitive), tint = NoveloColors.TextFaint, modifier = Modifier.size(15.dp))
        }
        Icon(NoveloIcons.Chevron, null, tint = NoveloColors.TextFaint, modifier = Modifier.padding(start = 6.dp).size(16.dp))
    }
}

/** "2/5": the steps counted (the list shows them one by one already). */
private val STEPS_COUNT = Regex("""\d+/\d+""")
