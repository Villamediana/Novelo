package com.villamediana.novelo.social

import com.villamediana.novelo.data.Step
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The shared thing written by several phones at once: always the same in the end, nothing typed lost. */
class SharedDocTest {
    private val json = Json { ignoreUnknownKeys = true }

    /** A server log (in order) and phones that write locally and get the others' changes late, in log order. */
    private class World(n: Int) {
        val log = ArrayList<Op>()
        val docs = (0 until n).map { SharedDoc("s$it") }
        val seen = IntArray(n)
        val outbox = (0 until n).map { ArrayList<Op>() }

        fun write(i: Int, ops: List<Op>) { outbox[i] += ops }
        fun send(i: Int) { log += outbox[i]; outbox[i].clear() }
        fun receive(i: Int) {
            // Its own come back too (idempotent).
            while (seen[i] < log.size) docs[i].apply(log[seen[i]++])
        }
        fun settle() { docs.indices.forEach(::send); docs.indices.forEach(::receive) }
    }

    @Test fun twoWritingAtOnceKeepBothAndAgree() {
        val w = World(2)
        w.write(0, w.docs[0].edit("body", "Comprar pão"))
        w.settle()
        // At the same time: one at the start, the other at the end.
        w.write(0, w.docs[0].edit("body", "Hoje: Comprar pão"))
        w.write(1, w.docs[1].edit("body", "Comprar pão e leite"))
        w.settle()
        assertEquals("Hoje: Comprar pão e leite", w.docs[0].text("body"))
        assertEquals(w.docs[0].text("body"), w.docs[1].text("body"))
    }

    @Test fun sameSpotAtOnceIsTheSameOrderEverywhere() {
        val w = World(3)
        w.write(0, w.docs[0].edit("title", "ab"))
        w.settle()
        w.write(0, w.docs[0].edit("title", "aXb"))
        w.write(1, w.docs[1].edit("title", "aYb"))
        w.write(2, w.docs[2].edit("title", "aZZb"))
        w.send(2); w.send(0); w.send(1)
        (0..2).forEach(w::receive)
        val t = w.docs[0].text("title")
        assertEquals(t, w.docs[1].text("title"))
        assertEquals(t, w.docs[2].text("title"))
        assertEquals(6, t.length)
        assertTrue(t.startsWith("a") && t.endsWith("b") && "ZZ" in t)
    }

    @Test fun deletedWhileTheOtherWroteInside() {
        val w = World(2)
        w.write(0, w.docs[0].edit("body", "uma frase longa"))
        w.settle()
        w.write(0, w.docs[0].edit("body", "uma longa"))
        w.write(1, w.docs[1].edit("body", "uma frase bem longa"))
        w.settle()
        assertEquals(w.docs[0].text("body"), w.docs[1].text("body"))
        assertEquals("uma bem longa", w.docs[0].text("body"))
    }

    @Test fun manyPhonesTypingAtRandomAlwaysAgree() {
        val r = Random(7)
        repeat(30) { round ->
            val w = World(3)
            repeat(120) {
                val i = r.nextInt(3)
                val d = w.docs[i]
                when (r.nextInt(10)) {
                    in 0..5 -> {
                        val t = d.text("body")
                        val at = r.nextInt(t.length + 1)
                        val cut = if (t.isEmpty() || r.nextBoolean()) 0 else r.nextInt(minOf(4, t.length - at) + 1)
                        val word = (1..r.nextInt(1, 5)).map { ('a' + r.nextInt(26)) }.joinToString("")
                        w.write(i, d.edit("body", t.substring(0, at) + word + t.substring(at + cut)))
                    }
                    6 -> w.write(i, d.set("status", JsonPrimitive(listOf("todo", "doing", "done")[r.nextInt(3)])))
                    7 -> {
                        val s = d.steps().toMutableList()
                        when {
                            s.isEmpty() || r.nextBoolean() -> s.add(r.nextInt(s.size + 1), Step("passo ${r.nextInt(100)}"))
                            r.nextBoolean() -> s.removeAt(r.nextInt(s.size))
                            else -> r.nextInt(s.size).let { k -> s[k] = s[k].copy(done = !s[k].done) }
                        }
                        w.write(i, d.setSteps(s))
                    }
                    8 -> w.send(i)
                    else -> w.receive(i)
                }
            }
            w.settle()
            w.settle()
            val (a, b, c) = w.docs
            assertEquals("round $round", a.text("body"), b.text("body"))
            assertEquals("round $round", a.text("body"), c.text("body"))
            assertEquals(a.steps(), b.steps())
            assertEquals(a.steps(), c.steps())
            assertEquals(a.field("status"), c.field("status"))
            assertEquals(0, a.pending + b.pending + c.pending)
        }
    }

    @Test fun aCursorStaysWhereItWasAsTheOthersWrite() {
        val w = World(2)
        w.write(0, w.docs[0].edit("body", "bom dia"))
        w.settle()
        // Bia's cursor is after "bom" (index 3); Ana writes before it.
        val anchor = w.docs[1].anchor("body", 3)
        w.write(0, w.docs[0].edit("body", "um bom dia"))
        w.settle()
        assertEquals(6, w.docs[1].index("body", anchor))
        // The letter under it goes: the cursor stays where it was.
        w.write(0, w.docs[0].edit("body", "um bo dia"))
        w.settle()
        assertEquals(5, w.docs[1].index("body", anchor))
        assertEquals(0, w.docs[1].index("body", null))
    }

    @Test fun thePictureOfTheWholeMakesTheSameOnAnotherPhone() {
        val w = World(2)
        w.write(0, w.docs[0].edit("title", "Viagem"))
        w.write(0, w.docs[0].edit("body", "levar casaco"))
        w.write(0, w.docs[0].edit("body", "levar casaco e botas"))
        w.write(0, w.docs[0].edit("body", "levar botas"))
        w.write(0, w.docs[0].setSteps(listOf(Step("passagem", true), Step("hotel"))))
        w.write(0, w.docs[0].set("due", JsonPrimitive(123L)))
        w.settle()
        val whole = w.docs[0].whole()
        // Through the wire and onto a phone that has nothing, and onto one that has part of it.
        val wire = json.encodeToString(ListSerializer(Op.serializer()), whole)
        val fresh = SharedDoc("z").apply { applyAll(json.decodeFromString(ListSerializer(Op.serializer()), wire)) }
        assertEquals("Viagem", fresh.text("title"))
        assertEquals("levar botas", fresh.text("body"))
        assertEquals(listOf(Step("passagem", true), Step("hotel")), fresh.steps())
        assertEquals(JsonPrimitive(123L), fresh.field("due"))
        val partial = SharedDoc("y").apply { applyAll(w.log.take(2)); applyAll(whole) }
        assertEquals("levar botas", partial.text("body"))
        // New ids made after it are bigger than all it has seen.
        assertTrue(fresh.clock >= w.docs[0].clock)
    }

    @Test fun aChangeThatComesBeforeItsPlaceWaitsForIt() {
        val a = SharedDoc("a")
        val first = a.edit("body", "oi")
        val second = a.edit("body", "oi gente")
        val b = SharedDoc("b")
        b.applyAll(second)
        assertEquals(1, b.pending)
        b.applyAll(first)
        assertEquals(0, b.pending)
        assertEquals("oi gente", b.text("body"))
    }
}
