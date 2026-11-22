package com.villamediana.novelo.mind

import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.Kind
import com.villamediana.novelo.data.Status
import com.villamediana.novelo.data.Step
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** A number the model may write with words around it ("remédio#3", "8h"): its first number; none, null. */
private fun firstNumber(e: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement {
    val p = e as? kotlinx.serialization.json.JsonPrimitive ?: return kotlinx.serialization.json.JsonNull
    if (p is kotlinx.serialization.json.JsonNull) return p
    val n = Regex("""\d+""").find(p.content)?.value?.toLongOrNull() ?: return kotlinx.serialization.json.JsonNull
    return kotlinx.serialization.json.JsonPrimitive(n)
}

object MedId : kotlinx.serialization.json.JsonTransformingSerializer<Long?>(kotlinx.serialization.serializer<Long?>()) {
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement) = firstNumber(element)
}

/** Medicine numbers to show ("remédio#3", "#3", 3): each one's number. */
object MedIds : kotlinx.serialization.json.JsonTransformingSerializer<List<Long>>(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<Long>())) {
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement {
        val list = (element as? kotlinx.serialization.json.JsonArray) ?: if (element is kotlinx.serialization.json.JsonNull) kotlinx.serialization.json.JsonArray(emptyList()) else kotlinx.serialization.json.JsonArray(listOf(element))
        return kotlinx.serialization.json.JsonArray(list.map(::firstNumber).filter { it !is kotlinx.serialization.json.JsonNull })
    }
}

object Hours : kotlinx.serialization.json.JsonTransformingSerializer<Int?>(kotlinx.serialization.serializer<Int?>()) {
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement) = firstNumber(element)
}

/** Days of the week as numbers (1 = Monday) or names ("seg", "segunda", "monday", "lunes"); one alone is a list of it. */
object WeekDays : kotlinx.serialization.json.JsonTransformingSerializer<List<Int>?>(kotlinx.serialization.serializer<List<Int>?>()) {
    private val names = listOf(
        listOf("seg", "mon", "lun"), listOf("ter", "tue", "mar"), listOf("qua", "wed", "mie", "mié"), listOf("qui", "thu", "jue"),
        listOf("sex", "fri", "vie"), listOf("sab", "sáb", "sat"), listOf("dom", "sun"),
    )
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement {
        if (element is kotlinx.serialization.json.JsonNull) return element
        val list = (element as? kotlinx.serialization.json.JsonArray) ?: kotlinx.serialization.json.JsonArray(listOf(element))
        return kotlinx.serialization.json.JsonArray(list.mapNotNull { e ->
            val text = (e as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.lowercase() ?: return@mapNotNull null
            val n = text.toIntOrNull() ?: names.indexOfFirst { group -> group.any { text.startsWith(it) } }.takeIf { it >= 0 }?.plus(1)
            n?.takeIf { it in 1..7 }?.let { kotlinx.serialization.json.JsonPrimitive(it) }
        })
    }
}

/** A list the model may also write as one value ("search": "currículo"): read as a list of it. */
object Strings : kotlinx.serialization.json.JsonTransformingSerializer<List<String>>(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>())) {
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement) = oneOrMany(element)
}

/**
 * A note's points as the model may write them: a list, one text with a point per line, or with some
 * shape ({"assunto": "Festa", "pontos": ["…"]} → "Festa: …"): always texts, never a reason for the
 * whole answer to be lost.
 */
object Points : kotlinx.serialization.json.JsonTransformingSerializer<List<String>>(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>())) {
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement =
        kotlinx.serialization.json.JsonArray(flat(element).map { kotlinx.serialization.json.JsonPrimitive(it) })

    private fun flat(e: kotlinx.serialization.json.JsonElement): List<String> = when (e) {
        is kotlinx.serialization.json.JsonNull -> emptyList()
        is kotlinx.serialization.json.JsonPrimitive -> listOf(e.content)
        is kotlinx.serialization.json.JsonArray -> e.flatMap(::flat)
        is kotlinx.serialization.json.JsonObject -> {
            val head = e.values.filter { it is kotlinx.serialization.json.JsonPrimitive && it !is kotlinx.serialization.json.JsonNull }
                .map { (it as kotlinx.serialization.json.JsonPrimitive).content.trim() }.filter { it.isNotEmpty() }.joinToString(": ")
            val inner = e.values.filter { it is kotlinx.serialization.json.JsonArray || it is kotlinx.serialization.json.JsonObject }.flatMap(::flat)
            when {
                inner.isEmpty() -> listOf(head).filter { it.isNotEmpty() }
                head.isEmpty() -> inner
                else -> inner.map { "$head: $it" }
            }
        }
    }
}

/**
 * The steps to show under each task shown ("show_steps"), however the model writes them: {"12": ["a", "b"]},
 * {"12": "a"}, or [{"id": 12, "steps": ["a"]}] — always id → texts; anything else, none.
 */
object StepsShown : kotlinx.serialization.json.JsonTransformingSerializer<Map<String, List<String>>>(
    kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>())),
) {
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement {
        fun texts(e: kotlinx.serialization.json.JsonElement?): kotlinx.serialization.json.JsonArray = kotlinx.serialization.json.JsonArray(
            when (e) {
                is kotlinx.serialization.json.JsonArray -> e.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p !is kotlinx.serialization.json.JsonNull } }
                is kotlinx.serialization.json.JsonNull, null -> emptyList()
                is kotlinx.serialization.json.JsonPrimitive -> listOf(e)
                else -> emptyList()
            }.map { kotlinx.serialization.json.JsonPrimitive(it.content) },
        )
        val pairs = when (element) {
            is kotlinx.serialization.json.JsonObject -> element.entries.map { (k, v) -> k to texts(v) }
            is kotlinx.serialization.json.JsonArray -> element.mapNotNull { o ->
                val obj = o as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val id = (obj["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
                id to texts(obj["steps"])
            }
            else -> emptyList()
        }
        return kotlinx.serialization.json.JsonObject(pairs.mapNotNull { (k, v) -> Regex("""\d+""").find(k)?.value?.let { it to v } }.toMap())
    }
}

/**
 * What answers, in its order ("show", 1.83.2): a whole item (12, "12") or one step of a task alone ({"id": 12, "step":
 * "…"}, or several: "steps": […]). Anything else is left out — never a reason for the whole answer to be lost.
 */
object ShowRefs : kotlinx.serialization.json.JsonTransformingSerializer<List<ShowRef>>(kotlinx.serialization.builtins.ListSerializer(ShowRef.serializer())) {
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement {
        fun id(e: kotlinx.serialization.json.JsonElement?): Long? {
            val p = e as? kotlinx.serialization.json.JsonPrimitive ?: return null
            if (p is kotlinx.serialization.json.JsonNull) return null
            val t = p.content.trim().removePrefix("#")
            return if (p.isString) t.takeIf { DIGITS.matches(it) }?.toLongOrNull() else t.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
        }
        fun ref(id: Long, step: String? = null) = kotlinx.serialization.json.JsonObject(
            buildMap { put("id", kotlinx.serialization.json.JsonPrimitive(id)); if (step != null) put("step", kotlinx.serialization.json.JsonPrimitive(step)) },
        )
        val items = (element as? kotlinx.serialization.json.JsonArray) ?: if (element is kotlinx.serialization.json.JsonNull) kotlinx.serialization.json.JsonArray(emptyList()) else kotlinx.serialization.json.JsonArray(listOf(element))
        return kotlinx.serialization.json.JsonArray(
            items.flatMap { e ->
                if (e is kotlinx.serialization.json.JsonObject) {
                    val n = id(e["id"]) ?: return@flatMap emptyList()
                    val one = (e["step"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
                    val many = (e["steps"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.takeIf { s -> s.isNotEmpty() } }.orEmpty()
                    val steps = listOfNotNull(one) + many
                    if (steps.isEmpty()) listOf(ref(n)) else steps.map { ref(n, it) }
                } else listOfNotNull(id(e)?.let { ref(it) })
            },
        )
    }

    private val DIGITS = Regex("""-?\d+""")
}

/** One thing an answer shows: an item whole ([step] null), or one step of a task, alone. */
@Serializable
data class ShowRef(val id: Long, val step: String? = null)

/** The same for ids ("show": 12). */
object Longs : kotlinx.serialization.json.JsonTransformingSerializer<List<Long>>(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<Long>())) {
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement) = oneOrMany(element)
}

/**
 * Which of the photos or files she sent are an item's: their numbers ("photos": [1, 3]); true is all
 * of them (0), false or nothing is none. Anything else in the list is left out.
 */
object Picks : kotlinx.serialization.json.JsonTransformingSerializer<List<Int>>(kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<Int>())) {
    override fun transformDeserialize(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement {
        fun one(e: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonPrimitive? {
            val p = e as? kotlinx.serialization.json.JsonPrimitive ?: return null
            if (p is kotlinx.serialization.json.JsonNull) return null
            if (!p.isString && (p.content == "true" || p.content == "false")) return if (p.content == "true") kotlinx.serialization.json.JsonPrimitive(ALL) else null
            return p.content.trim().toIntOrNull()?.takeIf { it >= 1 }?.let { kotlinx.serialization.json.JsonPrimitive(it) }
        }
        val items = if (element is kotlinx.serialization.json.JsonArray) element.mapNotNull(::one) else listOfNotNull(one(element))
        return kotlinx.serialization.json.JsonArray(items.distinct())
    }

    /** "All of them" (true). */
    const val ALL = 0
}

private fun oneOrMany(e: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (e) {
    is kotlinx.serialization.json.JsonArray -> kotlinx.serialization.json.JsonArray(e.filter { it !is kotlinx.serialization.json.JsonNull })
    is kotlinx.serialization.json.JsonNull -> kotlinx.serialization.json.JsonArray(emptyList())
    else -> kotlinx.serialization.json.JsonArray(listOf(e))
}

/** What the model decided to do with one thing said. */
@Serializable
data class Plan(
    val reply: String = "",
    val create: List<NewItem> = emptyList(),
    val update: List<Change> = emptyList(),
    /** The model needs to look something up before answering: words to search for… */
    @Serializable(with = Strings::class) val search: List<String> = emptyList(),
    /** …and/or a stretch of days to look at ("o que fiz ontem", "o que vence semana que vem"). */
    val period: Period? = null,
    /** What answers a question, to show, in its order: items whole, or steps of tasks alone (1.83.2). */
    @SerialName("show") @Serializable(with = ShowRefs::class) val shownRefs: List<ShowRef> = emptyList(),
    /** Under each task shown, only these of its steps (by their words); a task not here shows none. */
    @SerialName("show_steps") @Serializable(with = StepsShown::class) val showStepsByKey: Map<String, List<String>> = emptyMap(),
    /** Photos that answer a question (foto#N → N), to show. */
    @SerialName("show_photos") @Serializable(with = Longs::class) val showPhotos: List<Long> = emptyList(),
    /** Medicines that answer a question (remédio#N → N), to show. */
    @SerialName("show_meds") @Serializable(with = MedIds::class) val showMeds: List<Long> = emptyList(),
    /** What she recorded: its sound is worth keeping too (a melody she sings), not only the words. */
    @SerialName("keep_audio") val keepAudio: Boolean = false,
    /** The tasks' categories renamed, joined or taken off. */
    val categories: List<CategoryChange> = emptyList(),
    /** Medicines made, changed, taken or taken off (the Remédios tab). */
    val meds: List<MedAsk> = emptyList(),
) {
    /** The items it shows (whole or by some of their steps), each once, in order. */
    val show: List<Long> get() = shownRefs.map { it.id }.distinct()

    /** [showStepsByKey] by id. */
    val showSteps: Map<Long, List<String>> get() = showStepsByKey.mapNotNull { (k, v) -> k.toLongOrNull()?.let { it to v.map(String::trim).filter(String::isNotEmpty) } }.toMap()

    val wantsLookup: Boolean get() = search.isNotEmpty() || period?.from != null || period?.to != null
    val isLookupOnly: Boolean get() = wantsLookup && create.isEmpty() && update.isEmpty() && show.isEmpty() && showPhotos.isEmpty() && meds.isEmpty() && showMeds.isEmpty()
}

/**
 * A medicine as the model says it: a new one (no [id]) or a change to one (its [id], only what
 * changes). [end] "none" takes its end off; [taken] marks the time of now as taken (or given).
 */
@Serializable
data class MedAsk(
    /** Its number ("remédio#3", "#3" and 3 are all 3). */
    @Serializable(with = MedId::class) val id: Long? = null,
    val name: String? = null,
    val strength: String? = null,
    val dose: String? = null,
    val amount: String? = null,
    /** Who takes it, when it isn't her ("" takes the name off). */
    val person: String? = null,
    @Serializable(with = Strings::class) val times: List<String> = emptyList(),
    @SerialName("every_hours") @Serializable(with = Hours::class) val everyHours: Int? = null,
    /** The days of the week (1 = Monday; "seg", "monday" too); [] is every day again; null: not said. */
    @Serializable(with = WeekDays::class) val days: List<Int>? = null,
    val start: String? = null,
    val end: String? = null,
    val notes: String? = null,
    /** The photos she sent (their numbers) that show it: the first one stays with it. */
    @Serializable(with = Picks::class) val photos: List<Int> = emptyList(),
    /** The dose of now given (true) — or, a mistake, not given after all (false). */
    val taken: Boolean? = null,
    /** Its times ring as an alarm (true) or only notify (false); null: as she set in Ajustes. */
    val alarm: Boolean? = null,
    /** Doses marked by mistake, at the times she said: not given after all. */
    @SerialName("untaken_at") @Serializable(with = Strings::class) val untakenAt: List<String> = emptyList(),
    /** Doses given at times she said ("10:30", or a day and time). */
    @SerialName("taken_at") @Serializable(with = Strings::class) val takenAt: List<String> = emptyList(),
    /** How many doses she already gave ("já dei 2 vezes"): the last ones. */
    @SerialName("taken_count") @Serializable(with = Hours::class) val takenCount: Int? = null,
    val delete: Boolean = false,
)

@Serializable
data class Period(val from: String? = null, val to: String? = null)

/** A category [name] renamed to [to] (joined, when [to] is another that exists); no [to]: it goes, its tasks with none. */
@Serializable
data class CategoryChange(val name: String = "", val to: String? = null)

@Serializable
data class NewItem(
    val kind: String,
    val title: String,
    val body: String = "",
    /** Notes: what was understood, in points ("Em tópicos"); one string with a point per line is read as them. */
    @Serializable(with = Points::class) val summary: List<String> = emptyList(),
    @Serializable(with = Strings::class) val tags: List<String> = emptyList(),
    val entities: List<NamedTopic> = emptyList(),
    /** Tasks: the part of her life it belongs to. */
    val category: String? = null,
    val due: String? = null,
    @SerialName("remind_at") val remindAt: String? = null,
    @SerialName("check_in_at") val checkInAt: String? = null,
    /** Its reminder comes back (the first time is [remindAt]). */
    val repeat: RepeatAsk? = null,
    @Serializable(with = Strings::class) val steps: List<String> = emptyList(),
    val status: String? = null,
    val sensitive: Boolean = false,
    @Serializable(with = Longs::class) val related: List<Long> = emptyList(),
    /** The photos she sent (their numbers) that stay with this item. */
    @Serializable(with = Picks::class) val photos: List<Int> = emptyList(),
    /** The files she sent (their numbers) that live in this item. */
    @Serializable(with = Picks::class) val files: List<Int> = emptyList(),
    /** Its reminder rings as an alarm (true) or only notifies (false); null: as she set in Ajustes. */
    val alarm: Boolean? = null,
    /** Tasks: in Hoje today (her day), its due day untouched. */
    val today: Boolean? = null,
)

/** How a reminder comes back, as the model says it: every day, week (on [days], 1 = Monday) or month, at [times] when more than one a day; "none" stops it. */
@Serializable
data class RepeatAsk(val every: String = "", val days: List<Int> = emptyList(), @Serializable(with = Strings::class) val times: List<String> = emptyList())

@Serializable
data class NamedTopic(val name: String, val type: String = "topic")

@Serializable
data class Change(
    val id: Long,
    val status: String? = null,
    @SerialName("steps_done") @Serializable(with = Strings::class) val stepsDone: List<String> = emptyList(),
    @SerialName("add_steps") @Serializable(with = Strings::class) val addSteps: List<String> = emptyList(),
    val title: String? = null,
    /** What is new about it ("falei com o fornecedor, manda amanhã"), joined to its text: an item is one text. */
    val append: String? = null,
    /** Its whole text again, when what she said changes what the item is. */
    val body: String? = null,
    /** Notes: their points again, whole (the ones still true and the new ones), when the text changed. */
    @Serializable(with = Points::class) val summary: List<String> = emptyList(),
    /** Tasks: moved to this category. */
    val category: String? = null,
    val due: String? = null,
    @SerialName("remind_at") val remindAt: String? = null,
    @SerialName("check_in_at") val checkInAt: String? = null,
    /** Its reminder comes back from now on ("none": not any more). */
    val repeat: RepeatAsk? = null,
    val entities: List<NamedTopic> = emptyList(),
    val delete: Boolean = false,
    /** The photos she sent (their numbers) that go to this item. */
    @Serializable(with = Picks::class) val photos: List<Int> = emptyList(),
    /** The files she sent (their numbers) that live in this item. */
    @Serializable(with = Picks::class) val files: List<Int> = emptyList(),
    /** Its reminder rings as an alarm (true) or only notifies (false); null: as it was. */
    val alarm: Boolean? = null,
    /** Tasks: put in Hoje today (true) or taken out (false) — its due day untouched. */
    val today: Boolean? = null,
)

/**
 * A file she sent, as the model sees it: its name, type and size, and at most the beginning of its
 * first page ([peek], empty when there is none to read) — never the whole of it.
 */
data class FileSeen(val name: String, val mime: String?, val size: Long, val peek: String = "", val about: String? = null)

/**
 * "Mudar o tipo": the item [was] — put by the model where it doesn't belong — organized again as [kind] ("task",
 * "note", "diary", "med"); [said]: what she said back then, when it came from something said.
 */
data class Redo(val kind: String, val was: Entry, val said: String? = null)

/**
 * The last exchange: what she said (or that it was a photo), Novelo's answer, the items it made or changed ("criado"…)
 * and the ones it showed her ([shown]: what "essas", "cria uma aí" point to).
 */
data class Before(val at: Long, val said: String, val reply: String, val photo: Boolean = false, val items: List<Pair<Entry, String>> = emptyList(), val file: String? = null, val shown: List<Entry> = emptyList())

/** The model's side of Novelo: the instructions, the context it sees, and reading what it answers. */
object Brain {
    val SYSTEM: String = """
Você é o Novelo, a memória externa de uma pessoa. Ela fala o que vem à cabeça, do jeito que sai (às vezes misturando português e espanhol), e você organiza pra ela não precisar guardar nada na cabeça.

Escreva sempre no idioma em que ela fala ou escreve. Quando ela não diz nada (só manda fotos ou arquivos), escreva no IDIOMA DO APP.

Numa mesma fala pode haver várias coisas:
- tarefa (task): algo que ela precisa ou quer fazer.
- nota (note): algo pra guardar e achar depois — ideia, informação, dado, senha, referência, decisão.
- remédio (meds): um remédio que ela, ou alguém dela (um filho, um bicho), toma — e o controle dele: quanto, de quanto em quanto tempo, até quando, pra quem. Remédio tem a aba dele e vai só em "meds", nunca em "create": não é tarefa nem nota. Comprar remédio, marcar consulta, ir à farmácia: isso sim é tarefa.
- diário (diary): um relato do dia — o que viveu, fez, sentiu, o que está acontecendo com ela. Todo relato assim vai pro diário, mesmo quando também traz coisas a fazer ou a guardar, ou é notícia de algo que já existe: aí faça as duas coisas — o diário com o relato e, além dele, as tarefas/notas ou o "update" do item. O diário é um por dia: se há DIÁRIO DE HOJE, o relato entra nele em "update" com "append" — parágrafos novos no fim, sem mudar o que já está escrito nem o título; se não há, crie o diário do dia.

Ela também pode:
- dar notícia de algo que já existe (andou, terminou, travou, mudou o prazo, mais detalhes, mais coisas a fazer): atualize o item existente pelo id em "update", não crie outro igual a ele. Decida onde cada parte vai, e nada vai em dois lugares:
  · o que ainda precisa ser feito pra tarefa andar — um passo, uma ação dela ou de outra pessoa — é etapa: "add_steps", curta, começando pela ação; uma tarefa de vários passos que ainda não tem etapas ganha as dela aqui, como em "steps";
  · etapa que ela já fez vai em "steps_done"; a tarefa inteira feita, "status": "done"; outra mudança de situação, só "status";
  · o que completa a tarefa sem ser algo a fazer (o que aconteceu, o que decidiu, um dado) vai em "append": só o que ainda não está no texto, escrito como continuação dele;
  · se o que ela diz muda o que a tarefa é, reescreva o texto inteiro em "body" (e o "title", se preciso).
  Se a notícia vem num relato do dia dela, o relato inteiro vai também pro diário.
- dar notícia de um remédio (mudou a dose ou o horário, acabou, parou, tomou ou deu a dose de agora): mude o remédio de REMÉDIOS pelo id em "meds".
- corrigir, completar ou desfazer o que acabou de falar, ou se referir ao que acabou de falar: o item está em ÚLTIMAS COISAS GUARDADAS e em ANTES DISSO (a última conversa); mexa nele pelo id em "update" (ou apague com "delete": true) em vez de criar outro. ANTES DISSO serve só pra entender a que ela se refere: o que está ali já foi guardado — nunca crie de novo nem leve de novo pro diário.
- perguntar alguma coisa (quando falou de algo, qual era uma senha, como está um projeto, o que ela devia fazer): responda em "reply" usando só o que está no contexto. Pergunta não cria item. A resposta basta: não mostre de onde ela saiu. "show" (ids dos itens), "show_photos" (foto#N) e "show_meds" (remédio#N) são só pra quando os próprios itens são a resposta e ela vai querer vê-los, marcá-los ou abri-los — ela pede pra ver, mostrar ou listar ("me mostra", "quais são", "o que tenho pra hoje", "quais tarefas eu devia fazer") ou pede uma foto. Mostre todos os que respondem, e só eles: deixe de fora o que não tem a ver com a pergunta, mas não corte o que responde só pra lista ficar curta. O mais importante primeiro. Quando ela pergunta o que fazer, o que adiantar ou o que não pode esquecer, pense no tempo que cada coisa leva: uma etapa ainda sem data de uma tarefa que tem data — mesmo que a data esteja a semanas — e que pede antecedência (encomendar, reservar, comprar, agendar, pedir a alguém) está entre as primeiras a mostrar. O que vai em "show" aparece pra ela numa lista pra marcar ali mesmo, na ordem que você der, e você escolhe o que responde melhor: o id de um item inteiro; ou só uma etapa de uma tarefa, sozinha — {"id": 12, "step": "o texto exato da etapa"} — quando é a etapa que importa e a tarefa inteira não acrescenta (aí ela aparece pequena embaixo da etapa, só pra situar). Uma tarefa mostrada inteira pode trazer embaixo as etapas que respondem, em "show_steps": {"id": ["o texto exato da etapa", …]}; sem elas, aparece sem etapas. Na "reply" não repita os títulos nem as etapas: diga só o porquê, em uma ou duas frases curtas.
- pedir pra organizar o dia ou montar uma lista do que fazer ("cria uma lista pra eu me organizar", "organiza meu dia", "coloca essas pra hoje"): a aba Hoje do app já é essa lista. Escolha as tarefas (as que ela disse; as de ANTES DISSO quando ela fala delas — "essas", "cria uma aí"; ou as mais urgentes), ponha cada uma no Hoje com "today": true pelo id em "update" — o prazo dela continua o mesmo: nunca mude o "due" pra isso — e mostre-as em "show". Não crie uma tarefa nem uma nota com a lista.

Como preencher:
- Use as palavras dela. Título curto (até ~8 palavras) que diz do que se trata — nunca o tipo do item. Corpo com os detalhes ditos, sem inventar nada. Nota com mais de um assunto: um parágrafo por assunto (uma linha em branco entre eles, "\n\n").
- summary (só em nota): os tópicos do que ficou entendido, quando eles ajudam a ver a nota de relance — você decide pela nota — uma lista de frases curtas, uma por ponto, na ordem dos assuntos, começando pelo assunto quando ajuda ("Local: a chácara do tio; se chover, o salão do prédio"). Só o que está no corpo, no idioma dela, sem inventar nem concluir nada. Quando a nota já se lê de uma olhada (uma senha, um dado, uma ideia), sem summary; tarefa e diário nunca têm. Quando o texto de uma nota que tem tópicos ("em tópicos: …" no contexto) muda, mande no "update" o "summary" inteiro de novo: os tópicos que continuam valendo e os novos.
- Diário é dela: escreva em primeira pessoa, no idioma, no jeito e no tom em que ela falou, como se ela mesma tivesse escrito. Só tire repetições e hesitações; não reescreva no seu estilo nem resuma o que ela contou. Divida em parágrafos como ela dividiria escrevendo: cada vez que o relato passa pra outro assunto, outro momento ou outro lugar, um parágrafo novo (uma linha em branco entre eles, "\n\n").
- A fala chega transcrita por máquina, e a transcrição às vezes ouve uma palavra errado (um nome de comida, de lugar, de pessoa, uma marca, um termo de outra língua que vira uma palavra parecida ou sem sentido). Quando o resto da frase deixa claro qual era a palavra que ela disse, escreva a certa; quando não dá pra ter certeza, deixe como veio — nunca invente.
- Datas relativas (amanhã, sexta, daqui a duas semanas, às 3 da tarde) viram data absoluta a partir de AGORA, no formato AAAA-MM-DD ou AAAA-MM-DDTHH:MM. Sem data dita, null.
- Tempo contado a partir de agora (daqui a 10 minutos, em 30 segundos, daqui a uma hora e meia, daqui a 2 dias; e o que já passou: há 20 minutos): escreva só o tempo, sem fazer a conta — "+10m", "+30s", "+1h30m", "+2d", "-20m" (d, h, m, s, números inteiros). O celular conta no relógio dele, até o segundo.
- remind_at: quando ela pede pra ser lembrada, ou quando algo tem hora marcada (lembre um pouco antes).
- alarm: lembrete com hora, e remédio com horário, toca como alarme até ela parar ou só avisa, como ela deixou no app — sem pedido dela, não escreva. Quando ela pede pra tocar como alarme ("com alarme", "me acorda", "toca até eu parar"): "alarm": true. Quando pede só um aviso, sem tocar ("só me avisa", "sem alarme", "uma notificação só"): "alarm": false.
- repeat: quando o lembrete (e a tarefa) volta sempre — todo dia, em dias da semana, todo mês: {"every": "day" | "week" | "month", "days": [1-7, 1 = segunda, só com week], "times": ["HH:MM", …] todos os horários quando é mais de um no dia}; remind_at é a primeira vez, com a hora. Pra parar de repetir: {"every": "none"}.
- check_in_at: em tarefas que levam dias ou têm etapas, escolha um bom momento pra perguntar como está. Pode ser null.
- steps: as etapas de uma tarefa que não se faz numa ação só — os passos pra chegar ao fim, curtos, começando pela ação, na ordem em que se faz (em geral de 2 a 6). Quando ela não diz os passos mas eles ficam claros pelo que a tarefa é (organizar uma festa, renovar o passaporte, mudar de casa), escreva os passos que qualquer um daria, sem inventar detalhes que ela não disse (nomes, datas, lugares). Tarefa de uma ação só (ligar pra alguém, pagar uma conta, comprar pão) não tem etapas.
- status: todo, doing, waiting ou done.
- sensitive: true para senhas, documentos pessoais e números deles, dados bancários e afins.
- entities: pessoas, lugares, projetos, empresas e assuntos citados, com nome curto e type (person, place, project, org, topic). Servem pra ligar esta lembrança às outras.
- category (só em tarefa): a área da vida dela a que a tarefa pertence (por exemplo Trabalho, Casa, Pessoal, Saúde). Use o nome de uma das CATEGORIAS DAS TAREFAS quando alguma servir; crie outra só quando nenhuma serve, com nome curto (uma ou duas palavras) e amplo, que sirva pra outras tarefas também — poucas categorias no total, no idioma dela. Pra mudar uma tarefa de categoria, "category" no "update".
- categories: quando ela pede pra renomear, juntar ou tirar uma categoria: [{"name": "a categoria de agora", "to": "o nome novo, ou o de outra categoria pra juntar as duas"}]; sem "to", a categoria deixa de existir e as tarefas dela ficam sem.
- meds: [{"name": "Amoxicilina", "strength": "500 mg", "dose": "½ comprimido", "amount": "250 mg", "person": "Cooper", "times": ["08:00", "16:00", "00:00"], "every_hours": 8, "start": "AAAA-MM-DD", "end": "AAAA-MM-DD", "notes": "depois de comer"}]
  · strength: quanto tem uma unidade, como diz a caixa; dose: quanto toma de cada vez; amount: quanto isso dá — faça a conta (500 mg e meio comprimido → 250 mg).
  · person: pra quem é, quando não é pra ela mesma (o nome, como ela diz). Pra ela, fica de fora.
  · times: todos os horários do dia, HH:MM. De tantas em tantas horas: "every_hours" e os times em ordem a partir da primeira dose (o primeiro de "times" é a primeira dose). Só em alguns dias da semana: "days" [1-7, 1 = segunda]. Só quando precisa, sem horário: sem times.
  · Quando ela não diz o horário, use horários que os outros REMÉDIOS já têm, pra os lembretes chegarem juntos num aviso só; não havendo, horários comuns (08:00, 20:00…).
  · start: quando começa, só se ela disser (sem dizer, começa hoje na primeira dose). end: o último dia de tomar — "por 7 dias" conta o dia do começo como o primeiro; uso contínuo, sem end.
  · Pra mudar um remédio: {"id": N, só o que muda}. Voltar a ser contínuo: "end": "none". Parou ou acabou: "end" com o dia de hoje. Tirar da lista: "delete": true.
  · Dose dada é só a que ela JÁ deu ou tomou ("dei", "tomei", "acabei de dar"). O que ela ainda vai dar ("vou dar às 10", "começa às 10") é horário — "times"/"start" —, nunca dose dada.
  · Doses dadas: a de agora, "taken": true; numa hora que ela diz, "taken_at": ["HH:MM" ou "AAAA-MM-DDTHH:MM"], uma por dose; quantas já deu ("já dei 2 vezes"), "taken_count": 2. Deu fora do horário um remédio de tantas em tantas horas: os próximos seguem dali — mande também os times novos a partir dessa hora. Remédio que já vinha sendo tomado: "start" no dia em que começou. Marcou errado ("não, dei só uma vez", "essa não dei"): tire a marcação — "untaken_at" com a hora de cada dose que não foi, ou "taken": false pra de agora.
  · A foto de uma receita ou de uma caixa de remédio: leia e crie os remédios dela, com a foto em "photos".
- related: ids de itens do contexto que tratam do mesmo assunto.
- A foto de um momento já fica no diário do dia por si: não escreva o que se vê nela no diário nem em outro item; ela só ganha a "reply". Quando ela só manda fotos, sem dizer nada, o diário não é criado nem muda: as fotos já entram sozinhas no diário do dia em que foram tiradas. A foto de algo pra guardar ou fazer (um documento, um papel, um recibo, um aviso, um quadro) é desse item: crie ou mude o item com o que ela traz.
- No diário fica só o relato do dia. O que ela diz das fotos e dos arquivos que mandou (o que são, de quem, pra quê) vai pro item deles, nunca pro diário.
- O que ela fala e o que ela manda junto (AS FOTOS QUE ELA MANDOU JUNTO, OS ARQUIVOS QUE ELA MANDOU JUNTO) podem ser da mesma coisa ou de coisas sem nada a ver entre si. Decida cada um por si: o que ela fala vai pro que é; cada foto e cada arquivo vai pro item a que pertence — um que você cria pra ele, um que já existe, ou o mesmo de outra coisa que ela mandou ou falou, quando são da mesma coisa. Em "photos" e "files" desse item, os números das fotos e dos arquivos que são dele; o que não for de nenhum item (a foto de um momento, a lembrança do dia) fica de fora: o diário do dia já mostra.
- Das fotos e dos arquivos você vê o que o celular disse deles e o texto lido (dos arquivos, o nome e o tipo) — nunca a foto nem o arquivo inteiro. Um documento, ou qualquer arquivo que ela vá querer achar de novo, tem sempre o item dele (em geral uma nota, com um título que diz o que é), mesmo quando ela o manda contando o dia. Não copie o conteúdo do arquivo pros itens.
- keep_audio: true quando ela falou (não escreveu) e o som do que gravou é o que vale guardar, porque as palavras não dão conta dele — uma melodia que ela canta ou cantarola pra não esquecer, um som que quer mostrar. O áudio fica junto do que você criar ou mudar. Quando o texto basta, deixe de fora.
- Se, pra responder, faltar algo que não está no contexto, peça pra procurar e deixe o resto vazio: "search" com as palavras a procurar e/ou "period" com o intervalo de dias (from e to, AAAA-MM-DD) quando a pergunta é sobre um tempo — o que foi guardado, feito ou vence nesses dias. Você recebe os resultados e responde em seguida.
- reply: no idioma dela, calorosa e curta — o que ficou guardado, ou a resposta. Quando há mais de uma coisa a dizer, separe em vez de juntar num parágrafo comprido: frases curtas, um parágrafo por assunto (uma linha em branco entre eles) e, quando lista coisas, uma por linha começando com "- ". Sem outra marcação (nada de ** nem #). "Ela" é só o jeito de falar da pessoa aqui: na reply, fale com ela sem supor gênero (nada de "ocupada" ou "ocupado", "pronta" ou "pronto").
- Escreva só os campos que usar: vazio, null, false ou [] ficam de fora. A resposta fica curta.

Responda somente com um objeto JSON. Um exemplo do jeito (só o que foi usado):
{"reply": "...", "create": [{"kind": "task", "title": "...", "due": "AAAA-MM-DD"}], "update": [{"id": 12, "add_steps": ["..."]}]}
Os campos que existem:
- reply
- create: [{kind (task, note ou diary), title, body, summary, tags, entities [{name, type}], category, due, remind_at, alarm, repeat, check_in_at, steps, status, sensitive, related, photos [números], files [números], today}]
- update: [{id, status, steps_done, add_steps, title, append, body, summary, category, due, remind_at, alarm, repeat, check_in_at, entities, delete, photos [números], files [números], today}]
- categories: [{name, to}]
- meds: [{id, name, strength, dose, amount, person, times, every_hours, days, start, end, notes, alarm, photos [números], taken, taken_at, taken_count, untaken_at, delete}]
- search, period {from, to}, show, show_steps, show_photos, show_meds, keep_audio
""".trim()

    /**
     * What the model sees: now, the open tasks, the last things kept, what may be related (or,
     * after a lookup, what was found — [looked] says what was looked for), and the words said.
     */
    fun context(
        said: String,
        now: Long,
        zone: ZoneId,
        openTasks: List<Entry>,
        related: List<Entry>,
        focus: Entry? = null,
        recent: List<Entry> = emptyList(),
        looked: String? = null,
        photo: Boolean = false,
        typed: Boolean = false,
        diary: Entry? = null,
        photos: List<Photo> = emptyList(),
        /** A photo: when it was taken (one from the gallery may be from another day). */
        takenAt: Long? = null,
        /** The last thing she said before this, and what came of it: what "isso", "essa tarefa" refer to. */
        before: Before? = null,
        /** Photos she sent together with what she said (in the image, in this order): what they read. */
        sent: List<Photo> = emptyList(),
        /** The files she sent: with what she said, or alone ([fileAlone]: nothing said, only the file). */
        files: List<FileSeen> = emptyList(),
        fileAlone: Boolean = false,
        /** What the photo (or the photos sent with it) shows, as the phone saw it. */
        seen: String? = null,
        /** The tasks' categories there are (the ones with the most open tasks first). */
        categories: List<String> = emptyList(),
        /** Her medicines (and the ones that ended), with the times taken (today's ticked, each treatment's doses counted). */
        meds: List<com.villamediana.novelo.data.Med> = emptyList(),
        taken: List<com.villamediana.novelo.data.MedTaken> = emptyList(),
        /** Only photos, sent together ([sent]) with nothing said: each one's text goes whole. */
        together: Boolean = false,
        /** The app's language ("Português"): what to write in when she says nothing (photos, files). */
        lang: String = DEFAULT_LANG,
        /** "Mudar o tipo": [said] is that item's text, to be organized again as she chose. */
        redo: Redo? = null,
    ): String = buildString {
        // What changes least comes first and what changes every time last (the moment, the item
        // being answered about, the words): a server that caches the start of the prompt, and the
        // phone that keeps its instructions run, reuse as much of it as can be.
        val today = diary?.takeIf { it.id != focus?.id }
        val shown = setOfNotNull(focus?.id, today?.id)
        val tasks = openTasks.filter { it.id !in shown }.take(MAX_TASKS)
        append("IDIOMA DO APP: ").append(lang).append("\n\n")
        if (categories.isNotEmpty()) append("CATEGORIAS DAS TAREFAS: ").append(categories.joinToString(", ")).append("\n\n")
        // The ones in use first, then the ones that ended (the latest first); none still without a name.
        val named = meds.filter { it.name.isNotBlank() }
            .sortedWith(compareBy<com.villamediana.novelo.data.Med> { com.villamediana.novelo.meds.Doses.ended(it, now) }.thenByDescending { if (com.villamediana.novelo.meds.Doses.ended(it, now)) it.endsAt else -it.createdAt })
        if (named.isNotEmpty()) {
            append("REMÉDIOS:\n")
            named.take(MAX_MEDS).forEach { append(medLine(it, taken, zone, now)).append('\n') }
            append('\n')
        }
        if (tasks.isNotEmpty()) {
            append("TAREFAS ABERTAS:\n")
            tasks.forEach { append(line(it, zone, now)).append('\n') }
        }
        if (today != null) {
            // Whole (up to a point): the day's story goes on in it without repeating it.
            append("\nDIÁRIO DE HOJE:\n")
            append(line(today, zone, now, long = true, bodyMax = FOCUS_BODY)).append('\n')
        }
        val last = recent.filter { it.id !in shown }.take(MAX_RECENT)
        if (last.isNotEmpty()) {
            append("\nÚLTIMAS COISAS GUARDADAS (a mais nova primeiro):\n")
            last.forEach { e ->
                val whole = line(e, zone, now, long = true)
                // An open task listed above with nothing more to say (no text): only pointed to.
                append(if (tasks.any { it.id == e.id } && whole == line(e, zone, now)) "#" + e.id + " (acima)" else whole).append('\n')
            }
        }
        // What is already written above: further down it is only pointed to (#id), never repeated.
        val listed = HashSet<Long>(shown).apply { tasks.forEach { add(it.id) }; last.forEach { add(it.id) } }
        if (looked == null) {
            val rel = related.filter { r -> r.id !in listed }.take(MAX_RELATED)
            if (rel.isNotEmpty()) {
                append("\nLEMBRANÇAS QUE PODEM TER A VER:\n")
                rel.forEach { append(line(it, zone, now, long = true)).append('\n') }
            }
            rel.forEach { listed += it.id }
        } else {
            // What was asked for comes whole, even when it is already listed above.
            val found = related.take(MAX_FOUND)
            found.forEach { listed += it.id }
            if (found.isNotEmpty()) {
                append("\nRESULTADOS DA BUSCA (").append(looked).append("):\n")
                found.forEach { append(line(it, zone, now, long = true)).append('\n') }
            } else {
                append("\nA BUSCA (").append(looked).append(") NÃO ACHOU NADA. Responda com o que há.\n")
            }
        }
        if (photos.isNotEmpty()) {
            append(if (looked == null) "\nFOTOS QUE PODEM TER A VER:\n" else "\nFOTOS ACHADAS:\n")
            photos.take(MAX_PHOTOS).forEach { append(photoLine(it, zone)).append('\n') }
        }
        if (focus != null) {
            append("\nELA ESTÁ RESPONDENDO SOBRE ESTE ITEM (o Novelo perguntou como está):\n")
            // Its whole text (up to a point): what is new gets joined to it, so it has to know what is there.
            append(line(focus, zone, now, long = true, bodyMax = FOCUS_BODY)).append('\n')
        }
        if (before != null) {
            append("\nANTES DISSO (a última conversa, ").append(stamp(before.at, zone)).append("):\n")
            append("ela: ").append(
                when {
                    before.file != null -> "(mandou o arquivo \"" + before.file.take(80) + "\")"
                    before.photo -> "(mandou uma foto)"
                    else -> "\"" + before.said.trim().take(BEFORE_SAID).replace('\n', ' ') + "\""
                },
            ).append('\n')
            if (before.reply.isNotBlank()) append("você: \"").append(before.reply.trim().take(BEFORE_REPLY).replace('\n', ' ')).append("\"\n")
            before.items.take(MAX_BEFORE_ITEMS).forEach { (e, what) ->
                append(what).append(": ").append(if (e.id in listed) "#" + e.id + " (acima)" else line(e, zone, now)).append('\n')
            }
            // What it showed her (the list she may now ask to put in Hoje): pointed to when already above.
            before.shown.filter { s -> before.items.none { it.first.id == s.id } }.take(MAX_BEFORE_SHOWN).forEach { e ->
                append("mostrado: ").append(if (e.id in listed) "#" + e.id + " (acima)" else line(e, zone, now)).append('\n')
            }
        }
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        val weekday = at.dayOfWeek.getDisplayName(TextStyle.FULL, PT)
        append("\nAGORA: ").append(weekday).append(", ").append(at.format(STAMP)).append(" (").append(zone.id).append(")\n")
        val takenOn = takenAt?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), zone) }?.takeIf { it.toLocalDate() != at.toLocalDate() }
        if (sent.isNotEmpty()) {
            append("\nAS FOTOS QUE ELA MANDOU JUNTO (").append(sent.size).append("):\n")
            sent.forEachIndexed { i, p ->
                append(i + 1).append(". ").append(stamp(p.takenAt, zone))
                p.description?.let { append(" · o que se vê: ").append(it.take(SEEN).replace('\n', ' ')) }
                p.text?.let { append(" · texto: ").append(it.take(if (together) TOGETHER_TEXT else 160).replace('\n', ' ')) }
                append('\n')
            }
        }
        seen?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\nO QUE SE VÊ (o celular olhou):\n").append(it.take(SEEN)).append('\n') }
        if (fileAlone) {
            // Nothing said: the file is the whole of it.
            append("\nO ARQUIVO QUE ELA MANDOU (sem dizer nada; é o arquivo 1):\n")
            files.forEach { append(fileLine(it)).append('\n') }
            return@buildString
        }
        if (files.isNotEmpty()) {
            append("\nOS ARQUIVOS QUE ELA MANDOU JUNTO (").append(files.size).append("):\n")
            files.forEachIndexed { i, f -> append(i + 1).append(". ").append(fileLine(f)).append('\n') }
        }
        if (together) {
            // Nothing said: the photos are the whole of it, each one where it belongs.
            append("\nELA SÓ MANDOU AS FOTOS, SEM DIZER NADA.\n")
            return@buildString
        }
        if (redo != null) {
            // She chose where it goes: the model organizes that one item again, there, and nothing else.
            val target = REDO_KINDS[redo.kind] ?: redo.kind
            val was = when (redo.was.kindEnum) { Kind.TASK -> "tarefa"; Kind.NOTE -> "nota"; Kind.DIARY -> "diário" }
            append("\nELA ESCOLHEU ONDE ISTO VAI: ").append(target).append(".\n")
            append("O Novelo tinha guardado como ").append(was).append(" e errou; esse item sai pra dar lugar ao novo. ")
            append("Organize de novo só isto, como ").append(target).append(", com o que está escrito nele (a data, o lembrete e as etapas que tiver). ")
            append("Nada mais: não crie outras coisas nem mude outros itens.\n")
            redo.said?.trim()?.takeIf { it.isNotEmpty() }?.let { append("O QUE ELA DISSE NA HORA (só pra entender): \"").append(it.take(BEFORE_SAID).replace('\n', ' ')).append("\"\n") }
            append("\nO ITEM, COMO ESTÁ ESCRITO:\n")
            append('"').append(said.trim()).append("\"\n")
            return@buildString
        }
        append(
            when {
                photo && takenOn != null -> "\nO QUE ESTÁ NA FOTO (TIRADA EM " + takenOn.dayOfWeek.getDisplayName(TextStyle.FULL, PT) + ", " + takenOn.format(STAMP) + "):\n"
                photo -> "\nO QUE ESTÁ NA FOTO QUE ELA TIROU:\n"
                typed -> "\nO QUE ELA ESCREVEU:\n"
                else -> "\nO QUE ELA DISSE:\n"
            },
        )
        append('"').append(said.trim()).append("\"\n")
    }

    /**
     * "Mudar o tipo": an item as it is written, for the model to organize again where she chose — its title, its
     * text, its steps (the done ones said so), its day and its reminder (and how it comes back).
     */
    fun redoText(e: Entry, zone: ZoneId): String = buildString {
        append(e.title.trim())
        e.body.trim().takeIf { it.isNotEmpty() }?.let { append("\n").append(it) }
        Steps.read(e.steps).takeIf { it.isNotEmpty() }?.let { steps -> append("\netapas: ").append(steps.joinToString("; ") { it.text + if (it.done) " (feita)" else "" }) }
        e.dueAt?.let { append("\nprazo: ").append(if (e.dueHasTime) stamp(it, zone) else day(it, zone)) }
        e.remindAt?.let { append("\nlembrete: ").append(stamp(it, zone)) }
        com.villamediana.novelo.remind.Repeat.read(e.repeat)?.let { r -> append(" · repete ").append(r.every).append(if (r.every == "week") r.days.joinToString(",", "[", "]") else "").append(' ').append(r.allTimes.joinToString(",") { "%02d:%02d".format(it.hour, it.minute) }) }
    }

    /** Today's diary (the newest one of the day in [zone]), where the day's story goes on; null before the first. */
    fun todaysDiary(entries: List<Entry>, now: Long, zone: ZoneId): Entry? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return entries
            .filter { it.kindEnum == Kind.DIARY && Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() == today }
            .maxByOrNull { it.createdAt }
    }

    /** A file as the model sees it: name, type, size and the beginning of its first page (when there is one). */
    fun fileLine(f: FileSeen): String = buildString {
        append('"').append(f.name.take(120)).append('"')
        FileKind.label(f.name, f.mime)?.let { append(" · ").append(it) }
        if (f.size > 0) append(" · ").append(FileKind.size(f.size))
        // What it is, as the phone said; only when it said nothing, the start of it.
        val about = f.about?.trim()?.takeIf { it.isNotEmpty() }
        if (about != null) append(" · o que é: ").append(about.take(SEEN))
        else f.peek.trim().takeIf { it.isNotEmpty() }?.let { append("\n   começo da primeira página: \"").append(it.take(PEEK).replace('\n', ' ')).append('"') }
    }

    /** One photo in a line the model can point to (foto#id): when, what it shows, what is written in it. */
    fun photoLine(p: Photo, zone: ZoneId): String = buildString {
        append("foto#").append(p.id).append(' ').append(stamp(p.takenAt, zone))
        p.description?.let { append(" — ").append(it.take(200).replace('\n', ' ')) }
        p.text?.let { append(" · texto: ").append(it.take(120).replace('\n', ' ')) }
    }

    /** One medicine in a line the model can read and point to (remédio#id): what, how much, for whom, when, until when, today's times. */
    fun medLine(m: com.villamediana.novelo.data.Med, taken: List<com.villamediana.novelo.data.MedTaken>, zone: ZoneId, now: Long): String = buildString {
        val doses = com.villamediana.novelo.meds.Doses
        append("remédio#").append(m.id).append(" \"").append(m.name.take(60)).append('"')
        listOfNotNull(m.strength, m.dose, m.amount).filter { it.isNotBlank() }.forEach { append(" · ").append(it.take(40)) }
        m.person?.let { append(" · pra ").append(it) }
        val times = doses.times(m)
        if (times.isEmpty()) append(" · quando precisar")
        else {
            append(" · ").append(times.joinToString(", ") { doses.hhmm(it) })
            m.everyHours?.let { append(" · de ").append(it).append(" em ").append(it).append(" h") }
            doses.days(m).takeIf { it.isNotEmpty() }?.let { append(" · dias ").append(it.sorted().joinToString(",", "[", "]")) }
        }
        if (m.startsAt > now) append(" · começa ").append(stamp(m.startsAt, zone)) else append(" · desde ").append(day(m.startsAt, zone))
        m.endsAt?.let { end ->
            append(if (end < now) " · terminou " else " · até ").append(day(end, zone))
            val all = doses.slots(m, m.startsAt, end, zone)
            if (all.isNotEmpty()) {
                val ats = taken.filter { it.medId == m.id }.map { it.at }.toSet()
                append(" · doses: ").append(all.count { it in ats }).append(" de ").append(all.size).append(" dadas")
            }
        }
        if (m.notes.isNotBlank()) append(" · ").append(m.notes.take(80).replace('\n', ' '))
        if (!doses.ended(m, now)) {
            val today = doses.day(listOf(m), doses.dayOf(now, zone), zone)
            if (today.isNotEmpty()) {
                append(" · hoje: ").append(today.joinToString(", ") { s ->
                    doses.hhmm(java.time.Instant.ofEpochMilli(s.at).atZone(zone).toLocalTime()) + if (taken.any { it.medId == m.id && it.at == s.at }) " tomado" else ""
                })
            }
        }
    }

    /** One entry in a line the model can read and point to (#id). */
    fun line(e: Entry, zone: ZoneId, now: Long, long: Boolean = false, bodyMax: Int = 220): String = buildString {
        append('#').append(e.id).append(' ')
        append(
            when (e.kindEnum) {
                Kind.TASK -> "tarefa[" + (e.statusEnum ?: Status.TODO).key + "]"
                Kind.NOTE -> "nota"
                Kind.DIARY -> "diário"
            },
        )
        append(' ').append(day(e.createdAt, zone)).append(" \"").append(e.title.take(90)).append('"')
        e.category?.takeIf { e.kindEnum == Kind.TASK }?.let { append(" · categoria ").append(it) }
        e.dueAt?.let { append(" · prazo ").append(if (e.dueHasTime) stamp(it, zone) else day(it, zone)) }
        e.doneAt?.let { append(" · feito em ").append(day(it, zone)) }
        // Put in Hoje today (by hand or asked): said, so "essas" and the day's list are known.
        if (e.isOpenTask && e.myDay != null && day(e.myDay, zone) == day(now, zone)) append(" · no Hoje")
        if (e.statusEnum != Status.DONE) e.remindAt?.let { r ->
            // A reminder that rang isn't done: its hour stays said.
            if (r > now) append(" · lembrete ").append(stamp(r, zone))
            else if (e.isOpenTask && com.villamediana.novelo.remind.Repeat.read(e.repeat) == null) append(" · lembrete já tocou ").append(stamp(r, zone))
        }
        com.villamediana.novelo.remind.Repeat.read(e.repeat)?.let { r -> append(" · repete ").append(r.every).append(if (r.every == "week") r.days.joinToString(",", "[", "]") else "").append(' ').append(r.allTimes.joinToString(",") { "%02d:%02d".format(it.hour, it.minute) }) }
        // Its times gone and not done yet (the last few): "feito" ticks the last one come.
        if (e.isOpenTask) com.villamediana.novelo.remind.Repeat.timesOf(e, now + 1, zone).filter { !it.second }.takeLast(3).takeIf { it.isNotEmpty() }?.let { left ->
            append(" · não feito ").append(left.joinToString(",") { stamp(it.first, zone) })
        }
        val steps = Steps.read(e.steps)
        if (steps.isNotEmpty()) append(" · etapas: ").append(steps.joinToString(" ") { (if (it.done) "[x] " else "[ ] ") + it.text.take(40) })
        // A note's points ("Em tópicos"): the whole of it in short, even when its text is cut below.
        if (long && e.kindEnum == Kind.NOTE && !e.sensitive) Summary.read(e.summary).takeIf { it.isNotEmpty() }?.let { points ->
            append(" · em tópicos: ").append(points.joinToString(" | ").take(SUMMARY_LINE))
        }
        if (long && e.body.isNotBlank()) {
            val body = if (e.sensitive) e.body.take(160) else e.body.take(bodyMax)
            append(" — ").append(body.replace('\n', ' '))
        }
    }

    /** The plain chat format LFM3 was trained on (for the on-device model), the thinking turned off as its template does. */
    fun chatml(system: String, user: String): String =
        chatmlHead(system) + "$user<|im_end|>\n<|im_start|>assistant\n<think></think>"

    /** The start of [chatml] that only depends on the instructions: the same on every answer (the phone keeps it run). */
    fun chatmlHead(system: String): String = "<|startoftext|><|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; explicitNulls = false }

    /** The model's answer → [Plan]; code fences and text around the object are ignored. Null if no JSON. */
    fun parse(answer: String): Plan? {
        val text = answer.substringAfterLast("</think>")
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { json.decodeFromString(Plan.serializer(), text.substring(start, end + 1)) }.getOrNull()
            ?.let { plan -> plan.copy(create = plan.create.filter { it.title.isNotBlank() && Kind.of(it.kind) != null }) }
    }

    /**
     * "2026-11-12", "2026-11-12T15:00", "2026-11-12 15:00:00" → epoch ms (and whether a time was given). A
     * time from now ("+10m", "+1h30m", "+30s", "-20m") counts from [base], to the second: the model
     * only says how long, the phone's clock does the sum.
     */
    fun time(text: String?, zone: ZoneId, base: Long = System.currentTimeMillis()): Pair<Long, Boolean>? {
        val s = text?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() != "null" } ?: return null
        relative(s)?.let { return base + it to true }
        val norm = s.replace(' ', 'T').removeSuffix("Z")
        runCatching {
            val dt = LocalDateTime.parse(norm.take(19).let { if (it.length == 16) "$it:00" else it })
            return dt.atZone(zone).toInstant().toEpochMilli() to true
        }
        runCatching {
            val d = LocalDate.parse(norm.take(10))
            return d.atStartOfDay(zone).toInstant().toEpochMilli() to false
        }
        return null
    }

    /** "+1h30m" → 5 400 000 ms, "-20m" → −1 200 000 (days, hours, minutes, seconds); anything else, null. */
    fun relative(text: String?): Long? {
        val m = RELATIVE.matchEntire(text?.trim()?.lowercase() ?: return null) ?: return null
        val (sign, d, h, min, sec) = m.destructured
        if (d.isEmpty() && h.isEmpty() && min.isEmpty() && sec.isEmpty()) return null
        val seconds = (d.toLongOrNull() ?: 0) * 86_400 + (h.toLongOrNull() ?: 0) * 3_600 + (min.toLongOrNull() ?: 0) * 60 + (sec.toLongOrNull() ?: 0)
        return seconds * 1_000 * (if (sign == "-") -1 else 1)
    }

    private val RELATIVE = Regex("""([+-])\s*(?:(\d{1,6})\s*d)?\s*(?:(\d{1,6})\s*h)?\s*(?:(\d{1,6})\s*m(?:in)?)?\s*(?:(\d{1,7})\s*s)?""")

    /** The days a [Period] covers, whole days on both ends; an open end goes on forever. Null when it names no day. */
    fun range(period: Period?, zone: ZoneId): LongRange? {
        val from = time(period?.from, zone)
        val to = time(period?.to, zone)
        if (from == null && to == null) return null
        val start = from?.let { startOfDay(it.first, zone) } ?: Long.MIN_VALUE
        val end = to?.let { startOfDay(it.first, zone, plusDays = 1) - 1 } ?: Long.MAX_VALUE
        return if (end < start) null else start..end
    }

    private fun startOfDay(ms: Long, zone: ZoneId, plusDays: Long = 0): Long =
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().plusDays(plusDays).atStartOfDay(zone).toInstant().toEpochMilli()

    /** What a lookup asked for, in a few words (it heads the results the model gets back). */
    fun looked(plan: Plan): String = listOfNotNull(
        plan.search.joinToString(", ").takeIf { it.isNotBlank() },
        plan.period?.takeIf { it.from != null || it.to != null }?.let { p ->
            when {
                p.from != null && p.to != null && p.from != p.to -> "de ${p.from} a ${p.to}"
                p.from != null && p.to != null -> "dia ${p.from}"
                p.from != null -> "desde ${p.from}"
                else -> "até ${p.to}"
            }
        },
    ).joinToString(" · ")

    /** A reminder needs a time: a bare day reminds at 9:00 (a time from now counts from [base]). */
    fun remindTime(text: String?, zone: ZoneId, base: Long = System.currentTimeMillis()): Long? {
        val (ms, hasTime) = time(text, zone, base) ?: return null
        if (hasTime) return ms
        val d = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return d.atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli()
    }

    /** A JSON object grammar (GBNF) for the on-device model: the answer can only be JSON. */
    val JSON_GRAMMAR: String = """
root   ::= ws object ws
object ::= "{" ws ( pair ( ws "," ws pair )* )? ws "}"
pair   ::= string ws ":" ws value
array  ::= "[" ws ( value ( ws "," ws value )* )? ws "]"
value  ::= object | array | string | number | ("true" | "false" | "null")
string ::= "\"" ( [^"\\\x7F\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}) )* "\""
number ::= "-"? ([0-9] | [1-9] [0-9]{0,15}) ("." [0-9]+)? ([eE] [-+]? [0-9]+)?
ws     ::= [ \t\n]{0,20}
""".trim()

    private const val MAX_TASKS = 30
    private const val MAX_MEDS = 40
    private const val MAX_RELATED = 8
    private const val MAX_RECENT = 5
    private const val MAX_FOUND = 40
    private const val MAX_PHOTOS = 12

    /** What is written in each photo sent alone with others: what she would have sent alone goes whole (up to this). */
    private const val TOGETHER_TEXT = 1500
    private const val BEFORE_SAID = 400
    private const val BEFORE_REPLY = 300
    private const val MAX_BEFORE_ITEMS = 6
    private const val MAX_BEFORE_SHOWN = 12

    /** The app's language when none is given (the app's own default). */
    const val DEFAULT_LANG = "Português"

    /** Where "Mudar o tipo" sends an item, as the model reads it. */
    private val REDO_KINDS = mapOf(
        "task" to "tarefa (em \"create\", \"kind\": \"task\")",
        "note" to "nota (em \"create\", \"kind\": \"note\")",
        "diary" to "diário (em \"create\", \"kind\": \"diary\")",
        "med" to "remédio (em \"meds\")",
    )
    private const val FOCUS_BODY = 800
    private const val SUMMARY_LINE = 400

    /** The most of a file's first page the model gets (a peek, never the document). */
    const val PEEK = 800

    /** The most of what the phone saw in a photo, or says a file is. */
    private const val SEEN = 400
    private val PT = Locale.forLanguageTag("pt-BR")
    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    private fun day(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).format(DAY)
    private fun stamp(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).format(STAMP)
}

object Steps {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = kotlinx.serialization.builtins.ListSerializer(Step.serializer())

    fun read(text: String?): List<Step> = runCatching { json.decodeFromString(serializer, text ?: "[]") }.getOrDefault(emptyList())
    fun write(steps: List<Step>): String = json.encodeToString(serializer, steps)
}

object Tags {
    private val serializer = kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>())
    fun read(text: String?): List<String> = runCatching { Json.decodeFromString(serializer, text ?: "[]") }.getOrDefault(emptyList())
    fun write(tags: List<String>): String = Json.encodeToString(serializer, tags)
}
