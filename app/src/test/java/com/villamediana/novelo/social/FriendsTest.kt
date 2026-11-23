package com.villamediana.novelo.social

import android.content.Context
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.NoveloDatabase
import com.villamediana.novelo.data.Step
import com.villamediana.novelo.mind.Steps
import com.villamediana.novelo.server.MemoryBox
import com.villamediana.novelo.server.NoveloServer
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Two phones (Ana and Bia) on the real Novelo server (novelo-server, run with Node): an invite by link,
 * accepted; a note shared and written by both at once — on the page, letter by letter, and from anywhere
 * else (the model, a tick in Hoje); where each one is; the friendship ended, the note left with each one.
 * Skipped where Node or novelo-server isn't (NOVELO_SERVER_DIR, NODE).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FriendsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val node = System.getenv("NODE") ?: "/opt/node/bin/node"
    private val serverDir = File(System.getenv("NOVELO_SERVER_DIR") ?: "../../novelo-server").absoluteFile.let { if (it.isDirectory) it else File("/root/novelo-server") }
    private lateinit var proc: Process
    private lateinit var url: String
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    private inner class Phone(val who: String) {
        val db: NoveloDatabase = NoveloDatabase.inMemory(context)
        val server = NoveloServer(OkHttpClient(), url, MemoryBox(), context.getSharedPreferences("server-$who-${System.nanoTime()}", 0), { "install-$who-${System.nanoTime()}" }, "1.84.0", "com.villamediana.novelo")
        val friends = Friends(db.social(), server, context.getSharedPreferences("friends-$who-${System.nanoTime()}", 0), url, hue = { if (who == "ana") 4 else 1 })
        val shares = Shares(db, friends, server, kotlinx.coroutines.GlobalScope, docThread = thread)
        suspend fun entry(id: Long) = db.entries().get(id)!!
    }

    private lateinit var ana: Phone
    private lateinit var bia: Phone

    @Before fun start() {
        assumeTrue("Node: $node", File(node).canExecute())
        assumeTrue("novelo-server: $serverDir", File(serverDir, "src/social.js").isFile)
        val port = ServerSocket(0).use { it.localPort }
        val data = tmp.newFolder("server")
        val env = File(data, ".env").apply { writeText("") }
        proc = ProcessBuilder(node, "--disable-warning=ExperimentalWarning", "server.js")
            .directory(serverDir)
            .redirectErrorStream(true)
            .redirectOutput(File(data, "log.txt"))
            .apply {
                environment()["PORT"] = port.toString()
                environment()["HOST"] = "127.0.0.1"
                environment()["DATA_DIR"] = File(data, "data").path
                environment()["NOVELO_ENV"] = env.path
            }
            .start()
        url = "http://127.0.0.1:$port"
        val http = OkHttpClient()
        val until = System.currentTimeMillis() + 20_000
        while (true) {
            val up = runCatching { http.newCall(Request.Builder().url("$url/health").build()).execute().use { it.isSuccessful } }.getOrDefault(false)
            if (up) break
            check(System.currentTimeMillis() < until) { "o servidor não subiu: " + File(data, "log.txt").readText() }
            Thread.sleep(100)
        }
        ana = Phone("ana")
        bia = Phone("bia")
    }

    @After fun stop() {
        if (::proc.isInitialized) {
            proc.destroy()
            proc.waitFor(5, TimeUnit.SECONDS)
        }
        if (::ana.isInitialized) ana.db.close()
        if (::bia.isInitialized) bia.db.close()
        thread.close()
    }

    /** Ana invites, Bia opens the link and accepts: friends, each one with the other's name. */
    private suspend fun befriend() {
        ana.friends.setName("Ana")
        bia.friends.setName("Bia")
        val link = ana.friends.invite()
        assertTrue(link, link.startsWith("$url/web/amigo#"))
        val (code, secret) = Friends.parse(link)!!
        // The secret never went to the server: only the link has it.
        val inv = bia.friends.peek(code, secret)
        assertEquals("Ana", inv.name)
        assertEquals(4, inv.hue)
        assertFalse(inv.mine)
        assertTrue(ana.friends.peek(code, secret).mine)
        val f = bia.friends.accept(inv)
        assertEquals("Ana", f.name)
        assertTrue(ana.friends.refresh())
        assertEquals(listOf("Bia"), ana.db.social().friends().map { it.name })
        // Used: nobody else gets in with it.
        val third = Phone("caio")
        third.friends.setName("Caio")
        assertTrue(runCatching { third.friends.peek(code, secret) }.exceptionOrNull() is Friends.Gone)
        third.db.close()
    }

    @Test fun anInviteByLinkMakesFriendsAndANewNameReachesTheOther() = runBlocking {
        befriend()
        // A link with the wrong secret: its card doesn't open (nobody can pass for her).
        val link = ana.friends.invite()
        val (code, _) = Friends.parse(link)!!
        assertTrue(runCatching { bia.friends.peek(code, ByteArray(16)) }.exceptionOrNull() is Friends.Forged)
        ana.friends.cancel(code)
        assertTrue(runCatching { bia.friends.peek(code, Friends.parse(link)!!.second) }.exceptionOrNull() is Friends.Gone)

        ana.friends.setName("Ana Clara")
        bia.friends.refresh()
        assertEquals("Ana Clara", bia.db.social().friends().single().name)
    }

    @Test fun aNoteSharedIsWrittenByBothAtOnceAndEachKeepsItWhenTheFriendshipEnds() = runBlocking {
        befriend()
        val now = System.currentTimeMillis()
        val id = ana.db.entries().insert(
            Entry(kind = "task", title = "Viagem", body = "levar casaco", status = "todo", steps = Steps.write(listOf(Step("passagem"), Step("hotel"))), createdAt = now, updatedAt = now,
                remindAt = now + 3_600_000, category = "Casa"),
        )
        val withBia = ana.db.social().friends().single().id
        ana.shares.share(id, listOf(withBia))
        bia.shares.sync()
        val row = bia.db.social().shared().single()
        assertFalse(row.owner)
        val theirs = bia.entry(row.entryId)
        assertEquals("task", theirs.kind)
        assertEquals("Viagem", theirs.title)
        assertEquals("levar casaco", theirs.body)
        assertEquals(listOf(Step("passagem"), Step("hotel")), Steps.read(theirs.steps))
        // What is hers stays hers: the reminder and the category didn't go.
        assertNull(theirs.remindAt)
        assertNull(theirs.category)
        assertEquals(listOf("Ana"), bia.shares.shared.value.values.single().people.map { it.name })

        // At once: Bia on the page typing in the title; Ana's text grows from elsewhere (the model joining news).
        val live = bia.shares.open(row.entryId) { "Bia" to 1 }!!
        withContext(thread) { live.local(Shares.TITLE, TextFieldValue("Viagem pra Floripa", TextRange(18))) }
        ana.db.entries().update(ana.entry(id).copy(body = "levar casaco e botas"))
        ana.shares.settle(ana.db.social().shared().single().doc)
        ana.shares.push(ana.db.social().shared().single().doc)
        bia.shares.settle(row.doc)
        bia.shares.push(row.doc)
        // A step ticked in Bia's Hoje (a plain write to the entry).
        bia.db.entries().update(bia.entry(row.entryId).copy(steps = Steps.write(listOf(Step("passagem", true), Step("hotel")))))
        bia.shares.settle(row.doc)
        bia.shares.push(row.doc)
        ana.shares.sync()
        bia.shares.sync()
        for (p in listOf(ana to id, bia to row.entryId)) {
            val e = p.first.entry(p.second)
            assertEquals("Viagem pra Floripa", e.title)
            assertEquals("levar casaco e botas", e.body)
            assertEquals(listOf(Step("passagem", true), Step("hotel")), Steps.read(e.steps))
        }
        // Ana's change came into Bia's open page, her cursor where it was.
        assertEquals("levar casaco e botas", withContext(thread) { live.body.text })
        assertEquals(TextRange(18), withContext(thread) { live.title.selection })
        // Ana's reminder is still only Ana's.
        assertNotNull(ana.entry(id).remindAt)

        // Done on Ana's phone: done on Bia's.
        ana.db.entries().update(ana.entry(id).copy(status = "done", doneAt = System.currentTimeMillis()))
        ana.shares.settle(ana.db.social().shared().single().doc)
        ana.shares.push(ana.db.social().shared().single().doc)
        bia.shares.sync()
        assertEquals("done", bia.entry(row.entryId).status)
        assertNotNull(bia.entry(row.entryId).doneAt)

        // Where Bia is: Ana sees it (her name, her color, the field, after "Floripa").
        val aLive = ana.shares.open(id) { "Ana" to 4 }!!
        withContext(thread) { live.focused(Shares.TITLE) }
        bia.shares.here(row, withContext(thread) { live.presence(typing = true) })
        ana.shares.pull(ana.db.social().shared().single().doc, hv = 0)
        val seen = withContext(thread) { aLive.people.single() }
        assertEquals("Bia", seen.name)
        assertEquals(1, seen.hue)
        assertEquals(Shares.TITLE, seen.field)
        assertEquals(18..18, withContext(thread) { aLive.cursorOf(seen, Shares.TITLE) })

        // Bia ends the friendship: it is no longer shared; each one keeps the task as it is now.
        bia.friends.unfriend(bia.db.social().friends().single().id)
        bia.shares.sync()
        ana.friends.refresh()
        ana.shares.sync()
        assertTrue(bia.db.social().shared().isEmpty())
        assertTrue(ana.db.social().shared().isEmpty())
        assertEquals("Viagem pra Floripa", bia.entry(row.entryId).title)
        assertEquals("Viagem pra Floripa", ana.entry(id).title)
        assertTrue(ana.db.social().friends().isEmpty())
    }

    @Test fun deletedByTheOwnerItEndsForEveryoneAndTheOthersKeepTheirs() = runBlocking {
        befriend()
        val now = System.currentTimeMillis()
        val id = ana.db.entries().insert(Entry(kind = "note", title = "Receita", body = "farinha, ovos", createdAt = now, updatedAt = now))
        ana.shares.share(id, listOf(ana.db.social().friends().single().id))
        bia.shares.sync()
        val theirs = bia.db.social().shared().single().entryId
        ana.db.entries().delete(id)
        ana.shares.settle(ana.db.social().shared().single().doc)
        bia.shares.sync()
        assertTrue(bia.db.social().shared().isEmpty())
        assertEquals("farinha, ovos", bia.entry(theirs).body)
    }
}
