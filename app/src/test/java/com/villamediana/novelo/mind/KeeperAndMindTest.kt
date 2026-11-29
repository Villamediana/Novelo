package com.villamediana.novelo.mind

import androidx.test.core.app.ApplicationProvider
import com.villamediana.novelo.audio.Recorder
import com.villamediana.novelo.audio.Wav
import com.villamediana.novelo.data.Capture
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.NoveloDatabase
import com.villamediana.novelo.data.Outcome
import com.villamediana.novelo.data.Status
import com.villamediana.novelo.settings.t
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeeperAndMindTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: NoveloDatabase
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val now = LocalDateTime.of(2026, 11, 11, 10, 0).atZone(zone).toInstant().toEpochMilli()

    @Before fun open() { db = NoveloDatabase.inMemory(ApplicationProvider.getApplicationContext()) }
    @After fun close() { db.close() }

    private fun keeper() = Keeper(db, zone = { zone }, clock = { now })

    @Test
    fun createsWithTopicsLinksAndReminders() = runBlocking {
        val old = db.entries().insert(Entry(kind = "note", title = "Telefone do Pedro", createdAt = now - 1000, updatedAt = now - 1000))
        val plan = Brain.parse(
            """{"reply":"ok","create":[{"kind":"task","title":"Ligar pro Pedro","body":"sobre o contrato","due":"2026-11-12","remind_at":"2026-11-12T09:00","check_in_at":"2026-11-14","steps":["achar contrato","ligar"],"entities":[{"name":"Pedro","type":"person"},{"name":"contrato","type":"topic"}],"related":[$old, 999]}]}""",
        )!!
        val r = keeper().apply(plan, captureId = null)
        val id = r.outcomes.single().entryId
        assertEquals(Outcome.CREATED, r.outcomes.single().action)
        assertEquals(listOf(id), r.touched)
        val e = db.entries().get(id)!!
        assertEquals(Status.TODO, e.statusEnum)
        assertEquals(2, Steps.read(e.steps).size)
        assertTrue(!e.dueHasTime)
        assertNotNull(e.remindAt)
        assertEquals(LocalDateTime.of(2026, 11, 14, 9, 0), LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(e.checkInAt!!), zone))
        assertEquals(listOf("contrato", "Pedro"), db.graph().topicsOf(id).map { it.name })
        assertEquals(1, db.graph().allLinks().size) // 999 doesn't exist
    }

    @Test
    fun aTimeFromNowCountsFromWhenSheSaidItAndRingsAsAnAlarmUnlessSheSaysNot() = runBlocking {
        // Said 20 s before the answer came: "daqui a 10 minutos" is 10 minutes from then, to the second.
        val said = now - 20_000L
        val plan = Brain.parse("""{"reply":"ok","create":[{"kind":"task","title":"Tirar o bolo","remind_at":"+10m"},{"kind":"task","title":"Ligar pra mãe","remind_at":"+1h","alarm":false},{"kind":"note","title":"Água","remind_at":"+30s"}]}""")!!
        val r = keeper().apply(plan, captureId = null, saidAt = said)
        val (bolo, mae, agua) = r.outcomes.map { db.entries().get(it.entryId)!! }
        assertEquals(said + 10 * 60_000L, bolo.remindAt)
        assertTrue(bolo.alarm)
        assertEquals(said + 3_600_000L, mae.remindAt)
        assertTrue(!mae.alarm)
        assertEquals(said + 30_000L, agua.remindAt)
        // "Em 30 segundos", and the answer took longer than that (said 40 s ago): it rings right away, not never.
        val late = keeper().apply(Brain.parse("""{"reply":"ok","create":[{"kind":"note","title":"Chá","remind_at":"+30s"}]}""")!!, null, saidAt = now - 40_000L)
        assertEquals(now + 1_000L, db.entries().get(late.outcomes.single().entryId)!!.remindAt)
        // She changes her mind: only a notice, then an alarm again.
        keeper().apply(Brain.parse("""{"update":[{"id":${bolo.id},"alarm":false}]}""")!!, null)
        assertTrue(!db.entries().get(bolo.id)!!.alarm)
        keeper().apply(Brain.parse("""{"update":[{"id":${bolo.id},"alarm":true,"remind_at":"+5m"}]}""")!!, null, saidAt = now)
        val again = db.entries().get(bolo.id)!!
        assertTrue(again.alarm)
        assertEquals(now + 5 * 60_000L, again.remindAt)
    }

    @Test
    fun withTheAlarmOffInAjustesWhatHasATimeOnlyNotifiesUnlessSheAsksForIt() = runBlocking {
        val k = Keeper(db, zone = { zone }, clock = { now }, alarmByDefault = { false })
        val plan = Brain.parse(
            """{"reply":"ok","create":[{"kind":"task","title":"Tirar o bolo","remind_at":"+10m"},{"kind":"task","title":"Acordar","remind_at":"+1h","alarm":true}],
            "meds":[{"name":"Losartana","times":["08:00"]},{"name":"Vitamina D","times":["09:00"],"alarm":true}]}""",
        )!!
        val r = k.apply(plan, captureId = null, saidAt = now)
        val (bolo, acordar) = r.outcomes.map { db.entries().get(it.entryId)!! }
        assertTrue(!bolo.alarm)
        assertTrue(acordar.alarm)
        val (losartana, vitamina) = r.meds.map { db.meds().get(it)!! }
        assertTrue(!losartana.alarm)
        assertTrue(vitamina.alarm)
        // A medicine made by hand is born the same way.
        val lib = com.villamediana.novelo.data.Library(
            db,
            object : com.villamediana.novelo.mind.ReminderSync { override suspend fun sync(entryIds: List<Long>) {} },
            clock = { now },
            alarmByDefault = { false },
        )
        assertTrue(!db.meds().get(lib.newMed())!!.alarm)
    }

    @Test
    fun updatesStatusStepsAndTheText() = runBlocking {
        val id = db.entries().insert(
            Entry(kind = "task", title = "Contrato", body = "Fechar com o fornecedor novo.", status = "doing", steps = Steps.write(listOf(com.villamediana.novelo.data.Step("pedir orçamento"), com.villamediana.novelo.data.Step("assinar"))), checkInAt = now + 5000, createdAt = now, updatedAt = now),
        )
        val k = keeper()
        val r1 = k.apply(Brain.parse("""{"update":[{"id":$id,"steps_done":["pedir orcamento"],"append":"O fornecedor mandou o orçamento."}]}""")!!, null)
        assertEquals(Outcome.UPDATED, r1.outcomes.single().action)
        val e1 = db.entries().get(id)!!
        assertTrue(Steps.read(e1.steps)[0].done)
        // One text: the news joins it, nothing kept apart that says it again.
        assertEquals("Fechar com o fornecedor novo.\n\nO fornecedor mandou o orçamento.", e1.body)
        assertTrue(db.progress().latest(id, 5).isEmpty())

        val r2 = k.apply(Brain.parse("""{"update":[{"id":$id,"status":"done"}]}""")!!, null)
        assertEquals(Outcome.DONE, r2.outcomes.single().action)
        val e2 = db.entries().get(id)!!
        assertEquals(Status.DONE, e2.statusEnum)
        assertNull(e2.checkInAt) // nothing left to ask about
        assertEquals("done", db.progress().latest(id, 1).single().status)
        assertEquals("", db.progress().latest(id, 1).single().text)
    }

    @Test
    fun aDayToldThatIsAlsoNewsOfATaskGoesToTheTaskAndANewParagraphOfTodaysDiary() = runBlocking {
        val task = db.entries().insert(Entry(kind = "task", title = "Recibir a Alma en el aeropuerto", body = "Llega a São Paulo a las 9:00.", status = "doing", createdAt = now - 3000, updatedAt = now - 3000))
        val diary = db.entries().insert(Entry(kind = "diary", title = "Mi martes", body = "Me desperté temprano para ir al aeropuerto.", createdAt = now - 2000, updatedAt = now - 2000))
        // What the prompt asks for a story of the day that is also news: the task gets what is new
        // for it; today's diary gets the story as a paragraph of its own, nothing of it rewritten.
        val plan = Brain.parse(
            """{"reply":"Guardé en tu diario y en la tarea.","update":[{"id":$task,"append":"Ya llegué a la estación Luz; espero el Expreso Aeropuerto."},{"id":$diary,"append":"Ya llegué a la estación Luz y estoy esperando el Expreso Aeropuerto. Se sentó un señor a mi lado y comenzó a llamarme, pero por suerte estoy de audífonos."}]}""",
        )!!
        val r = keeper().apply(plan, captureId = null)
        assertEquals(listOf(Outcome.UPDATED, Outcome.UPDATED), r.outcomes.map { it.action })
        assertEquals("Llega a São Paulo a las 9:00.\n\nYa llegué a la estación Luz; espero el Expreso Aeropuerto.", db.entries().get(task)!!.body)
        val day = db.entries().get(diary)!!
        assertEquals("Mi martes", day.title)
        assertEquals(
            "Me desperté temprano para ir al aeropuerto.\n\nYa llegué a la estación Luz y estoy esperando el Expreso Aeropuerto. Se sentó un señor a mi lado y comenzó a llamarme, pero por suerte estoy de audífonos.",
            day.body,
        )
    }

    @Test
    fun theModelSeesTodaysDiaryToGoOnInIt() = runBlocking {
        db.entries().insert(Entry(kind = "diary", title = "Ayer", body = "Día largo.", createdAt = now - 86_400_000, updatedAt = now - 86_400_000))
        val today = db.entries().insert(Entry(kind = "diary", title = "Mi martes", body = "Me desperté temprano.", createdAt = now - 2000, updatedAt = now - 2000))
        val ears = object : Ears {
            override suspend fun transcribe(wav: File, from: Heard, onPiece: suspend (Heard) -> Unit, onPartial: (String) -> Unit): String = "Ya llegué a la estación Luz"
        }
        val thinker = object : Thinker {
            val prompts = mutableListOf<String>()
            override suspend fun seesImages() = false
            override suspend fun answer(system: String, user: String, image: ByteArray?): String {
                prompts += user
                return """{"reply":"ok","update":[{"id":$today,"append":"Ya llegué a la estación Luz."}]}"""
            }
        }
        val m = mind(ears, thinker)
        m.write("Ya llegué a la estación Luz")
        answered(m)
        val prompt = thinker.prompts.single()
        assertTrue(prompt, prompt.contains("DIÁRIO DE HOJE:\n#$today diário"))
        // Shown once, as today's diary — not again among the last things kept.
        assertEquals(prompt, 1, Regex("#$today ").findAll(prompt).count())
        assertEquals("Me desperté temprano.\n\nYa llegué a la estación Luz.", db.entries().get(today)!!.body)
    }

    @Test
    fun whatWasHeardWhileTalkingIsntHeardAgain() = runBlocking {
        var aheadCalls = 0
        var resumedFrom: Heard? = null
        val ears = object : Ears {
            override suspend fun ahead(wav: File, heard: Heard, at: Int, onPartial: (String) -> Unit): Pair<Heard, Int>? {
                aheadCalls++
                // One piece already whole while she talks; nothing more until she stops.
                return if (heard.pieces == 0) Heard("Hoje fui ao mercado", 1, "local:28") to 28 * Wav.RATE else null
            }
            override suspend fun transcribe(wav: File, from: Heard, onPiece: suspend (Heard) -> Unit, onPartial: (String) -> Unit): String {
                resumedFrom = from
                return from.text + " e comprei pão."
            }
        }
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"ok"}""")))
        val m = mind(ears, thinker, recorder = FakeRecorder { voiceFile() })
        assertTrue(m.startListening(locked = true))
        withTimeout(10_000) { while (aheadCalls == 0) kotlinx.coroutines.delay(50) }
        kotlinx.coroutines.delay(200)
        m.stopListening()
        val done = answered(m)
        // When she stopped it went on from the piece already heard (pieces cut the same way).
        assertEquals(Heard("Hoje fui ao mercado", 1, "local:28"), resumedFrom)
        assertEquals("Hoje fui ao mercado e comprei pão.", db.captures().get(done.captureId)!!.transcript)
    }

    @Test
    fun offlineItWaitsAndAsksToGoWhenTheNetworkIsBack() = runBlocking {
        val ears = object : Ears {
            override suspend fun transcribe(wav: File, from: Heard, onPiece: suspend (Heard) -> Unit, onPartial: (String) -> Unit): String = ""
        }
        var online = false
        val thinker = object : Thinker {
            override suspend fun seesImages() = false
            override suspend fun answer(system: String, user: String, image: ByteArray?): String =
                if (online) """{"reply":"ok","create":[{"kind":"note","title":"Senha do wifi","body":"girassol"}]}""" else throw java.io.IOException("no network")
        }
        var asked = 0
        val m = mind(ears, thinker, offline = { asked++ })
        m.write("anota a senha do wifi: girassol")
        val problem = withTimeout(10_000) { m.told.first { it is MindState.Problem } as MindState.Problem }
        assertTrue(problem.message, problem.message.contains("internet"))
        assertEquals(1, asked)
        // Kept: when the network is back (what the scheduled work does), it goes through.
        online = true
        m.retryPending()
        withTimeout(10_000) { m.state.first { it is MindState.Answer } }
        assertEquals(listOf("Senha do wifi"), db.entries().all().map { it.title })
    }

    @Test
    fun oldAndamentoJoinsTheText() = runBlocking {
        val task = db.entries().insert(Entry(kind = "task", title = "Recibir a Alma", body = "Voy al aeropuerto a pasar un tiempo con Alma.", status = "doing", createdAt = now, updatedAt = now))
        val bare = db.entries().insert(Entry(kind = "task", title = "Mudança", status = "todo", createdAt = now, updatedAt = now))
        db.progress().insert(com.villamediana.novelo.data.Progress(entryId = task, at = now + 2, text = "Llega a São Paulo a las 9:00.", status = null))
        db.progress().insert(com.villamediana.novelo.data.Progress(entryId = task, at = now + 1, text = "Vuelve antes de la misión.", status = "doing"))
        db.progress().insert(com.villamediana.novelo.data.Progress(entryId = task, at = now + 3, text = "", status = "waiting"))
        db.progress().insert(com.villamediana.novelo.data.Progress(entryId = bare, at = now, text = " caixas prontas ", status = null))
        com.villamediana.novelo.data.NoveloDatabase.MIGRATION_2_3.migrate(db.openHelper.writableDatabase)
        assertEquals("Voy al aeropuerto a pasar un tiempo con Alma.\n\nVuelve antes de la misión.\n\nLlega a São Paulo a las 9:00.", db.entries().get(task)!!.body)
        assertEquals("caixas prontas", db.entries().get(bare)!!.body)
        assertTrue(db.progress().latest(task, 10).all { it.text.isEmpty() })
        assertEquals(3, db.progress().latest(task, 10).size) // the status changes stay
    }

    @Test
    fun unknownIdsAreIgnoredAndDeleteWorks() = runBlocking {
        val id = db.entries().insert(Entry(kind = "note", title = "x", createdAt = now, updatedAt = now))
        val r = keeper().apply(Brain.parse("""{"update":[{"id":12345,"status":"done"},{"id":$id,"delete":true}]}""")!!, null)
        assertEquals(listOf(Outcome(id, Outcome.DELETED)), r.outcomes)
        assertNull(db.entries().get(id))
    }

    // ------------------------------------------------------------------ the whole path

    private class FakeEars(val text: String) : Ears {
        var heard = 0
        override suspend fun transcribe(wav: File, from: Heard, onPiece: suspend (Heard) -> Unit, onPartial: (String) -> Unit): String { heard++; onPartial(text.take(5)); return text }
    }

    private class FakeThinker(val answers: ArrayDeque<String>) : Thinker {
        val prompts = mutableListOf<String>()
        override suspend fun seesImages() = false
        override suspend fun answer(system: String, user: String, image: ByteArray?): String { prompts += user; return answers.removeFirst() }
    }

    private object NoMic : com.villamediana.novelo.mind.MicHolder { override fun hold() {}; override fun release() {} }

    /** What the app asked the background holder, in order. */
    private class Holder : com.villamediana.novelo.mind.MicHolder {
        val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
        @Volatile var working = false
        override fun hold() { calls += "hold" }
        override fun release() { calls += "release" }
        override fun working(on: Boolean) { working = on; calls += "working:$on" }
        override fun closingSoon(ticks: Int) { calls += "soon:$ticks" }
        override fun closedByItself() { calls += "closed" }
    }

    /** A microphone that "records" a ready WAV. */
    private class FakeRecorder(val wav: () -> File) : Recorder() {
        var starts = 0
        private var on = false
        /** How it seems while "recording": quiet this long, open this long, her voice heard or not. */
        @Volatile var quiet = 0L
        @Volatile var open = 0L
        @Volatile var voice = false
        override val isRecording: Boolean get() = on
        override fun quietMs(): Long = if (on) quiet else 0L
        override fun elapsedMs(): Long = if (on) open else 0L
        override val heardVoice: Boolean get() = voice
        override fun start(target: File): Boolean { starts++; on = true; return true }
        override fun stop(): Pair<File, Long>? { if (!on) return null; on = false; return wav() to 2000L }
    }
    private class Synced : ReminderSync { val ids = mutableListOf<Long>(); override suspend fun sync(entryIds: List<Long>) { ids += entryIds } }
    private object NoPhotos : PhotoReader { override suspend fun text(file: File) = ""; override suspend fun jpeg(file: File, side: Int) = ByteArray(0) }

    /** Omni, as the tests have it: says [photo] for every photo and [files] in turn for the files; keeps what it was asked. */
    private class Says(val photo: String? = null, vararg files: String) : About {
        private val next = ArrayDeque(files.toList())
        val photos = mutableListOf<ByteArray>()
        val asked = mutableListOf<Pair<FileSeen, String?>>()
        override suspend fun photo(image: ByteArray): String? { photos += image; return photo }
        override suspend fun file(file: FileSeen, said: String?, look: ByteArray?): String? { asked += file to said; return next.removeFirstOrNull() }
    }

    private fun mind(ears: Ears, thinker: Thinker, sync: ReminderSync = Synced(), recorder: Recorder = Recorder(), mic: com.villamediana.novelo.mind.MicHolder = NoMic, scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO), photos: PhotoReader = NoPhotos, offline: () -> Unit = {}, peek: FilePeek = NoPeek, about: About = NoAbout, near: Nearby = Nearby.NONE, answerFor: Long = Mind.ANSWER_MS, online: () -> Boolean = { true }) = Mind(
        scope = scope,
        db = db, recorder = recorder, hearing = ears, thinking = thinker, keeper = keeper(), reminders = sync,
        photos = photos, mic = mic, dir = tmp.root, zone = { zone }, clock = { now }, offline = offline, peek = peek, about = about, near = near,
        answerFor = answerFor, online = online,
    )

    private fun voiceFile(): File = tmp.newFile("v.wav").also { f ->
        Wav.write(f, FloatArray(Wav.RATE * 2) { (0.3 * sin(2 * PI * 200 * it / Wav.RATE)).toFloat() })
    }

    private suspend fun answered(m: Mind): MindState.Answer = withTimeout(10_000) {
        m.told.first { it is MindState.Answer || it is MindState.Problem }.let { it as? MindState.Answer ?: error("problem: $it") }
    }

    @Test
    fun whatTheVoiceCommandHeardGoesThroughTheLineAndItsAnswerComesBackToTheCall() = runBlocking {
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Anotei: comprar o bico da mamadeira.","create":[{"kind":"task","title":"Comprar o bico da mamadeira"}]}""")))
        val ears = FakeEars("não deveria ouvir")
        val m = mind(ears, thinker)
        val got = m.spoken("lembra de comprar o bico da mamadeira") as MindState.Answer
        assertEquals("Anotei: comprar o bico da mamadeira.", got.reply)
        // Spoken, not written: the model reads what she said; nothing is heard again (it is already words).
        assertTrue(thinker.prompts.single().contains("lembra de comprar o bico da mamadeira"))
        assertEquals(0, ears.heard)
        val c = db.captures().get(got.captureId)!!
        assertEquals("voice", c.source)
        assertEquals(Capture.DONE, c.state)
        assertEquals("Comprar o bico da mamadeira", db.entries().get(got.outcomes.single().entryId)!!.title)
        // And it is what the app shows when she opens it, like anything said.
        assertEquals(got.captureId, (m.state.value as MindState.Answer).captureId)
        // Nothing said: nothing asked.
        assertNull(m.spoken("   "))
    }

    @Test
    fun oneStopIsEnoughAndTheWorkKeepsTheAppGoing() = runBlocking {
        val ears = FakeEars("lembrar de comprar pão")
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Anotei.","create":[{"kind":"task","title":"Comprar pão"}]}""")))
        val holder = Holder()
        var n = 0
        val rec = FakeRecorder { voiceFile().also { n++ }.let { f -> File(tmp.root, "v$n.wav").also { f.renameTo(it) } } }
        val m = mind(ears, thinker, recorder = rec, mic = holder)

        assertTrue(m.startListening(locked = true))
        assertTrue(m.state.value is MindState.Listening)
        m.stopListening()
        // One stop: the screen leaves "ouvindo" at once and the button is free — what she said goes
        // to the line under it (it used to take the whole screen until it was done).
        assertTrue("${m.state.value}", m.state.value is MindState.Idle)
        val a = answered(m)
        assertEquals("Anotei.", a.reply)
        // The background was held from before the microphone let go until the work was done.
        withTimeout(5_000) { while (holder.working) kotlinx.coroutines.delay(20) }
        val calls = holder.calls.toList()
        assertEquals(listOf("hold", "working:true", "release"), calls.take(3))
        assertEquals("working:false", calls.last())

        // And the button records again right away.
        assertTrue(m.startListening(locked = false))
        assertEquals(2, rec.starts)
        m.cancelListening()
    }

    @Test
    fun whatShesaysGoesToALineAndTheButtonStaysFree() = runBlocking {
        val thinker = StuckThinker("""{"reply":"Anotei.","create":[{"kind":"note","title":"Ideia"}]}""")
        var n = 0
        val rec = FakeRecorder { voiceFile().let { f -> File(tmp.root, "q${++n}.wav").also { f.renameTo(it) } } }
        val m = mind(FakeEars("uma ideia"), thinker, recorder = rec)

        // The first thing said goes through (and hangs on the thinking)…
        assertTrue(m.startListening(locked = true))
        m.stopListening()
        assertTrue(m.state.value is MindState.Idle)
        withTimeout(5_000) { m.going.first { it?.stage == Stage.THINKING } }
        val first = withTimeout(5_000) { m.line.first { it.singleOrNull()?.text == "uma ideia" } }.single()
        assertEquals(Waiting.Where.GOING, first.where)
        assertEquals(first.id, m.going.value!!.captureId)

        // …and she says two more meanwhile: each waits its turn, in the order said.
        repeat(2) {
            assertTrue(m.startListening(locked = true))
            assertTrue(m.state.value is MindState.Listening)
            m.stopListening()
            assertTrue(m.state.value is MindState.Idle)
        }
        val line = withTimeout(5_000) { m.line.first { it.size == 3 && it.count { w -> w.where == Waiting.Where.IN_LINE } == 2 } }
        assertEquals(Waiting.Where.GOING, line[0].where)
        assertEquals(line.map { it.id }.sorted(), line.map { it.id })
        assertEquals(3, rec.starts)

        // One waiting is thrown away (a swipe): it leaves the line and never goes.
        m.discard(line[2].id)
        withTimeout(5_000) { m.line.first { it.size == 2 } }

        // The one going through ends: its answer shows, the next takes its turn by itself.
        thinker.stuck = false
        val a = withTimeout(10_000) { m.state.first { it is MindState.Answer } } as MindState.Answer
        assertEquals(first.id, a.captureId)
        withTimeout(10_000) { m.line.first { it.isEmpty() } }
        assertNull(m.going.value)
        assertEquals(2, db.entries().all().size)
        assertNull(db.captures().get(line[2].id))
    }

    @Test
    fun withoutANetworkItWaitsAtOnceAndGoesWhenItIsBack() = runBlocking {
        var asked = 0
        var net = false
        var thought = 0
        val thinker = object : Thinker {
            override suspend fun seesImages() = false
            override suspend fun needsNet() = true
            override suspend fun answer(system: String, user: String, image: ByteArray?): String {
                thought++
                return """{"reply":"Anotei.","create":[{"kind":"note","title":"Nota $thought"}]}"""
            }
        }
        val m = mind(FakeEars("no metrô"), thinker, offline = { asked++ }, online = { net })
        // Three things said with no network at all: none is even tried, each says why and waits.
        val ids = (1..3).map { db.captures().insert(Capture(createdAt = now + it, source = "voice", audioPath = voiceFile().let { f -> File(tmp.root, "m$it.wav").also { to -> f.renameTo(to) } }.path, durationMs = 2000, state = Capture.RECORDED)) }
        ids.forEach(m::retry)
        val line = withTimeout(10_000) { m.line.first { it.size == 3 && it.all { w -> w.where == Waiting.Where.LATER } } }
        assertEquals(0, thought)
        assertEquals(3, asked)
        assertTrue(line.all { it.message!!.contains("internet") })
        // Heard on the phone meanwhile: the words are already there.
        assertTrue(line.all { it.text == "no metrô" })
        assertTrue(m.state.value is MindState.Idle)
        assertTrue(ids.all { db.captures().get(it)!!.state == Capture.FAILED })

        // The network is back: they go by themselves, one by one, in the order said.
        net = true
        m.networkBack()
        withTimeout(10_000) { m.line.first { it.isEmpty() } }
        assertEquals(listOf("Nota 1", "Nota 2", "Nota 3"), db.entries().all().sortedBy { it.id }.map { it.title })
        assertTrue(ids.all { db.captures().get(it)!!.state == Capture.DONE })
        // Nothing left waiting for a network: another "back" does nothing.
        m.networkBack()
        kotlinx.coroutines.delay(200)
        assertEquals(3, thought)
    }

    @Test
    fun anEarOutOnTheNetworkIsNotTriedWithoutOne() = runBlocking {
        var heard = 0
        val ears = object : Ears {
            override suspend fun needsNet() = true
            override suspend fun transcribe(wav: File, from: Heard, onPiece: suspend (Heard) -> Unit, onPartial: (String) -> Unit): String {
                heard++
                return "comprar pão"
            }
        }
        var net = false
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Anotei.","create":[{"kind":"task","title":"Comprar pão"}]}""")))
        val m = mind(ears, thinker, online = { net })
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = voiceFile().path, durationMs = 2000, state = Capture.RECORDED))
        m.retry(id)
        val w = withTimeout(10_000) { m.line.first { it.singleOrNull()?.where == Waiting.Where.LATER } }.single()
        assertEquals(0, heard)
        assertEquals("", w.text)
        // Not heard yet: the line tells it by how long it is.
        assertEquals(2000L, w.durationMs)
        // The recording is all there, to be heard when it can.
        assertEquals(Capture.RECORDED, db.captures().get(id)!!.state)
        net = true
        m.networkBack()
        withTimeout(10_000) { m.line.first { it.isEmpty() } }
        assertEquals(1, heard)
        assertEquals(listOf("Comprar pão"), db.entries().all().map { it.title })
    }

    @Test
    fun theOneGoingThroughCanBeThrownAwayAndAnAnswerWaitsForHerToStopTalking() = runBlocking {
        val thinker = StuckThinker("""{"reply":"Anotei.","create":[{"kind":"note","title":"Ideia"}]}""")
        val rec = FakeRecorder { voiceFile() }
        val m = mind(FakeEars("uma ideia"), thinker, recorder = rec)
        val gone = db.captures().insert(Capture(createdAt = now, source = Capture.TEXT, transcript = "isso não", state = Capture.RECORDED))
        m.retry(gone)
        withTimeout(5_000) { m.going.first { it?.captureId == gone && it.stage == Stage.THINKING } }
        // Thrown away while it goes: stopped, out of the line, nothing kept.
        m.discard(gone)
        withTimeout(5_000) { m.line.first { it.isEmpty() } }
        assertNull(db.captures().get(gone))
        assertEquals(1, thinker.stops)
        thinker.stuck = false
        kotlinx.coroutines.delay(200)
        assertEquals(0, db.entries().all().size)
        assertTrue(m.state.value is MindState.Idle)

        // Something written goes through while she is talking: its answer doesn't cut in…
        assertTrue(m.startListening(locked = true))
        m.write("anota uma ideia")
        withTimeout(10_000) { m.told.first { it is MindState.Answer } }
        assertTrue(m.state.value is MindState.Listening)
        // …it shows when she is done.
        m.cancelListening()
        assertEquals("Anotei.", (m.state.value as MindState.Answer).reply)
    }

    @Test
    fun aMicrophoneForgottenOpenClosesByItselfAndNothingIsKept() = runBlocking {
        val holder = Holder()
        val rec = FakeRecorder { voiceFile() }.apply { quiet = Mind.QUIET_MS }
        val m = mind(FakeEars("nada"), FakeThinker(ArrayDeque()), recorder = rec, mic = holder)
        assertTrue(m.startListening(locked = true))
        val p = withTimeout(10_000) { m.told.first { it is MindState.Problem } } as MindState.Problem
        // She is told why it closed (and the phone buzzed), and there is nothing to hear or keep.
        assertTrue(p.message, p.message.contains("2"))
        assertNull(p.captureId)
        assertTrue(holder.calls.toString(), "closed" in holder.calls)
        assertTrue(!rec.isRecording)
        assertTrue(db.captures().unfinished().isEmpty())
        // And the button records again.
        assertTrue(m.startListening(locked = false))
        m.cancelListening()
    }

    @Test
    fun quietAfterSheSpokeItClosesAndWhatSheSaidGoesOn() = runBlocking {
        val holder = Holder()
        val rec = FakeRecorder { voiceFile() }.apply { voice = true; quiet = Mind.QUIET_MS }
        val m = mind(FakeEars("comprar pão"), FakeThinker(ArrayDeque(listOf("""{"reply":"Anotei."}"""))), recorder = rec, mic = holder)
        assertTrue(m.startListening(locked = true))
        assertEquals("Anotei.", answered(m).reply)
        assertTrue(holder.calls.toString(), "closed" in holder.calls)
    }

    @Test
    fun openTooLongItClosesEvenWithSound() = runBlocking {
        val rec = FakeRecorder { voiceFile() }.apply { voice = true; open = Mind.LONGEST_MS }
        val m = mind(FakeEars("e a novela continua"), FakeThinker(ArrayDeque(listOf("""{"reply":"Guardei."}"""))), recorder = rec)
        assertTrue(m.startListening(locked = true))
        assertEquals("Guardei.", answered(m).reply)
    }

    @Test
    fun nearTheLongestSheFeelsItMoreTheCloserItGets() = runBlocking {
        val holder = Holder()
        val rec = FakeRecorder { voiceFile() }.apply { voice = true }
        val m = mind(FakeEars("uma história longa"), FakeThinker(ArrayDeque(listOf("""{"reply":"Guardei."}"""))), recorder = rec, mic = holder)
        assertTrue(m.startListening(locked = true))
        // The screen knows when it closes.
        assertEquals(now + Mind.LONGEST_MS, (m.state.value as MindState.Listening).closesAt)
        suspend fun after(open: Long, call: String) {
            rec.open = open
            withTimeout(5_000) { while (call !in holder.calls) kotlinx.coroutines.delay(50) }
        }
        after(Mind.LONGEST_MS - 110_000, "soon:1")
        after(Mind.LONGEST_MS - 55_000, "soon:2")
        after(Mind.LONGEST_MS - 25_000, "soon:3")
        assertTrue("${m.state.value}", m.state.value is MindState.Listening)
        after(Mind.LONGEST_MS, "closed")
        assertEquals("Guardei.", answered(m).reply)
        // (The answer is told a moment before the work lets go of the background: the calls are read once it has.)
        withTimeout(5_000) { while (holder.working) kotlinx.coroutines.delay(20) }
        // Each warning once, in order, and then it closed.
        assertEquals(listOf("soon:1", "soon:2", "soon:3", "closed"), synchronized(holder.calls) { holder.calls.filter { it.startsWith("soon") || it == "closed" } })
    }

    @Test
    fun theAnswerStaysUntilClosedAndComesBackWhenTheAppOpensAgain() = runBlocking {
        val m = mind(FakeEars("x"), FakeThinker(ArrayDeque(listOf("""{"reply":"Anotei."}"""))), answerFor = 500)
        m.write("comprar pão")
        val a = answered(m)
        // It doesn't go by itself (1.82: 30 s was too little)…
        kotlinx.coroutines.delay(1_500)
        assertTrue("${m.state.value}", m.state.value is MindState.Answer)
        // …and the app opened again (a new Mind) still has it.
        val again = mind(FakeEars("x"), FakeThinker(ArrayDeque()))
        assertEquals(a.captureId, (withTimeout(5_000) { again.state.first { it is MindState.Answer } } as MindState.Answer).captureId)
        // Closed by hand, it stays closed.
        again.dismiss()
        val third = mind(FakeEars("x"), FakeThinker(ArrayDeque()), answerFor = 500)
        kotlinx.coroutines.delay(500)
        assertEquals(MindState.Idle, third.state.value)
        // A word that asks nothing of her still goes by itself.
        third.problem("Não ouvi nada.")
        withTimeout(5_000) { third.state.first { it == MindState.Idle } }
        Unit
    }

    @Test
    fun anItemPutInTheWrongPlaceIsOrganizedAgainWhereSheChose() = runBlocking {
        val said = db.captures().insert(Capture(createdAt = now - 60_000, source = Capture.TEXT, transcript = "trocar o pneu do carro essa semana", state = Capture.DONE))
        val note = db.entries().insert(Entry(kind = "note", title = "Trocar o pneu", body = "Do carro, essa semana.", captureId = said, createdAt = now - 60_000, updatedAt = now - 60_000))
        db.captures().update(db.captures().get(said)!!.copy(outcomes = """[{"entryId":$note,"action":"created","photos":true}]"""))
        val photo = db.captures().insert(Capture(createdAt = now - 60_000, source = "photo", imagePath = tmp.newFile("pneu.jpg").path, state = Capture.DONE, partOf = said))
        // The model writes it as a note again: where she chose wins.
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Virou tarefa.","create":[{"kind":"note","title":"Trocar o pneu do carro","steps":["ver o preço","levar na borracharia"]}]}""")))
        val m = mind(FakeEars(""), thinker)
        m.reclassify(note, "task")
        val a = answered(m)
        assertEquals("Virou tarefa.", a.reply)
        assertNull(db.entries().get(note))
        val task = db.entries().all().single()
        assertEquals(com.villamediana.novelo.data.Kind.TASK, task.kindEnum)
        assertEquals(listOf("ver o preço", "levar na borracharia"), Steps.read(task.steps).map { it.text })
        // What she said back then and the photo she sent are the new one's.
        assertEquals(said, task.captureId)
        assertEquals(listOf(photo), com.villamediana.novelo.data.Attached.photosOf(task.id, db.backup().captures()).map { it.id })
        val prompt = thinker.prompts.single()
        assertTrue(prompt, prompt.contains("ELA ESCOLHEU ONDE ISTO VAI: tarefa") && prompt.contains("O QUE ELA DISSE NA HORA (só pra entender): \"trocar o pneu do carro essa semana\""))
        assertTrue(prompt, prompt.trimEnd().endsWith("O ITEM, COMO ESTÁ ESCRITO:\n\"Trocar o pneu\nDo carro, essa semana.\""))
        // The item leaving isn't in the context (the model mustn't change it instead).
        assertTrue(prompt, !prompt.contains("#$note "))
    }

    @Test
    fun nothingMadeWhereSheChoseLeavesTheItemAsItWas() = runBlocking {
        val note = db.entries().insert(Entry(kind = "note", title = "Trocar o pneu", createdAt = now - 60_000, updatedAt = now - 60_000))
        val m = mind(FakeEars(""), FakeThinker(ArrayDeque(listOf("""{"reply":"Hm."}"""))))
        m.reclassify(note, "med")
        val p = withTimeout(10_000) { m.told.first { it is MindState.Problem } } as MindState.Problem
        assertEquals(t(com.villamediana.novelo.R.string.redo_failed), p.message)
        assertEquals("Trocar o pneu", db.entries().get(note)!!.title)
        withTimeout(10_000) { while (!m.idle) kotlinx.coroutines.delay(20) }
        assertTrue(db.captures().unfinished().isEmpty())
    }

    @Test
    fun aSoundWorthKeepingStaysWithWhatCameOfIt() = runBlocking {
        val ears = FakeEars("lembra dessa música que eu inventei")
        val sung = """{"reply":"Guardei a música.","create":[{"kind":"note","title":"Música que eu inventei"}],"keep_audio":true}"""
        val plain = """{"reply":"Anotei.","create":[{"kind":"task","title":"Comprar pão"}]}"""
        val thinker = FakeThinker(ArrayDeque(listOf(sung, plain)))
        var n = 0
        val rec = FakeRecorder { voiceFile().also { n++ }.let { f -> File(tmp.root, "v$n.wav").also { f.renameTo(it) } } }
        val m = mind(ears, thinker, recorder = rec)

        assertTrue(m.startListening(locked = true))
        m.stopListening()
        answered(m)
        m.dismiss()
        val kept = db.backup().captures().single()
        assertTrue(kept.sound)
        assertTrue(File(kept.audioPath!!).isFile)
        val note = db.entries().all().single()
        assertEquals(listOf(kept.id), com.villamediana.novelo.data.Library(db, Synced()).sounds(note).first().map { it.id })

        // Where the words are enough, the recording goes.
        assertTrue(m.startListening(locked = true))
        m.stopListening()
        withTimeout(10_000) { while (thinker.prompts.size < 2 || !m.idle) kotlinx.coroutines.delay(20) }
        val other = db.backup().captures().first { it.id != kept.id }
        assertTrue(!other.sound)
        assertNull(other.audioPath)
        assertTrue(!File(tmp.root, "v2.wav").exists())
    }

    private fun jpegFile(name: String): File = File(tmp.root, name).apply { writeBytes(ByteArray(1024) { it.toByte() }) }

    @Test
    fun photosWaitAndGoWithWhatSheSays() = runBlocking {
        val made = """{"reply":"Anotei: comprar pra Alma.","create":[{"kind":"task","title":"Comprar o tênis azul pra Alma","photos":true}]}"""
        val thinker = FakeThinker(ArrayDeque(listOf(made)))
        val omni = Says("tênis azul numa vitrine")
        val m = mind(FakeEars(""), thinker, about = omni)
        m.stage(listOf(jpegFile("a.jpg") to now - 60_000, jpegFile("b.jpg") to now - 30_000, jpegFile("c.jpg") to now))
        assertEquals(3, m.staged.value.size)
        // One let go before sending.
        m.unstage(m.staged.value[2])
        assertEquals(2, m.staged.value.size)

        m.write("lembra de comprar isso pra Alma")
        answered(m)
        assertTrue(m.staged.value.isEmpty())
        // One look for all: what she wrote with the two photos.
        val prompt = thinker.prompts.single()
        // Each photo numbered, with what Omni said it shows (one look each: they may be of different things).
        assertTrue(prompt, prompt.contains("AS FOTOS QUE ELA MANDOU JUNTO (2):\n1. 2026-11-11 09:59 · o que se vê: tênis azul numa vitrine\n2. "))
        assertEquals(2, omni.photos.size)
        // What was sent with it is not "the last talk".
        assertTrue(prompt, !prompt.contains("ANTES DISSO"))
        val said = db.backup().captures().single { it.source == Capture.TEXT }
        val sent = db.captures().attachedTo(said.id)
        assertEquals(2, sent.size)
        assertTrue(sent.all { it.description == "tênis azul numa vitrine" && it.state == Capture.DONE && File(it.imagePath!!).isFile })
        // They stay with the task, and the day's diary shows them too.
        val task = db.entries().all().single { it.kindEnum == com.villamediana.novelo.data.Kind.TASK }
        val lib = com.villamediana.novelo.data.Library(db, Synced())
        assertEquals(sent.map { it.id }, lib.photosOf(task.id).first().map { it.id })
        val day = DayDiary.bounds(now, zone)
        assertEquals(1, db.entries().diariesBetween(day.first, day.last).size)
    }

    /** A file picked on the phone, its bytes anything. */
    private fun picked(name: String): File = File(tmp.root, "incoming-$name").apply { writeBytes(ByteArray(2048) { it.toByte() }) }

    /** Reads "the first page" of every file as [start]. */
    private class FirstPage(val start: String) : FilePeek {
        val peeked = mutableListOf<String>()
        override suspend fun peek(file: File, name: String, mime: String?): String { peeked += name; return start }
    }

    @Test
    fun aFileSentAloneGoesToTheNoteTheModelMakesForIt() = runBlocking {
        val made = """{"reply":"Guardei seu currículo.","create":[{"kind":"note","title":"Meu currículo","files":true}]}"""
        val thinker = FakeThinker(ArrayDeque(listOf(made)))
        val peek = FirstPage("Miguel Villamediana · Desenvolvedor de software · São Paulo")
        val omni = Says(null, "currículo do Miguel, desenvolvedor")
        val m = mind(FakeEars(""), thinker, peek = peek, about = omni)
        m.stageFiles(listOf(picked("a") to "CV Miguel 2026.pdf"))
        assertEquals(listOf("CV Miguel 2026.pdf"), m.staged.value.map { it.name })
        m.sendStaged()
        answered(m)
        // Omni read the start of the first page and said what it is; the model got that — never the file.
        assertEquals("Miguel Villamediana · Desenvolvedor de software · São Paulo", omni.asked.single().first.peek)
        assertNull(omni.asked.single().second)
        val prompt = thinker.prompts.single()
        assertTrue(prompt, prompt.contains("O ARQUIVO QUE ELA MANDOU (sem dizer nada; é o arquivo 1):"))
        assertTrue(prompt, prompt.contains("\"CV Miguel 2026.pdf\" · PDF · 2 KB · o que é: currículo do Miguel, desenvolvedor"))
        assertTrue(prompt, !prompt.contains("começo da primeira página"))
        assertEquals(listOf("CV Miguel 2026.pdf"), peek.peeked)
        // Kept under its own name, with what it is; in the note only (not in the day's diary).
        val file = db.backup().captures().single { it.source == Capture.FILE }
        assertEquals("CV Miguel 2026.pdf", File(file.filePath!!).name)
        assertEquals("currículo do Miguel, desenvolvedor", file.description)
        val note = db.entries().all().single { it.kindEnum == com.villamediana.novelo.data.Kind.NOTE }
        val lib = com.villamediana.novelo.data.Library(db, Synced())
        assertEquals(listOf(file.id), lib.filesOf(note.id).first().map { it.id })
        val day = DayDiary.bounds(now, zone)
        assertTrue(lib.dayFiles(day).first().isEmpty())
        assertTrue(db.entries().diariesBetween(day.first, day.last).isEmpty())
    }

    @Test
    fun aFileInNoItemLivesInTheDaysDiary() = runBlocking {
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Guardei no seu dia."}""")))
        val m = mind(FakeEars(""), thinker, about = Says(null, "planta da casa"))
        m.stageFiles(listOf(picked("b") to "planta.dwg"))
        m.sendStaged()
        answered(m)
        val file = db.backup().captures().single { it.source == Capture.FILE }
        val day = DayDiary.bounds(now, zone)
        assertEquals(1, db.entries().diariesBetween(day.first, day.last).size)
        val lib = com.villamediana.novelo.data.Library(db, Synced())
        assertEquals(listOf(file.id), lib.dayFiles(day).first().map { it.id })
        assertNull(lib.files().first().single().home)
        assertEquals("planta da casa", file.description)
    }

    @Test
    fun filesSentWithWhatSheSaysGoWhereSheSays() = runBlocking {
        val task = db.entries().insert(Entry(kind = "task", title = "Mandar o contrato pro Pedro", status = "todo", createdAt = now - 86_400_000, updatedAt = now - 86_400_000))
        val made = """{"reply":"Juntei à tarefa.","update":[{"id":$task,"files":true}]}"""
        val thinker = FakeThinker(ArrayDeque(listOf(made)))
        val omni = Says(null, "contrato de aluguel do apartamento", "planilha de gastos de novembro")
        val m = mind(FakeEars(""), thinker, peek = FirstPage("CONTRATO DE LOCAÇÃO"), about = omni)
        m.stageFiles(listOf(picked("c") to "contrato.docx", picked("d") to "gastos.xlsx"))
        m.write("esse é o contrato que tenho que mandar pro Pedro")
        answered(m)
        assertTrue(m.staged.value.isEmpty())
        val prompt = thinker.prompts.single()
        assertTrue(prompt, prompt.contains("OS ARQUIVOS QUE ELA MANDOU JUNTO (2):"))
        assertTrue(prompt, !prompt.contains("ANTES DISSO"))
        assertTrue(prompt, prompt.contains("1. \"contrato.docx\" · DOCX · 2 KB · o que é: contrato de aluguel do apartamento"))
        assertTrue(prompt, prompt.contains("2. \"gastos.xlsx\" · XLSX · 2 KB · o que é: planilha de gastos de novembro"))
        // Omni knew what she said with them.
        assertEquals(listOf("esse é o contrato que tenho que mandar pro Pedro"), omni.asked.map { it.second }.distinct())
        val said = db.backup().captures().single { it.source == Capture.TEXT }
        val sent = db.captures().filesWith(said.id)
        assertEquals(listOf("contrato de aluguel do apartamento", "planilha de gastos de novembro"), sent.map { it.description })
        val lib = com.villamediana.novelo.data.Library(db, Synced())
        assertEquals(sent.map { it.id }, lib.filesOf(task).first().map { it.id })
        // In the task, so not in the day's diary.
        assertTrue(lib.dayFiles(DayDiary.bounds(now, zone)).first().isEmpty())
    }

    @Test
    fun aFileLetGoOrInsideSomethingSensitive() = runBlocking {
        val lib = com.villamediana.novelo.data.Library(db, Synced())
        val note = db.entries().insert(Entry(kind = "note", title = "RG", sensitive = true, createdAt = now, updatedAt = now))
        val f = File(tmp.root, "rg.pdf").apply { writeBytes(ByteArray(10)) }
        val id = db.captures().insert(Capture(createdAt = now, source = Capture.FILE, filePath = f.path, fileName = "rg.pdf", state = Capture.DONE, outcomes = """[{"entryId":$note,"action":"created","files":true}]"""))
        // In its item (hidden there like the rest), out of the Arquivos tab and its search.
        assertEquals(listOf(id), lib.filesOf(note).first().map { it.id })
        assertTrue(lib.files(withSensitive = false).first().isEmpty())
        // Its item deleted (asked once more on the screen): the file that lived only in it goes with it.
        lib.delete(note)
        assertNull(db.captures().get(id))
        assertTrue(!f.exists())
    }

    @Test
    fun filesAreFoundByNameAndByWhatTheyAre() {
        val a = com.villamediana.novelo.data.KeptFile(1, "/x/CV_Miguel_2026.pdf", "CV_Miguel_2026.pdf", "application/pdf", 10, now, "currículo do Miguel", null)
        val b = com.villamediana.novelo.data.KeptFile(2, "/x/boleto.pdf", "boleto.pdf", "application/pdf", 10, now, "conta de luz de novembro", null)
        val r = FileRecall(listOf(a, b))
        assertEquals(listOf(1L), r.search("curriculo").map { it.id })
        assertEquals(listOf(1L), r.search("miguel").map { it.id })
        assertEquals(listOf(2L), r.search("conta de luz").map { it.id })
        assertEquals(listOf(2L), r.search("boleto").map { it.id })
    }

    @Test
    fun theStartOfAFileOnlyNeverTheWhole() {
        fun zip(name: String, vararg parts: Pair<String, String>): File = File(tmp.root, name).also { f ->
            java.util.zip.ZipOutputStream(f.outputStream()).use { z -> parts.forEach { (n, t) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        }
        val docx = zip("cv.docx", "word/document.xml" to """<w:document><w:body><w:p><w:r><w:t>Miguel Villamediana</w:t></w:r></w:p><w:p><w:r><w:t>Desenvolvedor &amp; analista</w:t></w:r></w:p></w:body></w:document>""")
        assertEquals("Miguel Villamediana\nDesenvolvedor & analista", Peek.of(docx, "cv.docx", null))
        val xlsx = zip("gastos.xlsx", "xl/sharedStrings.xml" to """<sst><si><t>Mercado</t></si><si><t>Aluguel</t></si></sst>""")
        assertEquals("Mercado\nAluguel", Peek.of(xlsx, "gastos.xlsx", null))
        val pptx = zip("aula.pptx", "ppt/slides/slide1.xml" to """<p:sld><a:p><a:r><a:t>Aula 1</a:t></a:r></a:p></p:sld>""", "ppt/slides/slide2.xml" to """<a:t>Aula 2</a:t>""")
        assertEquals("Aula 1", Peek.of(pptx, "aula.pptx", null))
        val long = File(tmp.root, "notas.txt").apply { writeText("a".repeat(5000)) }
        assertEquals(Brain.PEEK, Peek.of(long, "notas.txt", "text/plain").length)
        // Anything else: nothing peeked (the name and type are enough).
        assertEquals("", Peek.of(File(tmp.root, "x.bin").apply { writeBytes(ByteArray(100)) }, "x.bin", "application/octet-stream"))
        assertEquals("", Peek.of(File(tmp.root, "broken.docx").apply { writeText("not a zip") }, "broken.docx", null))
    }

    @Test
    fun thePhotoNeverGoesToTheModelOnlyWhatOmniSaw() = runBlocking {
        // Even a model that could look (her API) gets only the words Omni wrote on the phone.
        val images = mutableListOf<ByteArray?>()
        val prompts = mutableListOf<String>()
        val looking = object : Thinker {
            override suspend fun seesImages() = true
            override suspend fun answer(system: String, user: String, image: ByteArray?): String { images += image; prompts += user; return """{"reply":"Que lindo!"}""" }
        }
        val omni = Says("pôr do sol na praia de Itacaré")
        val shot = object : PhotoReader { override suspend fun text(file: File) = ""; override suspend fun jpeg(file: File, side: Int) = byteArrayOf(1, 2, 3) }
        val m = mind(FakeEars(""), looking, photos = shot, about = omni)
        m.photo(tmp.newFile("sol.jpg"))
        answered(m)
        assertEquals(listOf<ByteArray?>(null), images)
        assertEquals(1, omni.photos.size) // Omni looked
        assertTrue(prompts.single(), prompts.single().contains("O QUE SE VÊ (o celular olhou):\npôr do sol na praia de Itacaré"))
        assertEquals("pôr do sol na praia de Itacaré", db.captures().allPhotos().single().description)
    }

    @Test
    fun thingsSentTogetherCanBeAboutDifferentThingsEachGoesWhereItBelongs() = runBlocking {
        // She tells her day and sends, all at once, her ID card's photo, a sunset and her work card's PDF.
        val made = """{"reply":"Guardei.","create":[{"kind":"diary","title":"Un buen día","body":"Fue un buen día y estoy trabajando bien."},{"kind":"note","title":"RNM","sensitive":true,"photos":[1]},{"kind":"note","title":"Carteira de trabalho","sensitive":true,"files":[1]}]}"""
        val thinker = FakeThinker(ArrayDeque(listOf(made)))
        val m = mind(FakeEars(""), thinker, about = Says("algo"))
        m.stage(listOf(jpegFile("rnm.jpg") to now - 60_000, jpegFile("sol.jpg") to now - 30_000))
        m.stageFiles(listOf(picked("ctps") to "CTPS.pdf"))
        m.write("fue un buen día y estoy trabajando bien, ese es mi documento de la cartera de trabajo")
        answered(m)
        val lib = com.villamediana.novelo.data.Library(db, Synced())
        val notes = db.entries().all().filter { it.kindEnum == com.villamediana.novelo.data.Kind.NOTE }.associateBy { it.title }
        val said = db.backup().captures().single { it.source == Capture.TEXT }
        val (rnm, sun) = db.captures().attachedTo(said.id)
        val ctps = db.captures().filesWith(said.id).single()
        // The ID card in its note (hidden there: a note's paper, sensitive), the PDF in the other.
        assertEquals(listOf(rnm.id), lib.photosOf(notes.getValue("RNM").id).first().map { it.id })
        assertEquals(listOf(ctps.id), lib.filesOf(notes.getValue("Carteira de trabalho").id).first().map { it.id })
        assertTrue(lib.filesOf(notes.getValue("RNM").id).first().isEmpty())
        // The sunset, in no item: loose — the gallery and the day's diary; the ID card isn't there.
        assertEquals(listOf(sun.id), lib.loosePhotos().first().map { it.id })
        val day = DayDiary.bounds(now, zone)
        assertTrue(lib.dayFiles(day).first().isEmpty())
        assertEquals(1, db.entries().diariesBetween(day.first, day.last).size)
    }

    @Test
    fun theScreenIsToldWhichPhotoAndFileItIsOn() = runBlocking {
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Guardei."}""")))
        // Reading takes a moment, as it does on a phone: each step stays long enough to be seen (a state replaced at once may never reach who watches).
        val slow = object : PhotoReader {
            override suspend fun text(file: File): String { kotlinx.coroutines.delay(40); return "" }
            override suspend fun jpeg(file: File, side: Int) = ByteArray(0)
        }
        val m = mind(FakeEars(""), thinker, about = Says("algo", "um arquivo"), photos = slow)
        val seen = java.util.Collections.synchronizedList(mutableListOf<MindState>())
        val watch = launch(Dispatchers.Default) { m.told.collect { seen += it } }
        m.stage(listOf(jpegFile("x.jpg") to now, jpegFile("y.jpg") to now))
        m.stageFiles(listOf(picked("z") to "z.pdf"))
        m.write("guarda isso")
        answered(m)
        watch.cancel()
        val steps = seen.filterIsInstance<MindState.Working>().map { Triple(it.stage, it.step, it.of) }.distinct()
        // Each photo read in turn, then one look at both.
        assertTrue("$steps", Triple(Stage.READING, 1, 2) in steps && Triple(Stage.READING, 2, 2) in steps && Triple(Stage.SEEING, 0, 2) in steps)
        assertTrue("$steps", Triple(Stage.FILES, 1, 1) in steps)
        assertTrue("$steps", steps.any { it.first == Stage.THINKING })
    }

    @Test
    fun morePhotosJoinATaskAlreadyThere() = runBlocking {
        val id = db.entries().insert(Entry(kind = "task", title = "Presente da Alma", status = "todo", createdAt = now - 86_400_000, updatedAt = now - 86_400_000))
        val r = keeper().apply(Brain.parse("""{"update":[{"id":$id,"photos":true}]}""")!!, 7L)
        assertEquals(listOf(Outcome(id, Outcome.UPDATED, photos = true)), r.outcomes)
        assertEquals(now, db.entries().get(id)!!.updatedAt)
    }

    /** A model that hangs and doesn't listen to anything (like a native call that won't come back). */
    private class StuckThinker(val reply: String) : Thinker {
        @Volatile var stuck = true
        @Volatile var stops = 0
        override suspend fun seesImages() = false
        override suspend fun answer(system: String, user: String, image: ByteArray?): String =
            kotlinx.coroutines.withContext(Dispatchers.IO) { while (stuck) Thread.sleep(10); reply }
        override fun stop() { stops++ }
    }

    @Test
    fun pararFreesTheScreenEvenWhenTheModelHangs() = runBlocking {
        val thinker = StuckThinker("""{"reply":"Anotei.","create":[{"kind":"note","title":"Ideia"}]}""")
        val m = mind(FakeEars("uma ideia boa"), thinker)
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = voiceFile().path, durationMs = 2000, state = Capture.RECORDED))
        m.retry(id)
        withTimeout(5_000) { m.told.first { it is MindState.Working && it.stage == Stage.THINKING } }

        m.stopWork()
        val p = withTimeout(2_000) { m.told.first { it is MindState.Problem } } as MindState.Problem
        assertEquals(id, p.captureId)
        assertEquals("uma ideia boa", p.said) // what was said stays, with its text
        assertEquals(1, thinker.stops)
        assertEquals(Capture.STOPPED, db.captures().get(id)!!.state)

        // The stuck job finally comes back: it says and keeps nothing.
        thinker.stuck = false
        kotlinx.coroutines.delay(300)
        assertTrue(m.told.value is MindState.Problem)
        // It waits in the line, stopped, for a hand; the screen around the button stays clean.
        assertEquals(Waiting.Where.STOPPED, m.line.value.single().where)
        assertTrue(m.state.value is MindState.Idle)
        assertEquals(0, db.entries().all().size)

        // Coming back to the app doesn't start it again on its own…
        m.retryPending()
        kotlinx.coroutines.delay(300)
        assertEquals(Capture.STOPPED, db.captures().get(id)!!.state)
        // …a hand does, and it goes through.
        m.retryPending(byHand = true)
        val a = withTimeout(10_000) { m.state.first { it is MindState.Answer } } as MindState.Answer
        assertEquals("Anotei.", a.reply)
        assertEquals(Capture.DONE, db.captures().get(id)!!.state)
    }

    @Test
    fun anErrorOfTheEngineEndsOnTheScreenNotInAnEndlessOrganizando() = runBlocking {
        val broken = object : Thinker {
            override suspend fun seesImages() = false
            override suspend fun answer(system: String, user: String, image: ByteArray?): String = throw UnsatisfiedLinkError("nativeGenerate")
        }
        val m = mind(FakeEars("comprar café"), broken)
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = voiceFile().path, durationMs = 2000, state = Capture.RECORDED))
        m.retry(id)
        val p = withTimeout(5_000) { m.told.first { it is MindState.Problem } } as MindState.Problem
        assertEquals(id, p.captureId)
        assertTrue(p.message, p.message.contains("nativeGenerate"))
        assertEquals("comprar café", db.captures().get(id)!!.transcript)
    }

    /** Hears one piece, keeps it, and then the app "falls" (it never comes back). */
    private class FallingEars : Ears {
        override suspend fun transcribe(wav: File, from: Heard, onPiece: suspend (Heard) -> Unit, onPartial: (String) -> Unit): String {
            onPiece(Heard("hoy fue un buen día", 1, "local:28"))
            kotlinx.coroutines.awaitCancellation()
        }
    }

    /** Goes on from what was already heard. */
    private class GoingOnEars : Ears {
        var from: Heard? = null
        override suspend fun transcribe(wav: File, from: Heard, onPiece: suspend (Heard) -> Unit, onPartial: (String) -> Unit): String {
            this.from = from
            return from.text + " y fui al aeropuerto"
        }
    }

    @Test
    fun afterAFallTheHearingGoesOnFromThePieceItReached() = runBlocking {
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = voiceFile().path, durationMs = 60_000, state = Capture.RECORDED))
        val first = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val m1 = mind(FallingEars(), FakeThinker(ArrayDeque()), scope = first)
        m1.retry(id)
        withTimeout(5_000) { while (db.captures().get(id)!!.heardPieces < 1) kotlinx.coroutines.delay(20) }
        first.cancel() // the app falls

        val ears = GoingOnEars()
        val m2 = mind(ears, FakeThinker(ArrayDeque(listOf("""{"reply":"Guardei seu dia.","create":[{"kind":"diary","title":"Dia bom e aeroporto"}]}"""))))
        m2.retryPending() // the app opens again
        val a = answered(m2)
        assertEquals(Heard("hoy fue un buen día", 1, "local:28"), ears.from)
        assertEquals("hoy fue un buen día y fui al aeropuerto", a.said)
        assertEquals(0, db.captures().get(id)!!.tries)
    }

    @Test
    fun whatMadeTheAppFallSeveralTimesWaitsForAHand() = runBlocking {
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = voiceFile().path, durationMs = 2000, state = Capture.TRANSCRIBING, tries = Mind.MAX_TRIES))
        val ears = FakeEars("comprar pão")
        val m = mind(ears, FakeThinker(ArrayDeque(listOf("""{"reply":"Anotei.","create":[{"kind":"task","title":"Comprar pão"}]}"""))))
        m.retryPending()
        kotlinx.coroutines.delay(400)
        assertEquals(0, ears.heard) // not on its own: it would only fall again
        m.retryPending(byHand = true)
        val a = withTimeout(10_000) { m.state.first { it is MindState.Answer } } as MindState.Answer
        assertEquals("Anotei.", a.reply)
        assertEquals(Capture.DONE, db.captures().get(id)!!.state)
    }

    @Test
    fun theModelOnThePhoneGetsItsThinkingTurnedOffAndNoThinkingShows() {
        assertTrue(Brain.chatml("s", "u").endsWith("<|im_start|>assistant\n<think></think>"))
        val asr = com.villamediana.novelo.local.LocalEngine.asrPrompt("Spanish")
        assertTrue(asr.contains("Perform ASR in Spanish.") && asr.contains("<__media__>"))
        assertTrue(asr.endsWith("<|im_start|>assistant\n<think></think>"))
        val clean = com.villamediana.novelo.local.LocalEngine::clean
        assertEquals("Bueno, hoy es un buen día.", clean("<think></think>Bueno, hoy es un buen día."))
        assertEquals("Harle algunas cositas", clean("<think>\n</think>Harle algunas cositas"))
        assertEquals("Bueno", clean("Bueno <think></thi")) // still coming: never shown half
        val end = com.villamediana.novelo.ui.home.tail("um dois três ".repeat(40) + "o fim", max = 24)
        assertTrue(end, end.startsWith("…") && end.endsWith("o fim") && end.length <= 25 && !end.startsWith("… "))
    }

    @Test
    fun writingGoesStraightToOrganizing() = runBlocking {
        val ears = FakeEars("nunca") // must not be called: there is nothing to transcribe
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Anotei.","create":[{"kind":"task","title":"Comprar pão"}]}""")))
        val m = mind(ears, thinker)
        m.write("  comprar pão amanhã  ")
        val a = withTimeout(10_000) { m.state.first { it is MindState.Answer } } as MindState.Answer
        assertEquals("Anotei.", a.reply)
        assertTrue(a.typed)
        assertEquals("comprar pão amanhã", a.said)
        assertEquals(0, ears.heard)
        assertTrue(thinker.prompts.single().contains("O QUE ELA ESCREVEU:\n\"comprar pão amanhã\""))
        val c = db.captures().get(a.captureId)!!
        assertEquals(Capture.TEXT, c.source)
        assertEquals(Capture.DONE, c.state)
    }

    @Test
    fun saysThinksKeepsAndAnswers() = runBlocking {
        val ears = FakeEars("amanhã preciso ligar pro dentista às 9")
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Anotei: ligar pro dentista amanhã às 9.","create":[{"kind":"task","title":"Ligar pro dentista","due":"2026-11-12T09:00","remind_at":"2026-11-12T08:45"}]}""")))
        val sync = Synced()
        val m = mind(ears, thinker, sync)
        val wav = voiceFile()
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = wav.path, durationMs = 2000, state = Capture.RECORDED))
        m.retry(id)
        val a = answered(m)
        assertEquals("Anotei: ligar pro dentista amanhã às 9.", a.reply)
        val entry = db.entries().get(a.outcomes.single().entryId)!!
        assertEquals("Ligar pro dentista", entry.title)
        assertEquals(id, entry.captureId)
        assertEquals(listOf(entry.id), sync.ids)
        val c = db.captures().get(id)!!
        assertEquals(Capture.DONE, c.state)
        assertEquals("amanhã preciso ligar pro dentista às 9", c.transcript)
        assertTrue("audio deleted after it went through", !wav.exists())
        assertTrue(thinker.prompts.single().contains("\"amanhã preciso ligar pro dentista às 9\""))
    }

    @Test
    fun questionsCanSearchOnce() = runBlocking {
        val pw = db.entries().insert(Entry(kind = "note", title = "Wifi da casa da mãe", body = "senha: girassol42", sensitive = true, createdAt = now - 86_400_000L * 30, updatedAt = now))
        val thinker = FakeThinker(
            ArrayDeque(
                listOf(
                    """{"reply":"","search":["wifi","mãe"]}""",
                    """{"reply":"A senha do wifi da sua mãe é girassol42.","show":[$pw]}""",
                ),
            ),
        )
        val m = mind(FakeEars("qual era a senha da internet lá da minha mãe?"), thinker)
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = voiceFile().path, state = Capture.RECORDED))
        m.retry(id)
        val a = answered(m)
        assertEquals(listOf(pw), a.shown)
        assertTrue(a.outcomes.isEmpty())
        assertEquals(2, thinker.prompts.size)
        assertTrue(thinker.prompts[1], thinker.prompts[1].contains("RESULTADOS DA BUSCA (wifi, mãe)"))
        assertTrue(thinker.prompts[1].contains("#$pw nota"))
    }

    @Test
    fun questionsAboutATimeLookAtThoseDays() = runBlocking {
        val day = 86_400_000L
        val diary = db.entries().insert(Entry(kind = "diary", title = "Dia bom no escritório", body = "saiu o cronograma", createdAt = now - day, updatedAt = now - day))
        val paid = db.entries().insert(Entry(kind = "task", title = "Pagar o IPVA", status = "done", doneAt = now - day, createdAt = now - 20 * day, updatedAt = now - day))
        val old = db.entries().insert(Entry(kind = "note", title = "Receita de pão", createdAt = now - 40 * day, updatedAt = now - 40 * day))
        val thinker = FakeThinker(
            ArrayDeque(
                listOf(
                    """{"reply":"","search":["academia"]}""",
                    """{"reply":"","period":{"from":"2026-11-10","to":"2026-11-10"}}""",
                    """{"reply":"Ontem você pagou o IPVA e teve um dia bom no escritório.","show":[$paid,$diary]}""",
                ),
            ),
        )
        val m = mind(FakeEars("o que eu fiz ontem?"), thinker)
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = voiceFile().path, state = Capture.RECORDED))
        m.retry(id)
        val a = answered(m)
        assertEquals(listOf(paid, diary), a.shown)
        assertEquals(3, thinker.prompts.size) // two lookups, then the answer
        assertTrue(thinker.prompts[0].contains("ÚLTIMAS COISAS GUARDADAS"))
        val results = thinker.prompts[2].substringAfter("RESULTADOS DA BUSCA (academia · dia 2026-11-10)", "")
        assertTrue(thinker.prompts[2], results.contains("#$diary diário"))
        assertTrue(results.contains("#$paid tarefa[done]"))
        assertTrue(!results.contains("#$old nota"))
    }

    private class ReadsText(val text: String) : PhotoReader { override suspend fun text(file: File) = text; override suspend fun jpeg(file: File, side: Int) = ByteArray(0) }

    @Test
    fun aPhotoTakenIsTheDaysTooItsDiaryBegunOnce() = runBlocking {
        val note = """{"reply":"Guardei o recibo.","create":[{"kind":"note","title":"Recibo do almoço","body":"R$ 32,00"}]}"""
        val m = mind(FakeEars(""), FakeThinker(ArrayDeque(listOf(note, note))), photos = ReadsText("Restaurante Sol · R$ 32,00"))
        m.photo(tmp.newFile("p1.jpg"))
        answered(m)
        // The day had no diary: one is begun, named by the day, nothing written for her.
        val day = DayDiary.bounds(now, zone)
        val first = db.entries().diariesBetween(day.first, day.last)
        assertEquals(1, first.size)
        assertEquals("Quarta-feira, 11 de novembro", first.single().title)
        assertEquals("", first.single().body)
        m.dismiss()
        // Another photo the same day: the same diary.
        m.photo(tmp.newFile("p2.jpg"))
        answered(m)
        assertEquals(first.map { it.id }, db.entries().diariesBetween(day.first, day.last).map { it.id })
        assertEquals(2, db.entries().all().count { it.title == "Recibo do almoço" })
    }

    @Test
    fun aPhotoKeepsWhatItShowsAndAQuestionBringsItBack() = runBlocking {
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Que lindo!"}""")))
        val m = mind(FakeEars(""), thinker, photos = ReadsText("GRU T2"), about = Says("Alma no aeroporto de Guarulhos com a mala azul"))
        m.photo(tmp.newFile("alma.jpg"))
        val a = answered(m)
        val photo = db.captures().get(a.captureId)!!
        assertEquals("Alma no aeroporto de Guarulhos com a mala azul", photo.description)
        m.dismiss()

        // Later, a question: the photo goes to the model by what it shows, and comes back as the answer.
        val asked = FakeThinker(ArrayDeque(listOf("""{"reply":"Essa aqui.","show_photos":[${photo.id}, 999]}""")))
        val m2 = mind(FakeEars("mostra a foto da Alma no aeroporto"), asked)
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = voiceFile().path, state = Capture.RECORDED))
        m2.retry(id)
        val answer = answered(m2)
        assertTrue(asked.prompts.single(), asked.prompts.single().contains("FOTOS QUE PODEM TER A VER:\nfoto#${photo.id} "))
        assertEquals(listOf(photo.id), answer.photos) // 999 isn't a photo
        assertEquals("[${photo.id}]", db.captures().get(id)!!.shownPhotos)
    }

    @Test
    fun aPhotoWithNothingToReadIsNotKept() = runBlocking {
        val m = mind(FakeEars(""), FakeThinker(ArrayDeque())) // this model doesn't see, and the photo has no text
        val file = tmp.newFile("p.jpg")
        m.photo(file)
        val p = withTimeout(10_000) { m.told.first { it is MindState.Problem } as MindState.Problem }
        assertNull(p.captureId)
        assertTrue(p.message, p.message.contains("foto"))
        assertTrue(!file.exists())
        assertTrue(db.captures().unfinished().isEmpty())
    }

    @Test
    fun doneByHandSilencesItsReminder() = runBlocking {
        val id = db.entries().insert(Entry(kind = "task", title = "Pagar o IPVA", status = "todo", remindAt = now + 3_600_000L, checkInAt = now + 7_200_000L, createdAt = now, updatedAt = now))
        val sync = Synced()
        com.villamediana.novelo.data.Library(db, sync, clock = { now }).setStatus(id, Status.DONE)
        val e = db.entries().get(id)!!
        // Its hour is kept (Hoje shows it struck a while) but it never rings: marked as rung.
        assertEquals(now + 3_600_000L, e.remindAt)
        assertEquals(e.remindAt, e.rungAt)
        assertNull(e.checkInAt)
        assertEquals(listOf(id), sync.ids) // the alarm is cancelled with it
        // Open again before its time: it rings again.
        com.villamediana.novelo.data.Library(db, sync, clock = { now }).setStatus(id, Status.TODO)
        assertNull(db.entries().get(id)!!.rungAt)
    }

    @Test
    fun aCheckInAnswerGoesToItsTask() = runBlocking {
        val task = db.entries().insert(Entry(kind = "task", title = "Mudança de escritório", status = "doing", createdAt = now, updatedAt = now))
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Boa! Anotei o andamento.","update":[{"id":$task,"append":"Caixas prontas.","check_in_at":"2026-11-13"}]}""")))
        val m = mind(FakeEars("já empacotei tudo"), thinker)
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = voiceFile().path, state = Capture.RECORDED, focusEntryId = task))
        m.retry(id)
        val a = answered(m)
        assertEquals(Outcome(task, Outcome.UPDATED), a.outcomes.single())
        assertTrue(thinker.prompts.single().contains("ELA ESTÁ RESPONDENDO SOBRE ESTE ITEM"))
        assertNotNull(db.entries().get(task)!!.checkInAt)
        assertEquals("Caixas prontas.", db.entries().get(task)!!.body)
    }

    @Test
    fun nothingIsLostWhenItCantGoThrough() = runBlocking {
        val notReady = object : Ears {
            override suspend fun transcribe(wav: File, from: Heard, onPiece: suspend (Heard) -> Unit, onPartial: (String) -> Unit): String = throw NotReady(Need.HEAR, "configure a API em Ajustes")
        }
        val m = mind(notReady, FakeThinker(ArrayDeque()))
        val wav = voiceFile()
        val id = db.captures().insert(Capture(createdAt = now, source = "voice", audioPath = wav.path, state = Capture.RECORDED))
        m.retry(id)
        val p = withTimeout(10_000) { m.told.first { it is MindState.Problem } as MindState.Problem }
        assertEquals(Need.HEAR, p.need)
        assertEquals(id, p.captureId)
        assertTrue(wav.exists())
        assertEquals(Capture.RECORDED, db.captures().get(id)!!.state)
        assertEquals(1, withTimeout(5_000) { m.pending.first { it == 1 } })
    }

    @Test
    fun photosFromTheGalleryGoTogetherEachOnTheDayItWasTaken() = runBlocking {
        val seen = """{"reply":"Guardei."}"""
        val thinker = FakeThinker(ArrayDeque(listOf(seen, seen)))
        val m = mind(FakeEars(""), thinker, photos = ReadsText("Ubatuba"))
        val lastWeek = LocalDateTime.of(2026, 11, 4, 16, 20).atZone(zone).toInstant().toEpochMilli()
        val first = tmp.newFile("g1.jpg")
        val second = tmp.newFile("g2.jpg")
        m.photos(listOf(first to lastWeek, second to now))
        // Done when nothing is going through or waiting (what an import waits for).
        withTimeout(10_000) { while (thinker.prompts.isEmpty() || !m.idle || db.captures().unfinished().isNotEmpty()) kotlinx.coroutines.delay(20) }
        val kept = db.captures().allPhotos().sortedBy { it.id }
        assertEquals(listOf(first.path, second.path), kept.map { it.imagePath }) // in the order picked
        assertEquals(listOf(lastWeek, now), kept.map { it.createdAt })
        assertTrue(kept.all { it.state == Capture.DONE })
        // One think for both (the second one's turn in line had nothing left to do), each numbered with when it was taken.
        assertEquals(1, thinker.prompts.size)
        val prompt = thinker.prompts.single()
        assertTrue(prompt, prompt.contains("AS FOTOS QUE ELA MANDOU JUNTO (2):\n1. 2026-11-04 16:20 · texto: Ubatuba\n2. 2026-11-11 10:00 · texto: Ubatuba\n"))
        assertTrue(prompt, prompt.trimEnd().endsWith("ELA SÓ MANDOU AS FOTOS, SEM DIZER NADA."))
        // Each one is its day's: last week's day gets its diary too.
        val thatDay = DayDiary.bounds(lastWeek, zone)
        assertEquals("Quarta-feira, 4 de novembro", db.entries().diariesBetween(thatDay.first, thatDay.last).single().title)
        val today = DayDiary.bounds(now, zone)
        assertEquals(1, db.entries().diariesBetween(today.first, today.last).size)
    }

    @Test
    fun photosSentAloneTogetherEachGoesWhereItsNumberSays() = runBlocking {
        // A receipt and a sunset picked together: one look at both, one think; the receipt is the note's, the sunset stays loose.
        val made = """{"reply":"Guardei o recibo.","create":[{"kind":"note","title":"Recibo do Restaurante Sol","body":"R$ 32,00","photos":[1]}]}"""
        val thinker = FakeThinker(ArrayDeque(listOf(made)))
        val looks = mutableListOf<Int>()
        val oneLook = object : About {
            override suspend fun photo(image: ByteArray): String? = error("one by one")
            override suspend fun photos(images: List<ByteArray>): List<String?> { looks += images.size; return listOf("um recibo do Restaurante Sol", "pôr do sol na praia") }
            override suspend fun file(file: FileSeen, said: String?, look: ByteArray?): String? = null
        }
        val m = mind(FakeEars(""), thinker, photos = ReadsText("Restaurante Sol · R$ 32,00"), about = oneLook)
        val receipt = tmp.newFile("recibo.jpg")
        val sunset = tmp.newFile("sol.jpg")
        m.photos(listOf(receipt to now - 60_000, sunset to now))
        val a = answered(m)
        assertEquals("Guardei o recibo.", a.reply)
        withTimeout(10_000) { while (!m.idle || db.captures().unfinished().isNotEmpty()) kotlinx.coroutines.delay(20) }
        assertEquals(listOf(2), looks) // one look, both photos
        assertEquals(1, thinker.prompts.size)
        assertTrue(thinker.prompts.single(), thinker.prompts.single().contains("1. 2026-11-11 09:59 · o que se vê: um recibo do Restaurante Sol · texto: Restaurante Sol · R$ 32,00\n2. 2026-11-11 10:00 · o que se vê: pôr do sol na praia"))
        val (r, s) = db.captures().allPhotos().sortedBy { it.id }
        assertEquals("um recibo do Restaurante Sol", r.description)
        assertEquals("pôr do sol na praia", s.description)
        val note = db.entries().all().single { it.kindEnum == com.villamediana.novelo.data.Kind.NOTE }
        val lib = com.villamediana.novelo.data.Library(db, Synced())
        // The receipt lives in the note (and out of the gallery); the sunset is in no item: loose.
        assertEquals(listOf(r.id), lib.photosOf(note.id).first().map { it.id })
        assertEquals(listOf(s.id), lib.loosePhotos().first().map { it.id })
        assertEquals(setOf(note.id), com.villamediana.novelo.data.Attached.madeFrom(db.captures().get(r.id)!!))
        assertTrue(com.villamediana.novelo.data.Attached.madeFrom(db.captures().get(s.id)!!).isEmpty())
        // The newest keeps the whole answer (what the next turn looks back at).
        assertEquals("Guardei o recibo.", db.captures().get(s.id)!!.reply)
    }

    @Test
    fun photosTogetherThatCouldNotGoWaitAndGoTogetherAgain() = runBlocking {
        val made = """{"reply":"Guardei.","create":[{"kind":"note","title":"Dois recibos","photos":[1,2]}]}"""
        var down = true
        val prompts = mutableListOf<String>()
        val thinker = object : Thinker {
            override suspend fun seesImages() = false
            override suspend fun answer(system: String, user: String, image: ByteArray?): String {
                if (down) throw java.io.IOException("sem rede")
                prompts += user
                return made
            }
        }
        val m = mind(FakeEars(""), thinker, photos = ReadsText("recibo"))
        m.photos(listOf(tmp.newFile("r1.jpg") to now - 1000, tmp.newFile("r2.jpg") to now))
        withTimeout(10_000) { m.told.first { it is MindState.Problem } }
        withTimeout(10_000) { while (!m.idle) kotlinx.coroutines.delay(20) }
        // Nothing went: both wait (the second one's turn didn't try again on its own).
        assertEquals(2, db.captures().unfinished().size)
        assertTrue(prompts.isEmpty())
        down = false
        m.retryPending()
        withTimeout(10_000) { while (prompts.isEmpty() || !m.idle || db.captures().unfinished().isNotEmpty()) kotlinx.coroutines.delay(20) }
        assertEquals(1, prompts.size)
        val note = db.entries().all().single { it.kindEnum == com.villamediana.novelo.data.Kind.NOTE }
        assertEquals(db.captures().allPhotos().map { it.id }.sorted(), com.villamediana.novelo.data.Library(db, Synced()).photosOf(note.id).first().map { it.id }.sorted())
    }

    @Test
    fun aPhotoSentAloneBefore174KeepsEverythingItMade() {
        // Outcomes without photo numbers (a photo sent alone, as always): all it made is its.
        val c = Capture(id = 5, createdAt = now, source = "photo", imagePath = "/x.jpg", state = Capture.DONE, outcomes = """[{"entryId":1,"action":"created"},{"entryId":2,"action":"updated","photos":true}]""")
        assertEquals(setOf(1L, 2L), com.villamediana.novelo.data.Attached.madeFrom(c))
    }

    @Test
    fun theCameraDateOfAPhotoIsReadWithItsOffset() {
        val utc = ZoneId.of("UTC")
        assertEquals(
            LocalDateTime.of(2026, 11, 7, 13, 15, 30).atZone(utc).toInstant().toEpochMilli(),
            PhotoDate.parse("2026:11:07 10:15:30", "-03:00", utc),
        )
        // No offset written: the phone's own zone.
        assertEquals(
            LocalDateTime.of(2026, 11, 7, 10, 15, 30).atZone(zone).toInstant().toEpochMilli(),
            PhotoDate.parse("2026:11:07 10:15:30", null, zone),
        )
        assertNull(PhotoDate.parse("0000:00:00 00:00:00", null, zone))
        assertNull(PhotoDate.parse("", null, zone))
        assertNull(PhotoDate.parse(null, null, zone))
        assertNull(PhotoDate.of(File(tmp.root, "nada.jpg"), zone))
    }

    @Test
    fun anotherDiaryTheSameDayGoesOnInTheOneThereIs() = runBlocking {
        val morning = db.entries().insert(Entry(kind = "diary", title = "Una mañana interesante", body = "Me desperté temprano.", createdAt = now - 3_600_000, updatedAt = now - 3_600_000))
        // The model made a new diary with the morning again and something new.
        keeper().apply(Brain.parse("""{"create":[{"kind":"diary","title":"Una mañana interesante","body":"Me desperté temprano.\n\nAl final encontré a Alma en el aeropuerto."}]}""")!!, null)
        val day = DayDiary.bounds(now, zone)
        val diaries = db.entries().diariesBetween(day.first, day.last)
        assertEquals(listOf(morning), diaries.map { it.id })
        assertEquals("Me desperté temprano.\n\nAl final encontré a Alma en el aeropuerto.", diaries.single().body)
        // Told again from the start with more: it takes the place (nothing doubled).
        keeper().apply(Brain.parse("""{"update":[{"id":$morning,"append":"Al final encontré a Alma en el aeropuerto."}]}""")!!, null)
        assertEquals("Me desperté temprano.\n\nAl final encontré a Alma en el aeropuerto.", db.entries().get(morning)!!.body)
    }

    @Test
    fun aDiaryOnlyGrowsByWholeWords() {
        // "Sol." is not in "Girassol": the day told so far stays, the new part joins it.
        assertEquals("Sol.\n\nO girassol nasceu.", DayDiary.merge("Sol.", "O girassol nasceu."))
        assertEquals("Sol na praia.\n\nDepois choveu.", DayDiary.merge("Sol na praia.", "Sol na praia.\n\nDepois choveu."))
    }

    @Test
    fun daysLeftWithTwoDiariesBecomeOne() = runBlocking {
        val a = db.entries().insert(Entry(kind = "diary", title = "Una mañana interesante", body = "Me desperté temprano.", createdAt = now - 3_600_000, updatedAt = now - 3_600_000))
        val b = db.entries().insert(Entry(kind = "diary", title = "Una mañana interesante", body = "Me desperté temprano.\n\nAl final encontré a Alma.", createdAt = now, updatedAt = now))
        val other = db.entries().insert(Entry(kind = "diary", title = "Ontem", body = "Outro dia.", createdAt = now - 86_400_000, updatedAt = now))
        val task = db.entries().insert(Entry(kind = "task", title = "Buscar a Alma", status = "done", createdAt = now, updatedAt = now))
        val topic = db.graph().insertTopic(com.villamediana.novelo.data.Topic(name = "Alma", norm = "alma", type = "person"))
        db.graph().tie(com.villamediana.novelo.data.EntryTopic(b, topic))
        db.graph().link(com.villamediana.novelo.data.Link(minOf(b, task), maxOf(b, task)))
        com.villamediana.novelo.data.Library(db, Synced(), clock = { now }).joinDayDiaries(zone)
        assertNull(db.entries().get(b))
        val kept = db.entries().get(a)!!
        assertEquals("Me desperté temprano.\n\nAl final encontré a Alma.", kept.body)
        assertEquals(listOf("Alma"), db.graph().topicsOf(a).map { it.name })
        assertEquals(listOf(com.villamediana.novelo.data.Link(minOf(a, task), maxOf(a, task))), db.graph().allLinks())
        assertNotNull(db.entries().get(other)) // another day stays as it is
    }

    @Test
    fun theLastConversationGoesAlongSoThatTaskIsKnown() = runBlocking {
        // First: a task is made.
        val made = """{"reply":"Anotei a tarefa do fluxo.","create":[{"kind":"task","title":"Criar fluxo no Power Automate"}]}"""
        val then = """{"reply":"Anotei a etapa.","update":[{"id":1,"add_steps":["Falar com o Vinícius"]}]}"""
        val thinker = FakeThinker(ArrayDeque(listOf(made, then)))
        val m = mind(FakeEars(""), thinker)
        m.write("preciso criar um fluxo no Power Automate")
        answered(m)
        m.dismiss()
        val task = db.entries().all().single { it.kindEnum == com.villamediana.novelo.data.Kind.TASK }
        // Then, about "that task": the previous turn is in the context, with the task's id.
        m.write("da tarefa do fluxo, preciso falar com o Vinícius")
        withTimeout(10_000) { while (thinker.prompts.size < 2 || !m.idle) kotlinx.coroutines.delay(20) }
        val prompt = thinker.prompts[1]
        assertTrue(prompt, prompt.contains("ANTES DISSO (a última conversa, "))
        assertTrue(prompt, prompt.contains("ela: \"preciso criar um fluxo no Power Automate\""))
        assertTrue(prompt, prompt.contains("você: \"Anotei a tarefa do fluxo.\""))
        // Already in the open tasks above: there it is only pointed to, not written again.
        assertTrue(prompt, prompt.contains("criado: #${task.id} (acima)"))
        assertEquals(prompt, 1, Regex("#${task.id} tarefa\\[todo]").findAll(prompt).count())
        // The step went to the task's steps, not to its text.
        val after = db.entries().get(task.id)!!
        assertEquals(listOf("Falar com o Vinícius"), Steps.read(after.steps).map { it.text })
        assertEquals("", after.body)
        // The first thing said has nothing before it.
        assertTrue(!thinker.prompts[0].contains("ANTES DISSO"))
    }

    @Test
    fun aTaskDoneLeavesWhatTheModelGetsByItself() = runBlocking {
        val id = db.entries().insert(Entry(kind = "task", title = "Criar fluxo no Power Automate", status = "todo", createdAt = now, updatedAt = now))
        val finish = """{"reply":"Marquei o fluxo como feito.","update":[{"id":$id,"status":"done"}]}"""
        val note = """{"reply":"Anotei.","create":[{"kind":"note","title":"Vinícius sabe mexer no Power Automate"}]}"""
        val look = """{"search":["fluxo"]}"""
        val answer = """{"reply":"Você terminou o fluxo hoje."}"""
        val thinker = FakeThinker(ArrayDeque(listOf(finish, note, look, answer)))
        val m = mind(FakeEars(""), thinker)
        m.write("terminei o fluxo do Power Automate")
        answered(m)
        m.dismiss()
        assertEquals("done", db.entries().get(id)!!.status)
        // Next, something near it: the task done is in no list (not even the last conversation's).
        m.write("o Vinícius que sabe mexer no fluxo do Power Automate")
        withTimeout(10_000) { while (thinker.prompts.size < 2 || !m.idle) kotlinx.coroutines.delay(20) }
        m.dismiss()
        val second = thinker.prompts[1]
        assertTrue(second, second.contains("você: \"Marquei o fluxo como feito.\""))
        assertTrue(second, !second.contains("#$id "))
        // Asked about it, a lookup still finds it.
        m.write("o que eu fiz do fluxo?")
        withTimeout(10_000) { while (thinker.prompts.size < 4 || !m.idle) kotlinx.coroutines.delay(20) }
        assertTrue(thinker.prompts[2], !thinker.prompts[2].contains("#$id "))
        assertTrue(thinker.prompts[3], thinker.prompts[3].contains("#$id tarefa[done]"))
    }

    @Test
    fun whatChangesWhatATaskIsRewritesItsText() = runBlocking {
        val id = db.entries().insert(Entry(kind = "task", title = "Fluxo de aprovação", body = "No Power Automate.", status = "todo", createdAt = now, updatedAt = now))
        keeper().apply(Brain.parse("""{"update":[{"id":$id,"body":"No Power Apps, com tela de aprovação.","title":"App de aprovação"}]}""")!!, null)
        val e = db.entries().get(id)!!
        assertEquals("No Power Apps, com tela de aprovação.", e.body)
        assertEquals("App de aprovação", e.title)
    }

    @Test
    fun whatIsNearByMeaningGoesToTheModelToo() = runBlocking {
        // An old note, with no word of what she asks; six newer things push it out of the last ones.
        val plumber = db.entries().insert(Entry(kind = "note", title = "Telefone do encanador", body = "Seu Zé, (11) 98765-4321", createdAt = now - 86_400_000L * 30, updatedAt = now - 86_400_000L * 30))
        repeat(6) { db.entries().insert(Entry(kind = "note", title = "Outra coisa $it", createdAt = now - 1000L * it, updatedAt = now - 1000L * it)) }
        val asked = mutableListOf<String>()
        val near = object : Nearby {
            override suspend fun near(text: String, kind: Int, allowed: Set<Long>?, limit: Int): List<SenseIndex.Near> {
                asked += text
                return if (kind == com.villamediana.novelo.data.Vector.KIND_ENTRY && allowed?.contains(plumber) == true) listOf(SenseIndex.Near(plumber, 0.7f, 0)) else emptyList()
            }
        }
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"É o Seu Zé."}""")))
        val m = mind(FakeEars(""), thinker, near = near)
        m.write("hay algún número de reparos")
        answered(m)
        assertTrue(asked.contains("hay algún número de reparos"))
        val prompt = thinker.prompts.single()
        assertTrue(prompt, prompt.contains("LEMBRANÇAS QUE PODEM TER A VER:") && prompt.contains("Telefone do encanador"))
    }

    // ------------------------------------------------------------------ 1.82: nothing twice, the right day, the line

    @Test
    fun photosOfAnotherDaySentAloneLeaveOneDiaryThatDay() = runBlocking {
        // The model wrote a diary of last week's photos (in Spanish): it is last week's one diary, not a second one today.
        val made = """{"reply":"Guardé.","create":[{"kind":"diary","title":"Paseo en Ubatuba","body":"Fuimos a la playa."}]}"""
        val thinker = FakeThinker(ArrayDeque(listOf(made)))
        val m = mind(FakeEars(""), thinker, photos = ReadsText("Ubatuba"))
        val lastWeek = LocalDateTime.of(2026, 11, 4, 16, 20).atZone(zone).toInstant().toEpochMilli()
        m.photos(listOf(tmp.newFile("p1.jpg") to lastWeek - 60_000, tmp.newFile("p2.jpg") to lastWeek))
        answered(m)
        withTimeout(10_000) { while (!m.idle || db.captures().unfinished().isNotEmpty()) kotlinx.coroutines.delay(20) }
        val thatDay = DayDiary.bounds(lastWeek, zone)
        val today = DayDiary.bounds(now, zone)
        assertEquals(listOf("Paseo en Ubatuba"), db.entries().diariesBetween(thatDay.first, thatDay.last).map { it.title })
        assertTrue(db.entries().diariesBetween(today.first, today.last).isEmpty())
        // The model is told the app's language, for when she says nothing.
        assertTrue(thinker.prompts.single(), thinker.prompts.single().startsWith("IDIOMA DO APP: Português\n"))
    }

    @Test
    fun photosGoingTogetherAreOneRowInTheLine() = runBlocking {
        val go = kotlinx.coroutines.CompletableDeferred<Unit>()
        val thinker = object : Thinker {
            override suspend fun seesImages() = false
            override suspend fun answer(system: String, user: String, image: ByteArray?): String { go.await(); return """{"reply":"Guardei."}""" }
        }
        val m = mind(FakeEars(""), thinker, photos = ReadsText("foto"))
        val files = (1..9).map { tmp.newFile("g$it.jpg") to now - (10 - it) * 1000L }
        m.photos(files)
        // Nine photos picked together: one row ("9 fotos") going, not a row each under it.
        val row = withTimeout(10_000) { m.line.first { it.size == 1 && it.single().ids.size == 9 && it.single().where == Waiting.Where.GOING } }.single()
        assertEquals(Waiting.Kind.PHOTO, row.kind)
        go.complete(Unit)
        withTimeout(10_000) { m.line.first { it.isEmpty() } }
        Unit
    }

    @Test
    fun theSameWordsSentTwiceAtOnceAreOne() = runBlocking {
        val thinker = FakeThinker(ArrayDeque(listOf("""{"reply":"Anotei.","create":[{"kind":"task","title":"Comprar pão"}]}""", """{"reply":"de novo","create":[{"kind":"task","title":"Comprar pão de novo"}]}""")))
        val m = mind(FakeEars(""), thinker)
        m.write("comprar pão")
        m.write("comprar pão ")
        answered(m)
        withTimeout(10_000) { while (!m.idle) kotlinx.coroutines.delay(20) }
        assertEquals(1, db.backup().captures().size)
        assertEquals(listOf("Comprar pão"), db.entries().all().map { it.title })
    }

    @Test
    fun aTaskSaidAgainIsTheOpenOneToldMore() = runBlocking {
        val open = db.entries().insert(Entry(kind = "task", title = "Comprar pão", status = "todo", steps = """[{"text":"ir à padaria"}]""", createdAt = now - 60_000, updatedAt = now - 60_000))
        val r = keeper().apply(Brain.parse("""{"reply":"ok","create":[{"kind":"task","title":"comprar pão","steps":["ir a padaria","pagar"]},{"kind":"task","title":"Comprar Pão","body":"o integral"}]}""")!!, captureId = null)
        assertEquals(listOf(Outcome(open, Outcome.UPDATED)), r.outcomes)
        val e = db.entries().all().single()
        assertEquals(listOf("ir à padaria", "pagar"), Steps.read(e.steps).map { it.text })
        assertEquals("o integral", e.body)
        // Said with a day it had none of: that day is its own now; said with another day, it is a task of its own.
        keeper().apply(Brain.parse("""{"create":[{"kind":"task","title":"Comprar pão","due":"2026-11-20"}]}""")!!, captureId = null)
        assertEquals(1, db.entries().all().size)
        keeper().apply(Brain.parse("""{"create":[{"kind":"task","title":"Comprar pão","due":"2026-11-25"}]}""")!!, captureId = null)
        assertEquals(2, db.entries().all().size)
    }

    @Test
    fun whatTheAnswerShowedIsWhatEssasMeansAndHojeIsTheList() = runBlocking {
        val a = db.entries().insert(Entry(kind = "task", title = "Pagar a luz", status = "todo", createdAt = now - 5 * 86_400_000L, updatedAt = now - 5 * 86_400_000L))
        val b = db.entries().insert(Entry(kind = "task", title = "Ligar pro dentista", status = "todo", createdAt = now - 4 * 86_400_000L, updatedAt = now - 4 * 86_400_000L))
        val thinker = FakeThinker(
            ArrayDeque(
                listOf(
                    """{"reply":"Eu começaria por estas:","show":[$a,$b]}""",
                    """{"reply":"Pronto, estão no seu Hoje.","update":[{"id":$a,"due":"2026-11-11"},{"id":$b,"due":"2026-11-11"}],"show":[$a,$b]}""",
                ),
            ),
        )
        val m = mind(FakeEars(""), thinker)
        m.write("quais tarefas eu devia fazer pra não ficar pra trás?")
        assertEquals(listOf(a, b), answered(m).shown)
        withTimeout(10_000) { while (!m.idle) kotlinx.coroutines.delay(20) }
        m.write("cria uma aí pra eu me organizar")
        withTimeout(10_000) { while (thinker.prompts.size < 2 || !m.idle) kotlinx.coroutines.delay(20) }
        val prompt = thinker.prompts.last()
        assertTrue(prompt, prompt.contains("mostrado: #$a (acima)\nmostrado: #$b (acima)\n"))
        val today = DayDiary.bounds(now, zone)
        assertTrue(listOf(a, b).all { db.entries().get(it)!!.dueAt!! in today })
    }

    // ------------------------------------------------------------------ 1.83: her day, the steps that matter

    @Test
    fun puttingInHojeKeepsTheDueDay() = runBlocking {
        val dueAt = now + 20 * 86_400_000L
        val party = db.entries().insert(Entry(kind = "task", title = "Aniversário de casamento", status = "todo", dueAt = dueAt, createdAt = now, updatedAt = now))
        keeper().apply(Brain.parse("""{"update":[{"id":$party,"today":true,"due":null}]}""")!!, captureId = null)
        val e = db.entries().get(party)!!
        assertEquals(dueAt, e.dueAt)
        assertEquals(DayDiary.bounds(now, zone).first, e.myDay)
        keeper().apply(Brain.parse("""{"update":[{"id":$party,"today":false}]}""")!!, captureId = null)
        assertNull(db.entries().get(party)!!.myDay)
    }

    @Test
    fun onlyTheStepsTheAnswerChoseGoWithItAndComeBack() = runBlocking {
        val party = db.entries().insert(Entry(kind = "task", title = "Festa", status = "todo", steps = Steps.write(listOf(com.villamediana.novelo.data.Step("convidar"), com.villamediana.novelo.data.Step("pedir o bolo"))), createdAt = now, updatedAt = now))
        val m = mind(FakeEars(""), FakeThinker(ArrayDeque(listOf("""{"reply":"Comece pelo bolo.","show":[$party],"show_steps":{"$party":["Pedir o bolo"],"999":["x"]}}"""))))
        m.write("o que eu faço primeiro?")
        val a = answered(m)
        assertEquals(mapOf(party to listOf("Pedir o bolo")), a.shownSteps)
        withTimeout(10_000) { while (!m.idle) kotlinx.coroutines.delay(20) }
        // Brought back on opening, with the same steps.
        val again = mind(FakeEars(""), FakeThinker(ArrayDeque()))
        assertEquals(mapOf(party to listOf("Pedir o bolo")), (withTimeout(5_000) { again.state.first { it is MindState.Answer } } as MindState.Answer).shownSteps)
    }

    @Test
    fun aStepCanBeShownAloneAndComesBackSo() = runBlocking {
        val party = db.entries().insert(Entry(kind = "task", title = "Festa", status = "todo", steps = Steps.write(listOf(com.villamediana.novelo.data.Step("convidar"), com.villamediana.novelo.data.Step("pedir o bolo"))), createdAt = now, updatedAt = now))
        val trip = db.entries().insert(Entry(kind = "task", title = "Viagem", status = "todo", createdAt = now, updatedAt = now))
        // The step alone first, then a task whole; a step of a task also shown whole goes under it, not alone.
        val m = mind(FakeEars(""), FakeThinker(ArrayDeque(listOf("""{"reply":"Isso primeiro.","show":[{"id":$party,"step":"pedir o bolo"},$trip,{"id":$trip,"step":"x"},{"id":999,"step":"y"}]}"""))))
        m.write("o que eu adianto?")
        val a = answered(m)
        assertEquals(listOf(ShowRef(party, "pedir o bolo"), ShowRef(trip)), a.shownRefs)
        assertEquals(mapOf(trip to listOf("x")), a.shownSteps)
        assertEquals(listOf(party, trip), a.shown)
        withTimeout(10_000) { while (!m.idle) kotlinx.coroutines.delay(20) }
        val again = mind(FakeEars(""), FakeThinker(ArrayDeque()))
        assertEquals(a.shownRefs, (withTimeout(5_000) { again.state.first { it is MindState.Answer } } as MindState.Answer).shownRefs)
    }
}
