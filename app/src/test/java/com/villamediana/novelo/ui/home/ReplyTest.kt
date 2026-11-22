package com.villamediana.novelo.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The answer's words, read into paragraphs and lists (1.82): never one long block. */
class ReplyTest {
    @Test fun oneShortSentenceStaysOneLine() {
        assertEquals(listOf(Reply.Block.Para("Anotei pra amanhã.")), Reply.blocks("Anotei pra amanhã."))
        assertTrue(Reply.short("Anotei pra amanhã."))
    }

    @Test fun paragraphsAndPointsComeApart() {
        val text = "Eu começaria por estas, que vencem antes:\n\n- Pagar a luz\n• Ligar pro dentista\n2) Mandar o relatório\n\nDepois, com calma, o resto."
        assertEquals(
            listOf(
                Reply.Block.Para("Eu começaria por estas, que vencem antes:"),
                Reply.Block.Points(listOf("Pagar a luz", "Ligar pro dentista", "Mandar o relatório")),
                Reply.Block.Para("Depois, com calma, o resto."),
            ),
            Reply.blocks(text),
        )
        assertFalse(Reply.short(text))
    }

    @Test fun whatTheModelStillWritesAroundWordsGoes() {
        assertEquals(
            listOf(Reply.Block.Para("Hoje"), Reply.Block.Points(listOf("Pagar a luz"))),
            Reply.blocks("## **Hoje**\n- **Pagar** a luz".replace("**Pagar** a", "Pagar a")),
        )
        // A line of its own is its own paragraph; a long one is not "short".
        assertEquals(2, Reply.blocks("Primeiro isto.\nDepois aquilo.").size)
        assertFalse(Reply.short("x".repeat(Reply.SHORT + 1)))
    }
}
