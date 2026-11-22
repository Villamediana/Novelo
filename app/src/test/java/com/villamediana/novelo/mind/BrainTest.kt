package com.villamediana.novelo.mind

import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BrainTest {
    private val zone = ZoneId.of("America/Sao_Paulo")

    @Test
    fun parsesAPlanInsideFencesAndThinking() {
        val raw = """<think>vou ver</think>
```json
{"reply":"Guardei duas coisas.","create":[{"kind":"task","title":"Ligar pro dentista","due":"2026-11-12T09:00","steps":["achar o número"],"entities":[{"name":"Dentista","type":"person"}]},{"kind":"diary","title":"Dia corrido","body":"muito trabalho"},{"kind":"poema","title":"x"}],"update":[{"id":7,"status":"done","append":"terminei"}],"search":[],"show":[]}
```"""
        val plan = Brain.parse(raw)!!
        assertEquals("Guardei duas coisas.", plan.reply)
        assertEquals(listOf("task", "diary"), plan.create.map { it.kind }) // unknown kinds dropped
        assertEquals("2026-11-12T09:00", plan.create[0].due)
        assertEquals(7L, plan.update.single().id)
        assertEquals("done", plan.update.single().status)
        assertEquals("terminei", plan.update.single().append)
        assertFalse(plan.isLookupOnly)
    }

    @Test
    fun oneValueWhereAListGoesIsReadAsAList() {
        // A model writing one value for a list (common with one file, one word to look up) still answers.
        val plan = Brain.parse("""{"reply":"ok","create":[{"kind":"note","title":"Meu currículo","files":true,"steps":"revisar","related":12}],"search":"curriculo","show":7,"show_photos":null}""")!!
        assertEquals(listOf("curriculo"), plan.search)
        assertEquals(listOf(7L), plan.show)
        assertTrue(plan.showPhotos.isEmpty())
        assertEquals(listOf("revisar"), plan.create.single().steps)
        assertEquals(listOf(12L), plan.create.single().related)
        assertEquals(listOf(Picks.ALL), plan.create.single().files) // true: all of them
    }

    @Test
    fun eachItemSaysWhichOfTheSentThingsAreItsOwn() {
        val plan = Brain.parse("""{"create":[{"kind":"note","title":"RNM","photos":[1,2],"files":[]},{"kind":"note","title":"Carteira de trabalho","files":[1]},{"kind":"task","title":"x","photos":"3","files":false}]}""")!!
        assertEquals(listOf(1, 2), plan.create[0].photos)
        assertTrue(plan.create[0].files.isEmpty())
        assertEquals(listOf(1), plan.create[1].files)
        assertEquals(listOf(3), plan.create[2].photos)
        assertTrue(plan.create[2].files.isEmpty())
    }

    @Test
    fun nullsAndMissingFieldsAreFine() {
        val plan = Brain.parse("""{"reply":"ok","create":[{"kind":"note","title":"Senha do wifi","body":"abc123","due":null,"remind_at":null,"sensitive":true}]}""")!!
        assertTrue(plan.create.single().sensitive)
        assertNull(plan.create.single().due)
        assertNull(Brain.parse("sem json aqui"))
    }

    @Test
    fun lookupOnly() {
        val plan = Brain.parse("""{"reply":"","create":[],"update":[],"search":["senha","banco"],"show":[]}""")!!
        assertTrue(plan.isLookupOnly)
    }

    @Test
    fun aLookupCanBeAStretchOfDays() {
        val plan = Brain.parse("""{"reply":"","search":[],"period":{"from":"2026-11-09","to":"2026-11-10"},"show":[]}""")!!
        assertTrue(plan.isLookupOnly)
        assertEquals("de 2026-11-09 a 2026-11-10", Brain.looked(plan))
        val days = Brain.range(plan.period, zone)!!
        fun at(d: Int, h: Int, m: Int) = LocalDateTime.of(2026, 11, d, h, m).atZone(zone).toInstant().toEpochMilli()
        assertTrue(at(9, 0, 0) in days)
        assertTrue(at(10, 23, 59) in days) // the last day counts whole
        assertFalse(at(11, 0, 0) in days)
        assertFalse(at(8, 23, 59) in days)
        // An empty period (the format's default) asks for nothing.
        val none = Brain.parse("""{"reply":"ok","period":{"from":null,"to":null}}""")!!
        assertFalse(none.wantsLookup)
        assertNull(Brain.range(none.period, zone))
        assertTrue(at(1, 0, 0) in Brain.range(Period(to = "2026-11-10"), zone)!!)
    }

    @Test
    fun times() {
        val (ms, hasTime) = Brain.time("2026-11-12T15:30", zone)!!
        assertTrue(hasTime)
        assertEquals(LocalDateTime.of(2026, 11, 12, 15, 30), LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), zone))
        val (d, t) = Brain.time("2026-11-12", zone)!!
        assertFalse(t)
        assertEquals(LocalDateTime.of(2026, 11, 12, 0, 0), LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(d), zone))
        assertTrue(Brain.time("2026-11-12 15:30:00", zone)!!.second)
        assertNull(Brain.time("null", zone))
        assertNull(Brain.time("amanhã", zone))
        // A bare day reminds at 9:00.
        val r = Brain.remindTime("2026-11-12", zone)!!
        assertEquals(LocalDateTime.of(2026, 11, 12, 9, 0), LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(r), zone))
    }

    @Test
    fun aTimeFromNowIsCountedByThePhoneToTheSecond() {
        val base = LocalDateTime.of(2026, 11, 15, 14, 0, 7).atZone(zone).toInstant().toEpochMilli()
        // The model only says how long; the sum is the phone's.
        assertEquals(base + 10 * 60_000L to true, Brain.time("+10m", zone, base))
        assertEquals(base + 30_000L, Brain.remindTime("+30s", zone, base))
        assertEquals(base + 90 * 60_000L, Brain.remindTime("+1h30m", zone, base))
        assertEquals(base + 2 * 86_400_000L, Brain.remindTime("+2d", zone, base))
        assertEquals(base + 3_600_000L + 5_000L, Brain.remindTime("+1h 5s", zone, base))
        assertEquals(base - 20 * 60_000L, Brain.remindTime("-20min", zone, base))
        assertEquals(10 * 60_000L, Brain.relative(" +10M "))
        // Not a time from now.
        assertNull(Brain.relative("+"))
        assertNull(Brain.relative("10m"))
        assertNull(Brain.relative("2026-11-12"))
        assertNull(Brain.relative("+10 minutos"))
    }

    @Test
    fun contextNamesItemsById() {
        val now = LocalDateTime.of(2026, 11, 11, 10, 0).atZone(zone).toInstant().toEpochMilli()
        val task = Entry(id = 12, kind = "task", title = "Contrato da torre", status = "doing", steps = Steps.write(listOf(Step("orçamento", true), Step("assinar"))), createdAt = now, updatedAt = now)
        val note = Entry(id = 40, kind = "note", title = "Senha do wifi", body = "abc", sensitive = true, createdAt = now, updatedAt = now)
        val ctx = Brain.context("o que eu tenho pra hoje?", now, zone, listOf(task), listOf(note))
        assertTrue(ctx, ctx.contains("AGORA: quarta-feira, 2026-11-11 10:00"))
        assertTrue(ctx.contains("#12 tarefa[doing]"))
        assertTrue(ctx.contains("[x] orçamento [ ] assinar"))
        assertTrue(ctx.contains("#40 nota"))
        assertTrue(ctx.contains("\"o que eu tenho pra hoje?\""))
    }

    @Test
    fun whatChangesLeastComesFirstTheMomentAndTheWordsLast() {
        val now = LocalDateTime.of(2026, 11, 11, 10, 0).atZone(zone).toInstant().toEpochMilli()
        val task = Entry(id = 12, kind = "task", title = "Contrato da torre", status = "doing", createdAt = now, updatedAt = now)
        val diary = Entry(id = 20, kind = "diary", title = "Quarta", body = "Acordei cedo.", createdAt = now, updatedAt = now)
        val last = Entry(id = 51, kind = "note", title = "Placa do carro", createdAt = now, updatedAt = now)
        val ctx = Brain.context("cheguei na estação", now, zone, listOf(task), emptyList(), recent = listOf(last), diary = diary)
        // A server caching the prompt's start (and the phone) reuse the open tasks and the day's diary.
        // The app's language first (it changes least of all), then the open tasks.
        assertTrue(ctx, ctx.startsWith("IDIOMA DO APP: Português\n\nTAREFAS ABERTAS:\n#12 "))
        val order = listOf("TAREFAS ABERTAS", "DIÁRIO DE HOJE", "ÚLTIMAS COISAS GUARDADAS", "AGORA:", "O QUE ELA DISSE").map { ctx.indexOf(it) }
        assertTrue(ctx, order.all { it >= 0 } && order == order.sorted())
        assertTrue(ctx.trimEnd().endsWith("\"cheguei na estação\""))
        // Two answers a minute apart differ only at the end.
        val later = Brain.context("cheguei na estação", now + 60_000, zone, listOf(task), emptyList(), recent = listOf(last), diary = diary)
        assertTrue(later.startsWith(ctx.substringBefore("\nAGORA:")))
    }

    @Test
    fun thePhoneKeepsTheInstructionsRun() {
        val prompt = Brain.chatml(Brain.SYSTEM, "§parte-dela§")
        assertTrue(prompt.startsWith(Brain.chatmlHead(Brain.SYSTEM)))
        assertTrue(Brain.chatmlHead(Brain.SYSTEM).endsWith("<|im_start|>user\n"))
        assertTrue(!Brain.chatmlHead(Brain.SYSTEM).contains("§parte-dela§"))
    }

    @Test
    fun contextShowsTheLastThingsKeptAndWhatALookupFound() {
        val now = LocalDateTime.of(2026, 11, 11, 10, 0).atZone(zone).toInstant().toEpochMilli()
        val last = Entry(id = 51, kind = "note", title = "Placa do carro", createdAt = now, updatedAt = now)
        val done = Entry(id = 30, kind = "task", title = "Pagar o IPVA", status = "done", doneAt = now - 86_400_000L, createdAt = now - 5 * 86_400_000L, updatedAt = now)
        val first = Brain.context("na verdade a placa termina em 7", now, zone, emptyList(), listOf(last), recent = listOf(last))
        assertTrue(first, first.contains("ÚLTIMAS COISAS GUARDADAS"))
        assertEquals(1, Regex("#51 nota").findAll(first).count()) // not repeated as a "lembrança"
        val second = Brain.context("o que eu fiz ontem?", now, zone, emptyList(), listOf(done), looked = "dia 2026-11-10")
        assertTrue(second, second.contains("RESULTADOS DA BUSCA (dia 2026-11-10)"))
        assertTrue(second.contains("#30 tarefa[done]"))
        assertTrue(second.contains("feito em 2026-11-10"))
        val nothing = Brain.context("o que eu fiz ontem?", now, zone, emptyList(), emptyList(), looked = "dia 2026-11-10")
        assertTrue(nothing.contains("NÃO ACHOU NADA"))
    }

    @Test
    fun chatmlIsLfmFormat() {
        val p = Brain.chatml("S", "U")
        // The assistant turn opens with the thinking turned off, as LFM3's template writes it.
        assertEquals("<|startoftext|><|im_start|>system\nS<|im_end|>\n<|im_start|>user\nU<|im_end|>\n<|im_start|>assistant\n<think></think>", p)
    }

    @Test
    fun stepsMatchLoosely() {
        assertTrue(Steps.same("Mandar o orçamento", "mandar o orcamento"))
        assertTrue(Steps.same("orçamento", "pedir orçamento pro fornecedor"))
        assertFalse(Steps.same("ligar", "pagar"))
    }

    /** "show_steps" (1.83): only the steps that matter under each task shown, however the model writes them. */
    @Test
    fun theStepsToShowAreReadHoweverTheyCome() {
        assertEquals(mapOf(12L to listOf("pedir o bolo"), 15L to listOf("a", "b")), Brain.parse("""{"reply":"x","show":[12,15],"show_steps":{"12":"pedir o bolo","#15":["a"," b ",""]}}""")!!.showSteps)
        assertEquals(mapOf(12L to listOf("a")), Brain.parse("""{"reply":"x","show_steps":[{"id":12,"steps":["a"]},{"steps":["sem id"]}]}""")!!.showSteps)
        assertEquals(emptyMap<Long, List<String>>(), Brain.parse("""{"reply":"x","show_steps":"nada"}""")!!.showSteps)
        // "today": in Hoje without touching the day.
        val p = Brain.parse("""{"update":[{"id":7,"today":true}],"create":[{"kind":"task","title":"Ligar","today":"true"}]}""")!!
        assertEquals(true, p.update.single().today)
        assertEquals(true, p.create.single().today)
    }

    /** "show" (1.83.2): items whole or steps alone, in order, however written; never the whole answer lost. */
    @Test
    fun whatAnswersIsReadAsItemsOrStepsAlone() {
        val p = Brain.parse("""{"reply":"x","show":[7,{"id":"#1","step":"assinatura"},{"id":2,"steps":["a",""]},"#4",{"step":"sem id"},12.7,{"id":3}]}""")!!
        assertEquals(listOf(ShowRef(7), ShowRef(1, "assinatura"), ShowRef(2, "a"), ShowRef(4), ShowRef(12), ShowRef(3)), p.shownRefs)
        assertEquals(listOf(7L, 1L, 2L, 4L, 12L, 3L), p.show)
        assertEquals(listOf(ShowRef(9)), Brain.parse("""{"show":9}""")!!.shownRefs)
    }
}
