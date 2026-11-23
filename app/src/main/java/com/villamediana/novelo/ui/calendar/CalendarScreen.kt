package com.villamediana.novelo.ui.calendar

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.villamediana.novelo.NoveloApplication
import com.villamediana.novelo.R
import com.villamediana.novelo.data.Kind
import com.villamediana.novelo.settings.Lang
import com.villamediana.novelo.settings.t
import com.villamediana.novelo.ui.Nav
import com.villamediana.novelo.ui.Screen
import com.villamediana.novelo.ui.components.EntryCard
import com.villamediana.novelo.ui.components.GroupGap
import com.villamediana.novelo.ui.components.NoveloIcons
import com.villamediana.novelo.ui.components.groupShape
import com.villamediana.novelo.ui.components.paper
import com.villamediana.novelo.ui.components.pressScale
import com.villamediana.novelo.ui.home.QuietIcon
import com.villamediana.novelo.ui.meds.rememberNow
import com.villamediana.novelo.ui.theme.NoveloColors
import com.villamediana.novelo.ui.theme.NoveloText
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields

/**
 * The calendar (Miguel, 1.84: from Hoje, "pra enxergar as tarefas que têm data"): the month as a grid
 * that slides sideways, a mark under each day with something, and below the day chosen, its tasks to
 * tick or open. Everything follows the library live; the + makes a task for that day.
 */
@Composable
fun CalendarScreen(nav: Nav) {
    val graph = NoveloApplication.graph
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val entries by graph.library.all().collectAsStateWithLifecycle(initialValue = null)
    val now = rememberNow()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val base = remember { YearMonth.from(today) }
    fun monthOf(page: Int): YearMonth = base.plusMonths((page - CENTER).toLong())
    fun pageOf(m: YearMonth): Int = CENTER + (m.year - base.year) * 12 + (m.monthValue - base.monthValue)

    var chosen by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val selected = LocalDate.ofEpochDay(chosen)
    val pager = rememberPagerState(initialPage = pageOf(YearMonth.from(selected))) { PAGES }
    val shown = monthOf(pager.currentPage)

    // Slid to another month: its day is today when today is in it, else its first.
    val selectedNow by rememberUpdatedState(selected)
    val todayNow by rememberUpdatedState(today)
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { p ->
            val m = monthOf(p)
            if (YearMonth.from(selectedNow) != m) chosen = (if (m == YearMonth.from(todayNow)) todayNow else m.atDay(1)).toEpochDay()
        }
    }
    fun pick(day: LocalDate) {
        chosen = day.toEpochDay()
        val p = pageOf(YearMonth.from(day))
        if (p != pager.currentPage) scope.launch { pager.animateScrollToPage(p) }
    }

    val firstDay = remember(Lang.locale) { WeekFields.of(Lang.locale).firstDayOfWeek }
    // The days of the months around the one on screen (the one sliding in has its marks already).
    val days = remember(entries, shown, now / 60_000, firstDay) {
        val list = entries ?: return@remember emptyMap()
        Agenda.days(list, gridStart(shown.minusMonths(1), firstDay), gridStart(shown.plusMonths(1), firstDay).plusDays(41), zone, now)
    }

    Column(Modifier.fillMaxSize().paper().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            QuietIcon(NoveloIcons.Back, t(R.string.back), { nav.back() }, alpha = 0.8f)
            // The month, sliding with the pages; a touch goes back to today.
            AnimatedContent(
                targetState = shown,
                transitionSpec = {
                    val ahead = targetState > initialState
                    (slideInVertically { if (ahead) it / 2 else -it / 2 } + fadeIn()) togetherWith (slideOutVertically { if (ahead) -it / 2 else it / 2 } + fadeOut())
                },
                label = "month",
                modifier = Modifier.weight(1f).padding(start = 6.dp),
            ) { m ->
                Text(
                    monthTitle(m, today),
                    style = MaterialTheme.typography.headlineSmall,
                    color = NoveloColors.Text,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { pick(today) }.padding(horizontal = 6.dp, vertical = 4.dp).testTag("calendar-month"),
                )
            }
            if (selected != today) TodayPill { pick(today) }
            QuietIcon(NoveloIcons.Plus, t(R.string.new_task), {
                scope.launch {
                    val id = graph.library.create(Kind.TASK)
                    graph.library.setDue(id, selected.atStartOfDay(zone).toInstant().toEpochMilli(), hasTime = false)
                    nav.go(Screen.Entry(id))
                }
            }, alpha = 0.6f)
        }

        WeekDays(firstDay)
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().height(CELL * 6 + 4.dp).testTag("calendar-months"), beyondViewportPageCount = 1) { page ->
            MonthGrid(monthOf(page), firstDay, today, selected, days, onPick = ::pick)
        }

        // The day chosen: its tasks, sliding in from the side it is on.
        AnimatedContent(
            targetState = selected,
            transitionSpec = {
                val ahead = targetState > initialState
                (slideInHorizontally { if (ahead) it / 5 else -it / 5 } + fadeIn()) togetherWith (slideOutHorizontally { if (ahead) -it / 8 else it / 8 } + fadeOut())
            },
            label = "day",
            modifier = Modifier.weight(1f),
        ) { day ->
            DayList(
                day = day,
                today = today,
                items = days[day].orEmpty(),
                onOpen = { nav.go(Screen.Entry(it)) },
                onTick = { item ->
                    scope.launch {
                        val time = item.time
                        if (time != null) graph.library.toggleTime(item.entry.id, time) else graph.library.toggleDone(item.entry.id)
                    }
                },
            )
        }
    }
}

/** The first day shown in [m]'s grid (the start of the week it begins in). */
internal fun gridStart(m: YearMonth, firstDay: DayOfWeek): LocalDate {
    val first = m.atDay(1)
    val back = ((first.dayOfWeek.value - firstDay.value) + 7) % 7
    return first.minusDays(back.toLong())
}

private fun monthTitle(m: YearMonth, today: LocalDate): String {
    val name = m.month.getDisplayName(TextStyle.FULL_STANDALONE, Lang.locale).replaceFirstChar { it.titlecase(Lang.locale) }
    return if (m.year == today.year) name else "$name ${m.year}"
}

@Composable
private fun TodayPill(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Text(
        t(R.string.today),
        style = MaterialTheme.typography.labelLarge,
        color = NoveloColors.Accent,
        modifier = Modifier
            .pressScale(interaction, 0.92f)
            .clip(CircleShape)
            .background(NoveloColors.Accent.copy(alpha = 0.12f))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
            .testTag("calendar-today"),
    )
}

@Composable
private fun WeekDays(firstDay: DayOfWeek) {
    Row(Modifier.fillMaxWidth().padding(horizontal = SIDE, vertical = 6.dp)) {
        repeat(7) { k ->
            val d = firstDay.plus(k.toLong())
            Text(
                d.getDisplayName(TextStyle.NARROW_STANDALONE, Lang.locale).uppercase(Lang.locale),
                style = MaterialTheme.typography.labelMedium,
                color = NoveloColors.TextFaint,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MonthGrid(month: YearMonth, firstDay: DayOfWeek, today: LocalDate, selected: LocalDate, days: Map<LocalDate, List<DayItem>>, onPick: (LocalDate) -> Unit) {
    val start = gridStart(month, firstDay)
    Column(Modifier.fillMaxWidth().padding(horizontal = SIDE)) {
        repeat(6) { week ->
            Row(Modifier.fillMaxWidth().height(CELL)) {
                repeat(7) { k ->
                    val day = start.plusDays((week * 7 + k).toLong())
                    DayCell(
                        day = day,
                        inMonth = YearMonth.from(day) == month,
                        today = day == today,
                        selected = day == selected,
                        marks = Agenda.marks(days[day].orEmpty()),
                        onClick = { onPick(day) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun DayCell(day: LocalDate, inMonth: Boolean, today: Boolean, selected: Boolean, marks: List<Agenda.Mark>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val accent = NoveloColors.Accent
    val danger = NoveloColors.Danger
    val faint = NoveloColors.TextFaint
    val onAccent = NoveloColors.OnAccent
    val pick by animateFloatAsState(if (selected) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow), label = "pick")
    val interaction = remember { MutableInteractionSource() }
    val label = DateTimeFormatter.ofPattern(t(R.string.fmt_weekday_day_month), Lang.locale).format(day)
    Box(
        modifier
            .fillMaxSize()
            .pressScale(interaction, 0.9f)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics {
                contentDescription = label + if (marks.isNotEmpty()) " · ${marks.size}" else ""
                this.selected = selected
            }
            .testTag(if (inMonth) "day-$day" else "out-$day"),
        contentAlignment = Alignment.Center,
    ) {
        // Today: the stitch around it (the Novelo's own); chosen: filled, growing out of the middle.
        Canvas(Modifier.size(38.dp)) {
            val r = size.minDimension / 2
            if (today && pick < 1f) {
                drawCircle(
                    accent.copy(alpha = 0.8f),
                    radius = r - 1.dp.toPx(),
                    style = Stroke(width = 1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.6.dp.toPx()))),
                )
            }
            if (pick > 0f) drawCircle(accent, radius = r * pick)
        }
        Text(
            day.dayOfMonth.toString(),
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum", fontWeight = if (today || selected) FontWeight.Bold else FontWeight.Medium),
            color = when {
                selected -> NoveloColors.OnAccent
                !inMonth -> faint.copy(alpha = 0.5f)
                today -> accent
                else -> NoveloColors.Text
            },
            modifier = Modifier.graphicsLayer { translationY = if (marks.isEmpty()) 0f else -3.dp.toPx() },
        )
        if (marks.isNotEmpty()) {
            Canvas(Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp).size(width = 20.dp, height = 4.dp)) {
                val r = 1.9.dp.toPx()
                val step = 6.dp.toPx()
                val left = size.width / 2 - (marks.size - 1) * step / 2
                marks.forEachIndexed { i, m ->
                    val c = Offset(left + i * step, size.height / 2)
                    val color = when {
                        selected -> onAccent.copy(alpha = if (m == Agenda.Mark.DONE) 0.5f else 0.95f)
                        m == Agenda.Mark.LATE -> danger
                        m == Agenda.Mark.OPEN -> accent
                        else -> faint
                    }.let { if (!inMonth) it.copy(alpha = it.alpha * 0.45f) else it }
                    if (m == Agenda.Mark.DONE) drawCircle(color, radius = r - 0.5.dp.toPx(), center = c, style = Stroke(1.dp.toPx()))
                    else drawCircle(color, radius = r, center = c)
                }
            }
        }
    }
}

@Composable
private fun DayList(day: LocalDate, today: LocalDate, items: List<DayItem>, onOpen: (Long) -> Unit, onTick: (DayItem) -> Unit) {
    val title = when (day) {
        today -> t(R.string.today)
        today.plusDays(1) -> t(R.string.day_tomorrow).replaceFirstChar { it.titlecase(Lang.locale) }
        today.minusDays(1) -> t(R.string.day_yesterday).replaceFirstChar { it.titlecase(Lang.locale) }
        else -> DateTimeFormatter.ofPattern(t(R.string.fmt_weekday_day_month), Lang.locale).format(day).replaceFirstChar { it.titlecase(Lang.locale) }
    }
    LazyColumn(Modifier.fillMaxSize().testTag("calendar-day"), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 32.dp)) {
        item(key = "title") {
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 10.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = NoveloText.Section, color = NoveloColors.TextMuted, modifier = Modifier.weight(1f))
                if (items.isNotEmpty()) Text("${items.count { !it.done }}", style = MaterialTheme.typography.labelLarge, color = NoveloColors.TextFaint)
            }
        }
        if (items.isEmpty()) {
            item(key = "empty") {
                Text(
                    t(R.string.calendar_free_day),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NoveloColors.TextFaint,
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp).animateItem(),
                    textAlign = TextAlign.Center,
                )
            }
        }
        // The hours on the left, only when the day has some.
        val hours = items.any { it.at != null }
        itemsIndexed(items, key = { _, it -> it.key }) { i, item ->
            Row(Modifier.animateItem().padding(bottom = GroupGap), verticalAlignment = Alignment.CenterVertically) {
                if (hours) Box(Modifier.width(54.dp)) {
                    if (item.at != null) {
                        Text(
                            com.villamediana.novelo.ui.components.Dates.time(item.at),
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = when {
                                item.done -> NoveloColors.TextFaint
                                item.late -> NoveloColors.Danger
                                else -> NoveloColors.TextMuted
                            },
                        )
                    }
                }
                EntryCard(
                    item.entry,
                    onClick = { onOpen(item.entry.id) },
                    onToggle = { onTick(item) },
                    showKind = false,
                    inToday = day == today,
                    shape = groupShape(i, items.size),
                    showCategory = true,
                    dayShown = !item.reminder,
                    modifier = Modifier.weight(1f).testTag("calendar-item-$i"),
                )
            }
        }
    }
}

private const val PAGES = 241
private const val CENTER = 120
private val CELL = 46.dp
private val SIDE = 10.dp
