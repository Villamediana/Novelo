package com.villamediana.novelo.ui.entry

import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import com.villamediana.novelo.ui.lock.screen

import com.villamediana.novelo.ui.lock.Unlock

import com.villamediana.novelo.R
import com.villamediana.novelo.settings.t
import com.villamediana.novelo.ui.components.StitchColor
import com.villamediana.novelo.ui.components.paper
import com.villamediana.novelo.ui.components.stitched
import com.villamediana.novelo.ui.theme.NoveloText
import androidx.compose.ui.unit.sp
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Build
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.villamediana.novelo.ui.components.IconAction
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.DpOffset
import androidx.compose.material3.Icon
import com.villamediana.novelo.ui.components.NoveloIcons
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.villamediana.novelo.NoveloApplication
import com.villamediana.novelo.data.Capture
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.Kind
import com.villamediana.novelo.data.Status
import com.villamediana.novelo.mind.Steps
import com.villamediana.novelo.ui.Nav
import com.villamediana.novelo.ui.components.CheckCircle
import com.villamediana.novelo.ui.components.Dates
import com.villamediana.novelo.ui.components.SectionLabel
import com.villamediana.novelo.ui.components.kindLabel
import com.villamediana.novelo.ui.home.QuietIcon
import com.villamediana.novelo.ui.theme.NoveloColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@Composable
fun EntryScreen(nav: Nav, id: Long) {
    val graph = NoveloApplication.graph
    val lib = graph.library
    val scope = rememberCoroutineScope()
    val entry by lib.entry(id).collectAsStateWithLifecycle(initialValue = null)
    val capture by produceState<Capture?>(null, entry?.captureId) { value = entry?.captureId?.let { lib.capture(it) } }
    var loaded by remember { mutableStateOf(false) }

    val e = entry
    if (e == null) {
        // Deleted (or never there): back to where we came from.
        LaunchedEffect(loaded) { if (loaded) nav.back() }
        Box(Modifier.fillMaxSize().paper())
        return
    }
    LaunchedEffect(Unit) { loaded = true }

    // Shared with friends (1.84): the title and text are the shared thing's, letter by letter, with the
    // others' cursors; what is typed goes up a beat after, and their changes come in as they make them.
    val sharedAll by graph.shares.shared.collectAsStateWithLifecycle()
    val sharedInfo = sharedAll[e.id]
    var live by remember(e.id) { mutableStateOf<com.villamediana.novelo.social.Live?>(null) }
    LaunchedEffect(e.id, sharedInfo?.doc) {
        val doc = sharedInfo?.doc ?: return@LaunchedEffect
        val l = graph.shares.open(e.id) {
            graph.friends.name.value.ifBlank { "?" } to com.villamediana.novelo.ui.theme.NoveloAccents.all.indexOfFirst { it.id == graph.settings.now.value.accent }.coerceAtLeast(0)
        } ?: return@LaunchedEffect
        var flush: kotlinx.coroutines.Job? = null
        var tell: kotlinx.coroutines.Job? = null
        var typedAt = 0L
        l.onTyped = {
            typedAt = System.currentTimeMillis()
            flush?.cancel()
            flush = graph.scope.launch {
                delay(250)
                runCatching { graph.shares.settle(doc) }
                runCatching { graph.shares.push(doc) }.onFailure { com.villamediana.novelo.social.SocialSync.soon(graph.appContext) }
            }
        }
        l.onMoved = {
            if (tell?.isActive != true) tell = scope.launch {
                delay(300)
                runCatching { graph.shares.here(l.row, l.presence(typing = System.currentTimeMillis() - typedAt < 3_000)) }
            }
        }
        live = l
        try {
            kotlinx.coroutines.coroutineScope {
                // Still here (a beat every few seconds), so the others keep seeing where she is.
                launch { while (true) { delay(12_000); runCatching { graph.shares.here(l.row, l.presence(false)) } } }
                var hv = -1L
                while (true) {
                    hv = try {
                        graph.shares.pull(doc, wait = 25, hv = hv)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        delay(3_000)
                        hv
                    }
                    if (l.ended) break
                }
            }
        } finally {
            l.close()
            graph.scope.launch { runCatching { graph.shares.here(l.row, null) } }
            if (live === l) live = null
        }
    }

    var title by remember(e.id) { mutableStateOf(e.title) }
    var body by remember(e.id) { mutableStateOf(e.body) }
    // The text can grow from elsewhere (news the model joins to it): follow it, unless it is being typed.
    var seenTitle by remember(e.id) { mutableStateOf(e.title) }
    var seenBody by remember(e.id) { mutableStateOf(e.body) }
    LaunchedEffect(e.title, e.body) {
        if (title == seenTitle) title = e.title
        if (body == seenBody) body = e.body
        seenTitle = e.title
        seenBody = e.body
    }
    var revealed by remember(e.id) { mutableStateOf(!e.sensitive) }
    val here = androidx.compose.ui.platform.LocalContext.current
    val prefs by graph.settings.now.collectAsStateWithLifecycle()
    // Toque para ver: with the phone's lock first, when she asked for it (Ajustes › Privacidade).
    val reveal: () -> Unit = {
        val activity = here.screen()
        if (!prefs.lockSensitive || activity == null || !Unlock.available(here)) revealed = true
        else scope.launch { if (Unlock.ask(activity)) revealed = true }
    }
    // What a locked sensitive item lets go of only with the phone's lock: being shown, shared, taken
    // out of sensitive, deleted. [always]: even when it is open on screen already (taking it out of
    // sensitive unlocks it for good, so it asks every time).
    val withLock: (Boolean, () -> Unit) -> Unit = { always, then ->
        val activity = here.screen()
        val need = activity != null && needsLock(e.sensitive, always, revealed, prefs.lockSensitive, Unlock.available(here))
        if (!need) then() else scope.launch { if (Unlock.ask(activity!!)) then() }
    }
    var menu by remember { mutableStateOf(false) }
    // "Mudar o tipo": the model organizes it again where she says; the new one takes its place (1.82).
    var redoing by remember { mutableStateOf(false) }
    // Deleting asks once more, saying what goes with it (the photos and files that live only in it).
    var askDelete by remember { mutableStateOf(false) }
    if (askDelete) {
        val inside by produceState<Pair<List<Long>, List<Long>>?>(null, e.id) { value = lib.onlyIn(e.id) }
        com.villamediana.novelo.ui.sheets.ConfirmDialog(
            title = t(R.string.delete_item_title),
            line = inside?.takeIf { (p, f) -> p.isNotEmpty() || f.isNotEmpty() }?.let { t(R.string.delete_item_with) },
            yes = t(R.string.delete),
            onYes = { askDelete = false; scope.launch { lib.delete(e.id) } },
            onDismiss = { askDelete = false },
        )
    }
    // Steps only take room when there are some (or one is being written); what was said, folded.
    var addingStep by remember(e.id) { mutableStateOf(false) }
    var showSaid by remember(e.id) { mutableStateOf(false) }
    val hasSteps = remember(e.steps) { Steps.read(e.steps).isNotEmpty() }
    // Saved as it is typed (a beat after), and when leaving.
    LaunchedEffect(title, body) { if (live == null) { delay(600); lib.edit(e.id, title, body) } }
    // Made by hand (opened empty): the title is where she starts; left with nothing written, it isn't kept.
    val fresh = remember(e.id) { e.title.isBlank() && e.body.isBlank() }
    val titleField = remember { FocusRequester() }
    LaunchedEffect(e.id) { if (fresh) runCatching { titleField.requestFocus() } }
    val liveNow by androidx.compose.runtime.rememberUpdatedState(live)
    DisposableEffect(e.id) { onDispose { graph.scope.launch { if (liveNow == null) lib.edit(e.id, title, body); if (fresh) lib.dropIfEmpty(e.id) } } }
    var sharing by remember { mutableStateOf(false) }
    if (sharing) com.villamediana.novelo.ui.friends.ShareSheet(
        e.id,
        onInvite = { sharing = false; nav.go(com.villamediana.novelo.ui.Screen.Settings(friends = true)) },
        onDismiss = { sharing = false },
    )

    val kind = e.kindEnum
    Column(
        Modifier.fillMaxSize().paper().statusBarsPadding().navigationBarsPadding().imePadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            QuietIcon(NoveloIcons.Back, t(R.string.back), { nav.back() }, alpha = 0.8f)
            Spacer(Modifier.weight(1f))
            // Shared: who with, and who is on the page now.
            if (sharedInfo != null) com.villamediana.novelo.ui.friends.PeopleBar(sharedInfo, live?.people.orEmpty()) { if (sharedInfo.owner) sharing = true }
            Box {
                QuietIcon(NoveloIcons.More, t(R.string.more), { menu = true }, alpha = 0.7f)
                // What makes sense for what it is: a task only goes away; a note is shared, kept
                // sensitive or not, deleted; the diary is kept sensitive or not, deleted.
                val actions = buildList {
                    if (kind == Kind.NOTE) add(MenuAction(NoveloIcons.Share, t(R.string.share), "menu-share") { withLock(false) { scope.launch { shareNote(here, e) } } })
                    if (kind != Kind.TASK) {
                        add(
                            if (e.sensitive) MenuAction(NoveloIcons.Unlock, t(R.string.not_sensitive), "menu-sensitive") { withLock(true) { revealed = true; scope.launch { lib.setSensitive(e.id, false) } } }
                            else MenuAction(NoveloIcons.Lock, t(R.string.mark_sensitive), "menu-sensitive") { scope.launch { lib.setSensitive(e.id, true) } },
                        )
                    }
                    // With friends (1.84): who shared it (or anyone, the first time) chooses who; the others can leave it.
                    if (graph.friends.available && (sharedInfo == null || sharedInfo.owner)) {
                        add(MenuAction(NoveloIcons.Friends, t(R.string.share_with), "menu-friends") {
                            withLock(false) { graph.scope.launch { if (live == null) lib.edit(e.id, title, body) }; sharing = true }
                        })
                    }
                    if (sharedInfo != null && !sharedInfo.owner) add(MenuAction(NoveloIcons.Close, t(R.string.share_leave), "menu-leave") { scope.launch { runCatching { graph.shares.stop(e.id) } } })
                    add(MenuAction(NoveloIcons.Retry, t(R.string.redo), "menu-redo") { withLock(false) { redoing = true } })
                    add(MenuAction(NoveloIcons.Trash, t(R.string.delete), "menu-delete", danger = true) { withLock(false) { askDelete = true } })
                }
                ItemMenu(expanded = menu, onDismiss = { menu = false }, actions = actions, offset = DpOffset((-8).dp, 0.dp))
            }
        }

        if (redoing) RedoSheet(
            kind,
            onPick = { to ->
                redoing = false
                // What is on the page goes as it is now (kept first), then the line takes it; she sees it go on the main screen.
                val (t0, b0) = title to body
                graph.scope.launch { lib.edit(e.id, t0, b0); graph.mind.reclassify(e.id, to) }
                nav.home()
            },
            onDismiss = { redoing = false },
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            val diary = kind == Kind.DIARY
            // The diary's day written by hand; the rest says what it is and when it was kept.
            if (diary) Text(diaryDay(e.createdAt), style = NoveloText.Hand.copy(fontSize = 22.sp, lineHeight = 26.sp), color = NoveloColors.TextMuted)
            else Text(kindLabel(kind) + " · " + Dates.dayTime(e.createdAt), style = MaterialTheme.typography.labelLarge, color = NoveloColors.TextFaint)
            Spacer(Modifier.height(if (diary) 6.dp else 10.dp))
            Box {
                val l = live
                val titleStyle = MaterialTheme.typography.headlineMedium.copy(
                    color = if (e.statusEnum == Status.DONE) NoveloColors.TextMuted else NoveloColors.Text,
                    textDecoration = if (e.statusEnum == Status.DONE) TextDecoration.LineThrough else null,
                )
                if ((l?.title?.text ?: title).isEmpty()) Text(t(R.string.title_hint), style = MaterialTheme.typography.headlineMedium, color = NoveloColors.TextFaint)
                if (l != null) LiveField(l, com.villamediana.novelo.social.Shares.TITLE, titleStyle, SolidColor(NoveloColors.Accent), Modifier.fillMaxWidth().focusRequester(titleField).testTag("entry-title"))
                else BasicTextField(
                    value = title,
                    onValueChange = { title = it },
                    textStyle = titleStyle,
                    cursorBrush = SolidColor(NoveloColors.Accent),
                    modifier = Modifier.fillMaxWidth().focusRequester(titleField).testTag("entry-title"),
                )
            }

            // A task: only its category, a tap to change it (or rename it, or make a new one). Where
            // it stands (doing, waiting) isn't set by hand here (1.60): no micromanaging.
            if (kind == Kind.TASK) {
                Spacer(Modifier.height(14.dp))
                // One that repeats: today's times, each ticked on its own (1.71) — a "Feito" there never stayed lit.
                val times = rememberTaskTimes(e)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CategoryLine(e)
                    if (times.isEmpty()) {
                        // Done or not, here too (the circle in the lists does the same).
                        com.villamediana.novelo.ui.components.Pill(
                            t(R.string.status_done), selected = e.statusEnum == Status.DONE,
                            onClick = { scope.launch { lib.toggleDone(e.id) } }, modifier = Modifier.testTag("entry-done"),
                        )
                    } else times.forEach { (at, label, state) ->
                        // One let go (swiped to the left in 1.81.0; the swipe is paused since 1.81.1) is here too, said so: a tap brings it back.
                        if (state == null) com.villamediana.novelo.ui.components.Pill(
                            label + " · " + t(R.string.time_skipped), selected = false,
                            onClick = { scope.launch { lib.skipTime(e.id, at, skip = false) } },
                            modifier = Modifier.testTag("entry-skipped-$at"),
                        ) else com.villamediana.novelo.ui.components.Pill(
                            (if (state) "✓ " else "") + label, selected = state,
                            onClick = { scope.launch { lib.toggleTime(e.id, at) } },
                            modifier = Modifier.semantics { contentDescription = label + " · " + t(if (state) R.string.status_done else R.string.status_todo) }.testTag("entry-time-$at"),
                        )
                    }
                }
            }

            // The diary: the day's photos first, then its text on a stitched page in the serif.
            if (diary) DayPhotos(e, side = 24.dp)
            Spacer(Modifier.height(18.dp))
            val page = RoundedCornerShape(24.dp)
            val bodyStyle = if (diary) NoveloText.Diary else MaterialTheme.typography.bodyLarge
            // Something sensitive not shown yet: the text and what goes with it blurred together, and
            // one "Toque pra ver" in the middle of all of it (the whole of it is the place to tap).
            Box(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    // A long note: what was understood, in points, above its text (1.80).
                    if (kind == Kind.NOTE) NotePoints(e.summary, hidden = !revealed)
                    Box(
                        Modifier.fillMaxWidth().then(
                            if (diary) Modifier.clip(page).background(NoveloColors.Surface).stitched(page, StitchColor, inset = 8.dp).padding(horizontal = 22.dp, vertical = 22.dp)
                            else Modifier,
                        ),
                    ) {
                        val blurred = !revealed && Build.VERSION.SDK_INT >= 31
                        Box(if (blurred) Modifier.blur(10.dp) else Modifier) {
                            val l = live
                            if ((l?.body?.text ?: body).isEmpty()) Text(t(R.string.details_hint), style = bodyStyle, color = NoveloColors.TextFaint)
                            if (l != null && (revealed || Build.VERSION.SDK_INT >= 31)) LiveField(
                                l, com.villamediana.novelo.social.Shares.BODY, bodyStyle.copy(color = NoveloColors.Text), SolidColor(NoveloColors.Accent),
                                Modifier.fillMaxWidth().testTag("entry-body"), readOnly = !revealed,
                            ) else BasicTextField(
                                value = if (!revealed && Build.VERSION.SDK_INT < 31) "••••••••" else body,
                                onValueChange = { if (revealed) body = it },
                                readOnly = !revealed,
                                textStyle = bodyStyle.copy(color = NoveloColors.Text),
                                cursorBrush = SolidColor(NoveloColors.Accent),
                                modifier = Modifier.fillMaxWidth().testTag("entry-body"),
                            )
                        }
                    }
                    // The day's photos live in the day's diary (above its text); an item's, under its text.
                    if (!diary) EntryPhotos(e, side = 24.dp, hidden = !revealed, onReveal = reveal)
                    // Its files (on the day's diary, the day's too): a line each, a tap opens it.
                    EntryFiles(e, hidden = !revealed, onReveal = reveal)
                    // A sound kept with it (a melody she sang): to hear again.
                    EntrySounds(e)
                }
                if (!revealed) {
                    Box(Modifier.matchParentSize().clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = reveal))
                    TapToSee(Modifier.align(Alignment.Center), reveal)
                }
            }

            if (kind == Kind.TASK && (hasSteps || addingStep)) {
                // On the app's own scope: leaving the page never loses what was just written (it is kept as she goes).
                val keep = graph.scope
                StepsBlock(
                    e,
                    focusNew = addingStep && !hasSteps,
                    onToggle = { i -> keep.launch { lib.toggleStep(e.id, i) } },
                    onAdd = { t -> keep.launch { lib.addStep(e.id, t) } },
                    onRemove = { i -> keep.launch { lib.removeStep(e.id, i) } },
                    onMove = { from, to -> keep.launch { lib.moveStep(e.id, from, to) } },
                    onEdit = { i, text -> keep.launch { lib.editStep(e.id, i, text) } },
                )
            }

            DatesBlock(
                e,
                onDue = { at, t -> graph.scope.launch { lib.setDue(e.id, at, t) } },
                onRemind = { at, rule, alarm -> graph.scope.launch { lib.setReminder(e.id, at, rule, alarm) } },
                onAddStep = if (kind == Kind.TASK && !hasSteps && !addingStep) ({ addingStep = true }) else null,
            )

            // What was said stays folded: it is the source, not the thing kept.
            capture?.takeIf { it.source != com.villamediana.novelo.data.Capture.FILE }?.transcript?.takeIf { it.isNotBlank() }?.let { said ->
                Row(
                    Modifier.padding(top = 18.dp).clip(RoundedCornerShape(10.dp)).clickable { showSaid = !showSaid }.padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        when (capture?.source) { "photo" -> t(R.string.said_photo); com.villamediana.novelo.data.Capture.TEXT -> t(R.string.said_typed); else -> t(R.string.said_spoken) },
                        style = MaterialTheme.typography.labelLarge,
                        color = NoveloColors.TextMuted,
                    )
                    Icon(
                        NoveloIcons.Chevron, null, tint = NoveloColors.TextFaint,
                        modifier = Modifier.padding(start = 4.dp).size(16.dp).graphicsLayer { rotationZ = if (showSaid) 90f else 0f },
                    )
                }
                AnimatedVisibility(showSaid, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Text(
                        "“" + said.trim() + "”",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NoveloColors.TextMuted,
                        modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(16.dp)).background(NoveloColors.Surface2).padding(14.dp),
                    )
                }
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}

/**
 * A task that repeats, its times to tick on its page: today's (done or not, or let go — null) and, before them,
 * the last ones of days before still not done (said with their day). Empty: it doesn't repeat, or has none today.
 */
@Composable
private fun rememberTaskTimes(e: Entry): List<Triple<Long, String, Boolean?>> {
    val now = com.villamediana.novelo.ui.meds.rememberNow()
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return remember(e, today) {
        if (!com.villamediana.novelo.remind.Repeat.repeats(e) || e.statusEnum == Status.DONE) return@remember emptyList()
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val all = com.villamediana.novelo.remind.Repeat.timesOf(e, end, zone)
        val before = all.filter { it.first < start && !it.second }.takeLast(MISSED_SHOWN).map { (at, _) -> Triple<Long, String, Boolean?>(at, Dates.dayTime(at, zone), false) }
        val skipped = com.villamediana.novelo.remind.Repeat.skippedOf(e).filter { it in start until end }.map { Triple<Long, String, Boolean?>(it, Dates.time(it, zone), null) }
        before + (all.filter { it.first >= start }.map { (at, done) -> Triple<Long, String, Boolean?>(at, Dates.time(at, zone), done) } + skipped).sortedBy { it.first }
    }
}

/** The times of days before not done shown on a task's page (the rest are in Hoje › Atrasadas). */
private const val MISSED_SHOWN = 3

@Composable
private fun StepsBlock(e: Entry, focusNew: Boolean, onToggle: (Int) -> Unit, onAdd: (String) -> Unit, onRemove: (Int) -> Unit, onMove: (Int, Int) -> Unit = { _, _ -> }, onEdit: (Int, String) -> Unit = { _, _ -> }) {
    val steps = remember(e.steps) { Steps.read(e.steps) }
    var adding by remember(e.id) { mutableStateOf("") }
    val newStep = remember { FocusRequester() }
    LaunchedEffect(focusNew) { if (focusNew) runCatching { newStep.requestFocus() } }
    val haptics = LocalHapticFeedback.current
    // A new step is kept as it is written (no button, no Enter needed): the first pause makes it, the next ones
    // write it again; emptied, it goes. [pending]: its place among the steps while it is still being written
    // (it shows in the field, not twice in the list); Enter closes it and starts the next one.
    var pending by remember(e.id) { mutableStateOf<Int?>(null) }
    var saved by remember(e.id) { mutableStateOf("") }
    val stepCount by androidx.compose.runtime.rememberUpdatedState(steps.size)
    fun keep(text: String) {
        val t = text.trim()
        val at = pending
        when {
            t.isEmpty() -> if (at != null) { onRemove(at); pending = null; saved = "" }
            at == null -> { pending = stepCount; saved = t; onAdd(t) }
            t != saved -> { saved = t; onEdit(at, t) }
        }
    }
    LaunchedEffect(adding) { delay(STEP_PAUSE_MS); keep(adding) }
    val latest by androidx.compose.runtime.rememberUpdatedState(adding)
    DisposableEffect(e.id) { onDispose { keep(latest) } }
    SectionLabel(if (steps.isEmpty()) t(R.string.steps) else t(R.string.steps_count, steps.count { it.done }, steps.size))
    if (steps.isNotEmpty()) {
        val frac = steps.count { it.done }.toFloat() / steps.size
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(NoveloColors.Surface2)) {
            Box(Modifier.fillMaxWidth(frac).height(4.dp).clip(CircleShape).background(NoveloColors.Accent))
        }
        Spacer(Modifier.height(6.dp))
    }
    // The circle ticks it; holding it drags it to another place; a tap on the words writes them again right
    // where the finger was (left empty, the step goes).
    var editing by remember(e.id) { mutableStateOf<Int?>(null) }
    var editingAt by remember(e.id) { mutableStateOf(0) }
    val indexed = remember(steps, pending) { steps.mapIndexed { i, s -> i to s }.filter { (i, _) -> i != pending } }
    sh.calvin.reorderable.ReorderableColumn(
        list = indexed,
        onSettle = { from, to -> if (from != to) onMove(indexed[from].first, indexed[to].first) },
        onMove = { haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) },
    ) { _, (i, s), dragging ->
        // By its place only: a step written again (as she types) stays the same row, the cursor where it is.
        androidx.compose.runtime.key(i) {
            ReorderableItem {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .graphicsLayer { if (dragging) { scaleX = 1.02f; scaleY = 1.02f } }
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (dragging) NoveloColors.Surface else androidx.compose.ui.graphics.Color.Transparent)
                        .longPressDraggableHandle(onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) })
                        .testTag("step-$i"),
                ) {
                    CheckCircle(s.done, NoveloColors.Accent, onClick = { onToggle(i) }, size = 20.dp)
                    if (editing == i) {
                        StepEditor(
                            s.text, editingAt,
                            onChange = { text -> if (text.isNotBlank() && text.trim() != s.text) onEdit(i, text.trim()) },
                            onDone = { text -> editing = null; if (text.isBlank()) onRemove(i) else if (text.trim() != s.text) onEdit(i, text.trim()) },
                        )
                    } else {
                        var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
                        val edit = t(R.string.step_edit)
                        Text(
                            s.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (s.done) NoveloColors.TextMuted else NoveloColors.Text,
                            textDecoration = if (s.done) TextDecoration.LineThrough else null,
                            onTextLayout = { layout = it },
                            modifier = Modifier
                                .weight(1f)
                                .pointerInput(i, s.text) {
                                    detectTapGestures { at ->
                                        // Where the finger was, in the words (the padding around them counted out).
                                        val inText = at - androidx.compose.ui.geometry.Offset(STEP_PAD_START.toPx(), STEP_PAD_V.toPx())
                                        editingAt = layout?.getOffsetForPosition(inText)?.coerceIn(0, s.text.length) ?: s.text.length
                                        editing = i
                                    }
                                }
                                .semantics {
                                    contentDescription = s.text + " · " + t(R.string.step_move)
                                    onClick(label = edit) { editingAt = s.text.length; editing = i; true }
                                }
                                .padding(start = STEP_PAD_START, top = STEP_PAD_V, bottom = STEP_PAD_V),
                        )
                    }
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp, top = 2.dp)) {
        Icon(NoveloIcons.Plus, null, tint = NoveloColors.TextFaint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Box(Modifier.weight(1f).padding(vertical = 10.dp)) {
            if (adding.isEmpty()) Text(t(R.string.step_new), style = MaterialTheme.typography.bodyLarge, color = NoveloColors.TextFaint)
            var had by remember { mutableStateOf(false) }
            BasicTextField(
                value = adding,
                onValueChange = { v ->
                    // Enter: this one is done, and the next one starts here.
                    if (v.endsWith("\n")) { keep(v); pending = null; saved = ""; adding = "" } else adding = v
                },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = NoveloColors.Text),
                cursorBrush = SolidColor(NoveloColors.Accent),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(newStep)
                    // Leaving the field keeps what is in it at once.
                    .onFocusChanged { f -> if (f.isFocused) had = true else if (had) keep(adding) }
                    .testTag("step-new"),
            )
        }
    }
}

/** How long a pause in the writing is before it is kept. */
private const val STEP_PAUSE_MS = 600L
private val STEP_PAD_START = 10.dp
private val STEP_PAD_V = 8.dp

/**
 * A step's words, written again in place, the cursor where she tapped ([at]): kept as she writes
 * ([onChange], a beat after each pause), done with the keyboard's action or when it loses the focus.
 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.StepEditor(text: String, at: Int, onChange: (String) -> Unit, onDone: (String) -> Unit) {
    var value by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(at.coerceIn(0, text.length)))) }
    val focus = remember { FocusRequester() }
    var had by remember { mutableStateOf(false) }
    // Once: the keyboard's action closes it, and the focus it then loses must not say it again.
    var finished by remember { mutableStateOf(false) }
    val finish: (String) -> Unit = { text -> if (!finished) { finished = true; onDone(text) } }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(value.text) { delay(STEP_PAUSE_MS); if (!finished) onChange(value.text) }
    BasicTextField(
        value = value,
        onValueChange = { v -> if (v.text.endsWith("\n")) finish(v.text.trim()) else value = v },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = NoveloColors.Text),
        cursorBrush = SolidColor(NoveloColors.Accent),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { finish(value.text) }),
        singleLine = true,
        modifier = Modifier
            .weight(1f)
            .padding(start = STEP_PAD_START, top = STEP_PAD_V, bottom = STEP_PAD_V)
            .focusRequester(focus)
            .onFocusChanged { f -> if (f.isFocused) had = true else if (had) finish(value.text) }
            .testTag("step-editor"),
    )
}

@Composable
private fun DatesBlock(e: Entry, onDue: (Long?, Boolean) -> Unit, onRemind: (Long?, com.villamediana.novelo.remind.Repeat?, Boolean?) -> Unit, onAddStep: (() -> Unit)?) {
    var setting by remember(e.id) { mutableStateOf(false) }
    if (setting) ReminderSheet(
        e,
        // Kept as it is set: the sheet stays open until she lets it go.
        onSave = { at, rule, alarm -> onRemind(at, rule, alarm) },
        onRemove = { setting = false; onRemind(null, null, null) },
        onDismiss = { setting = false },
    )
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    fun pick(initial: Long?, withTime: Boolean, done: (Long, Boolean) -> Unit) {
        val start = initial?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: java.time.ZonedDateTime.now(zone).plusHours(1)
        DatePickerDialog(context, { _, y, m, d ->
            val date = LocalDate.of(y, m + 1, d)
            if (!withTime) {
                done(date.atStartOfDay(zone).toInstant().toEpochMilli(), false)
            } else {
                TimePickerDialog(context, { _, h, min ->
                    done(date.atTime(LocalTime.of(h, min)).atZone(zone).toInstant().toEpochMilli(), true)
                }, start.hour, start.minute, true).show()
            }
        }, start.year, start.monthValue - 1, start.dayOfMonth).show()
    }
    Spacer(Modifier.height(24.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Unset: just the icon (calendar, bell, list). Set: the icon and when, with an × to take it off.
        if (e.kindEnum == Kind.TASK) {
            DateChip(
                icon = NoveloIcons.Calendar,
                label = Dates.due(e),
                name = t(R.string.due),
                onClick = { pick(e.dueAt, withTime = false) { at, t -> onDue(at, t) } },
                onClear = { onDue(null, false) },
            )
        }
        val remind = e.remindAt?.takeIf { it > System.currentTimeMillis() }
        // A reminder is a task's; a diary or a note shows one only when it already has it (to see it, or take it off).
        // When it comes back, the rule says it ("seg e qua às 08:00"); otherwise the day and the hour.
        val rule = com.villamediana.novelo.remind.Repeat.read(e.repeat)
        if (e.kindEnum == Kind.TASK || remind != null) DateChip(
            // Set and ringing as an alarm: the alarm clock; otherwise the bell.
            icon = if (remind != null && e.alarm) NoveloIcons.Alarm else NoveloIcons.Bell,
            label = remind?.let { rule?.describe() ?: Dates.dayTime(it) },
            name = t(R.string.reminder),
            onClick = { setting = true },
            onClear = { onRemind(null, null, null) },
        )
        if (onAddStep != null) DateChip(icon = NoveloIcons.Steps, label = null, name = t(R.string.steps), onClick = onAddStep, onClear = {})
        // "Hoje" by hand (1.83): a task not in Hoje by its dates goes there today, its due day untouched.
        val now = System.currentTimeMillis()
        if (e.isOpenTask && (e.myDay != null || !com.villamediana.novelo.ui.home.inHojeByDate(e, now, zone))) {
            val keep = com.villamediana.novelo.NoveloApplication.graph
            com.villamediana.novelo.ui.home.MyDayChip(e, now, zone, { x, on -> keep.scope.launch { keep.library.setMyDay(x.id, on) } }, Modifier.align(Alignment.CenterVertically))
        }
    }
    e.checkInAt?.takeIf { it > System.currentTimeMillis() && e.isOpenTask }?.let {
        Spacer(Modifier.height(8.dp))
        Text(t(R.string.checkin_will_ask, Dates.dayTime(it)), style = MaterialTheme.typography.bodySmall, color = NoveloColors.TextFaint)
    }
}

@Composable
private fun DateChip(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String?, name: String, onClick: () -> Unit, onClear: () -> Unit) {
    val set = label != null
    Row(
        Modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(if (set) NoveloColors.Surface else NoveloColors.Surface2)
            .clickable(onClick = onClick)
            .semantics { contentDescription = if (set) "$name: $label" else name }
            .padding(start = if (set) 12.dp else 11.dp, end = if (set) 4.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (set) NoveloColors.Accent else NoveloColors.TextMuted, modifier = Modifier.size(18.dp))
        // Not set yet: its name beside the icon, quiet (a bell alone said nothing).
        if (!set) {
            Spacer(Modifier.width(6.dp))
            Text(name, style = MaterialTheme.typography.labelLarge, color = NoveloColors.TextMuted)
        }
        if (set) {
            Spacer(Modifier.width(8.dp))
            Text(label!!, style = MaterialTheme.typography.labelLarge, color = NoveloColors.Text)
            Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onClear), contentAlignment = Alignment.Center) {
                Icon(NoveloIcons.Close, t(R.string.take_out), tint = NoveloColors.TextFaint, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** "quarta-feira, 11 de novembro" (and the year when it is not this one). */
private fun diaryDay(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val d = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    val pattern = t(if (d.year == LocalDate.now(zone).year) R.string.fmt_weekday_day_month else R.string.fmt_weekday_day_month_year)
    return d.format(java.time.format.DateTimeFormatter.ofPattern(pattern, com.villamediana.novelo.ui.components.PT))
}

/** "Toque pra ver": one pill in the middle of what is hidden, the lock and the words in the accent, a seam around. */
@Composable
private fun TapToSee(modifier: Modifier, onClick: () -> Unit) {
    val shape = CircleShape
    Row(
        modifier
            .clip(shape)
            .background(NoveloColors.Surface)
            .stitched(shape, NoveloColors.Accent.copy(alpha = 0.55f), inset = 4.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .semantics { contentDescription = "tap-to-see" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(NoveloIcons.Lock, null, tint = NoveloColors.Accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(t(R.string.tap_to_see), style = MaterialTheme.typography.labelLarge, color = NoveloColors.Accent)
    }
}

/**
 * Whether doing something to an item asks the phone's lock first: only a sensitive one, only when
 * she asked for the lock (and the phone has one), and only while it is still hidden — unless
 * [always] (taking it out of sensitive asks even when it is open).
 */
internal fun needsLock(sensitive: Boolean, always: Boolean, revealed: Boolean, lockOn: Boolean, phoneHasLock: Boolean): Boolean =
    sensitive && lockOn && phoneHasLock && (always || !revealed)
