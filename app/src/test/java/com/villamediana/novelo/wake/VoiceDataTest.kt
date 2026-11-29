package com.villamediana.novelo.wake

import com.villamediana.novelo.data.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What GPT-Live gets back from the app: data to tell (the items under the answer too), not a sentence to read. */
class VoiceDataTest {
    @Test fun theItemsThatAnswerGoWithTheAnswerWithoutNumbersOrCodes() {
        val d = VoiceData.of(
            lang = "português do Brasil",
            said = "o que eu tenho pra hoje?",
            reply = "Aqui estão suas tarefas de hoje.",
            done = emptyList(),
            items = listOf(
                "#12 tarefa[todo] 2026-11-29 \"Pagar a luz\" · prazo 2026-11-29 18:00",
                "#40 tarefa[doing] 2026-11-28 \"Relatório\" · etapas: [x] rascunho [ ] revisar",
            ),
            meds = listOf("remédio#3 \"Losartana\" · 50 mg"),
        )
        assertTrue(d, d.contains("Resposta do app: Aqui estão suas tarefas de hoje."))
        assertTrue(d, d.contains("Itens que respondem (2):"))
        assertTrue(d, d.contains("- tarefa a fazer 2026-11-29 \"Pagar a luz\" · prazo 2026-11-29 18:00"))
        assertTrue(d, d.contains("tarefa em andamento"))
        assertTrue(d, d.contains("(feita) rascunho revisar"))
        assertTrue(d, d.contains("- remédio \"Losartana\" · 50 mg"))
        assertFalse(d, d.contains("#12"))
        assertFalse(d, d.contains("[todo]"))
        assertTrue(d, d.startsWith("DADOS DO APP"))
    }

    @Test fun whatWasDoneIsSaidAndManyItemsAreCounted() {
        val d = VoiceData.of(
            lang = "português do Brasil",
            said = "lembra de comprar leite amanhã",
            reply = "",
            done = listOf(VoiceData.Done(Outcome.CREATED, "#7 tarefa[todo] 2026-11-29 \"Comprar leite\" · prazo 2026-11-30"), VoiceData.Done(Outcome.DELETED, null)),
            items = (1..12).map { "#$it nota 2026-11-2$it \"Nota $it\"" },
            meds = emptyList(),
        )
        assertTrue(d, d.contains("- criado: tarefa a fazer 2026-11-29 \"Comprar leite\" · prazo 2026-11-30"))
        assertTrue(d, d.contains("- apagado\n"))
        assertTrue(d, d.contains("Itens que respondem (12):"))
        assertTrue(d, d.contains("- e mais 4"))
        assertFalse(d, d.contains("Nota 9\""))
    }

    @Test fun nothingFoundSaysSoAndItNeverGoesPastWhatGptLiveTakes() {
        val none = VoiceData.of("português do Brasil", "onde guardei o passaporte?", "", emptyList(), emptyList(), emptyList())
        assertTrue(none, none.contains("O app não achou nada sobre isso."))
        val long = VoiceData.of("espanhol", "x", "y".repeat(5_000), emptyList(), (1..8).map { "#$it nota \"" + "z".repeat(900) + "\"" }, emptyList())
        assertTrue(long.length <= VoiceData.MAX)
        assertEquals(true, VoiceData.failed("português do Brasil", "anota isso", "sem rede").contains("O app não conseguiu fazer agora: sem rede"))
    }

    @Test fun everythingTheAppSendsIsToldInTheAppsLanguageOnly() {
        // 1.85.5: one fixed language (the app's), named once on top — no more "the language she spoke".
        val all = listOf(
            VoiceData.of("espanhol", "what do I have today?", "Aqui estão suas tarefas.", emptyList(), listOf("#1 tarefa[todo] 2026-11-29 \"Pagar a luz\""), emptyList()),
            VoiceData.failed("espanhol", "x", "y"),
            VoiceData.note("espanhol", "No pude escuchar el pedido."),
        )
        for (d in all) {
            assertTrue(d, d.startsWith("DADOS DO APP — conte em espanhol, com suas palavras, bem curto.\n"))
            assertFalse(d, d.contains("IDIOMA EM QUE ELA"))
        }
        assertTrue(VoiceData.note("espanhol", "No pude escuchar el pedido.").endsWith("No pude escuchar el pedido."))
    }
}
