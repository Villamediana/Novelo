package com.villamediana.novelo.mind

import android.content.SharedPreferences
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.NoveloDatabase
import com.villamediana.novelo.remind.Repeat
import com.villamediana.novelo.settings.Lang
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * One thing worth doing soon (Hoje › "Vale adiantar", 1.82): a task — or one of its steps ([step], its words) —
 * and why now, in a few words.
 */
@Serializable
data class Tip(val entryId: Long, val step: String? = null, val why: String) {
    /** What tells it from another (hidden by hand: not shown again today). */
    val key: String get() = "$entryId|${step.orEmpty()}"
}

/**
 * "Vale adiantar" (Miguel, 1.82): besides what has a day, what is worth doing now so it doesn't hold up her plans —
 * a step with no day of something whose day is coming, what needs time ahead (ordering, booking, a document),
 * what unblocks other things. The model that thinks looks at her open tasks and the moment, and points to at most
 * [MAX_TIPS]. Kept cheap: asked when Hoje opens and today has no answer yet; again only when the tasks changed,
 * [MIN_GAP_MS] after the last time, and never more than [MAX_A_DAY] times a day. Off in Ajustes ([on]), offline, or
 * with no intelligence ready: nothing is asked, nothing shows. What she hides stays hidden today.
 */
class Advisor(
    private val db: NoveloDatabase,
    private val thinking: Thinker,
    private val prefs: SharedPreferences,
    private val on: () -> Boolean = { true },
    private val online: () -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val lang: () -> String = { Lang.current.label },
) {
    @Serializable
    private data class State(
        /** The day (epoch day) these are of: a new day starts over. */
        val day: Long = 0,
        /** What the open tasks were when it asked (a change is a reason to ask again). */
        val print: String = "",
        val asked: Long = 0,
        val calls: Int = 0,
        val tips: List<Tip> = emptyList(),
        val hidden: Set<String> = emptySet(),
    )

    private val lock = Mutex()
    private val _tips = MutableStateFlow(visible(load()))

    /** Today's, without the ones she hid (the screen keeps only those still open). */
    val tips: StateFlow<List<Tip>> = _tips

    /** Hoje opened: asks the model when it is time to (see the class); anything that fails just leaves it as it was. */
    suspend fun refresh() = lock.withLock {
        try {
            ask()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    private suspend fun ask() {
        if (!on()) { _tips.value = emptyList(); return }
        val now = clock()
        val z = zone()
        val today = Instant.ofEpochMilli(now).atZone(z).toLocalDate().toEpochDay()
        var s = load().let { if (it.day == today) it else State(day = today) }
        // Only what isn't in Hoje already (it would only repeat what she sees there) — and fewer words to send.
        val open = db.entries().openTasks().filterNot { Repeat.repeats(it) || inHoje(it, now, z) }
        val print = print(open)
        val time = s.asked == 0L || (s.print != print && now - s.asked >= MIN_GAP_MS)
        if (open.isEmpty() || !time || s.calls >= MAX_A_DAY || (thinking.needsNet() && !online())) {
            save(s)
            _tips.value = visible(s)
            return
        }
        // Counted before it goes: one that fails isn't asked again at every opening of Hoje.
        s = s.copy(print = print, asked = now, calls = s.calls + 1)
        save(s)
        val answer = thinking.answer(SYSTEM.replace("{lang}", lang()), context(open, now, z, lang()))
        s = s.copy(tips = parse(answer, open))
        save(s)
        _tips.value = visible(s)
    }

    /** She hid [tip]: not shown again today. */
    fun hide(tip: Tip) = hide(listOf(tip))

    /** She hid them all ("ocultar por hoje"). */
    fun hideAll() = hide(_tips.value)

    private fun hide(list: List<Tip>) {
        val s = load()
        val next = s.copy(hidden = s.hidden + list.map { it.key })
        save(next)
        _tips.value = visible(next)
    }

    private fun visible(s: State): List<Tip> {
        val today = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate().toEpochDay()
        return if (s.day != today || !on()) emptyList() else s.tips.filter { it.key !in s.hidden }
    }

    private fun load(): State = runCatching { json.decodeFromString(State.serializer(), prefs.getString(KEY, null) ?: return State()) }.getOrDefault(State())

    private fun save(s: State) { prefs.edit().putString(KEY, json.encodeToString(State.serializer(), s)).apply() }

    companion object {
        const val MAX_TIPS = 3
        /** Asked again (the tasks changed) no sooner than this after the last time… */
        const val MIN_GAP_MS = 3 * 60 * 60_000L
        /** …and at most this many times a day. */
        const val MAX_A_DAY = 3
        private const val MAX_TASKS = 40
        private const val KEY = "state"
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val PT = Locale.forLanguageTag("pt-BR")
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        val SYSTEM: String = """
Você é o Novelo, a memória externa de uma pessoa. Olhando as tarefas abertas dela e o momento de AGORA, aponte o que vale ela adiantar: o que, se ficar pra depois, atrasa ou atrapalha os planos dela.
- O que precisa de antecedência pra algo que tem data: encomendar, reservar, comprar, pedir, agendar, mandar um documento, avisar alguém. Pense no tempo que essas coisas costumam levar.
- Uma etapa ainda sem data de uma tarefa que tem data, quando o tempo que ela costuma levar pede começar logo — mesmo que a data ainda esteja a semanas.
- O que destrava outras coisas.
As tarefas que já estão no Hoje dela (de hoje, atrasadas, em andamento, dos próximos dias) não vêm aqui: ela já as vê. Não aponte o que pode esperar sem prejuízo. No máximo 3, o mais importante primeiro. Se nada pede pressa agora, a lista fica vazia: melhor não dizer nada do que inventar urgência.
Responda só com um objeto JSON: {"tips": [{"id": 12, "step": "o texto exato de uma etapa dela, quando a dica é essa etapa", "why": "por que agora"}]}
- id: o de uma das TAREFAS ABERTAS FORA DO HOJE.
- step: só quando a dica é uma etapa que já está na tarefa; senão, de fora.
- why: até 12 palavras, em {lang}, sem repetir o título, dizendo o motivo de tempo (por exemplo: "a reunião é segunda e isso leva uns dias").
""".trim()

        /**
         * What the model sees: the language and the open tasks out of Hoje (their days, reminders, steps and the start
         * of their text), and the moment last — what changes least first, so a server that caches the start of the
         * prompt reuses as much as it can (the instructions are always the same).
         */
        fun context(open: List<Entry>, now: Long, zone: ZoneId, lang: String = Brain.DEFAULT_LANG): String = buildString {
            append("IDIOMA DO APP: ").append(lang).append("\n\n")
            append("TAREFAS ABERTAS FORA DO HOJE:\n")
            open.take(MAX_TASKS).forEach { append(Brain.line(it, zone, now, long = true)).append('\n') }
            val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
            append("\nAGORA: ").append(at.dayOfWeek.getDisplayName(TextStyle.FULL, PT)).append(", ").append(at.format(STAMP)).append(" (").append(zone.id).append(")\n")
        }

        /**
         * Whether a task is in Hoje already (see sectionsFor): late, today's, in progress, of the next days
         * ([com.villamediana.novelo.ui.library.UPCOMING_DAYS]) or put there by hand. "Vale adiantar" never repeats those.
         */
        fun inHoje(e: Entry, now: Long, zone: ZoneId): Boolean {
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val ahead = today.plusDays(1L + com.villamediana.novelo.ui.library.UPCOMING_DAYS).atStartOfDay(zone).toInstant().toEpochMilli()
            return Repeat.repeats(e) || e.statusEnum == com.villamediana.novelo.data.Status.DOING || e.inMyDay(start, end) ||
                (e.dueAt != null && e.dueAt < ahead) || (e.remindAt != null && e.remindAt < ahead)
        }

        /** What the open tasks are now, in short: a change (a new one, a day, a step ticked) is a reason to ask again. */
        fun print(open: List<Entry>): String =
            open.sortedBy { it.id }.joinToString(";") { "${it.id}:${it.dueAt}:${it.remindAt}:${it.status}:${Steps.read(it.steps).joinToString("") { s -> if (s.done) "1" else "0" }}" }.hashCode().toString()

        /**
         * The model's answer → at most [MAX_TIPS] tips about [open] tasks: a step only when it is one of the task's
         * open steps (its own words kept); one that doesn't match points to the task; no reason, no tip.
         */
        fun parse(answer: String, open: List<Entry>): List<Tip> {
            val start = answer.indexOf('{')
            val end = answer.lastIndexOf('}')
            if (start < 0 || end <= start) return emptyList()
            val root = runCatching { json.parseToJsonElement(answer.substring(start, end + 1)) as? JsonObject }.getOrNull() ?: return emptyList()
            val list = root["tips"] as? JsonArray ?: return emptyList()
            val byId = open.associateBy { it.id }
            fun text(o: JsonObject, k: String) = runCatching { o[k]?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            return list.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val id = text(o, "id")?.removePrefix("#")?.toLongOrNull() ?: return@mapNotNull null
                val e = byId[id] ?: return@mapNotNull null
                val why = text(o, "why")?.take(140) ?: return@mapNotNull null
                val asked = text(o, "step")
                val step = asked?.let { a -> Steps.read(e.steps).firstOrNull { !it.done && Steps.same(a, it.text) }?.text }
                Tip(id, step, why)
            }.distinctBy { it.key }.take(MAX_TIPS)
        }
    }
}
