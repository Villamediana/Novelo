package com.villamediana.novelo.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.geometry.Offset
import com.villamediana.novelo.NoveloApplication
import com.villamediana.novelo.audio.Wav
import com.villamediana.novelo.data.Capture
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.EntryTopic
import com.villamediana.novelo.data.Step
import com.villamediana.novelo.data.Topic
import com.villamediana.novelo.mind.MindState
import com.villamediana.novelo.mind.Steps
import com.villamediana.novelo.settings.Source
import com.villamediana.novelo.settings.ThemeMode
import com.villamediana.novelo.ui.entry.EntryScreen
import com.villamediana.novelo.ui.home.HomeScreen
import com.villamediana.novelo.ui.home.Orb
import com.villamediana.novelo.ui.home.OrbMode
import com.villamediana.novelo.ui.library.LibraryScreen
import com.villamediana.novelo.ui.settings.SettingsScreen
import com.villamediana.novelo.ui.settings.ThemeSection
import com.villamediana.novelo.ui.theme.NoveloColors
import com.villamediana.novelo.ui.theme.NoveloTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import com.villamediana.novelo.mind.Waiting
import com.villamediana.novelo.ui.components.paper
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.sin

/**
 * The real app (NoveloApplication, Room, DataStore, the Mind) with an OpenAI-compatible API played by
 * a MockWebServer: something said goes all the way through, then every screen is drawn and saved
 * to app/build/novelo-shots for a look.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule val compose = createComposeRule()
    private val server = MockWebServer()
    private val graph get() = NoveloApplication.graph
    private val zone = ZoneId.systemDefault()
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L

    @After fun stop() { server.close() }

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/novelo-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun seed(): Map<String, Long> = runBlocking {
        val db = graph.db
        val tomorrow = LocalDate.now(zone).plusDays(1).atTime(15, 0).atZone(zone).toInstant().toEpochMilli()
        val today = LocalDate.now(zone).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        val ids = mutableMapOf<String, Long>()
        ids["contract"] = db.entries().insert(
            Entry(
                kind = "task", title = "Fechar contrato da torre de Campinas", body = "Falta a assinatura do proprietário e a planta atualizada.", status = "doing",
                steps = Steps.write(listOf(Step("pedir planta", true), Step("revisar cláusulas", true), Step("assinatura"))), dueAt = tomorrow, dueHasTime = true,
                checkInAt = now + 2 * day, createdAt = now - 3 * day, updatedAt = now,
            ),
        )
        ids["pay"] = db.entries().insert(Entry(kind = "task", title = "Pagar o IPVA", status = "todo", dueAt = today, createdAt = now - day, updatedAt = now, remindAt = today - 3_600_000))
        ids["gift"] = db.entries().insert(Entry(kind = "task", title = "Presente de aniversário da Ana", status = "todo", createdAt = now - 2 * day, updatedAt = now))
        ids["idea"] = db.entries().insert(Entry(kind = "note", title = "Ideia: app que organiza o que eu falo", body = "Um botão só. Classifica em tarefa, nota e diário, liga as coisas num grafo.", createdAt = now - 4 * day, updatedAt = now))
        ids["wifi"] = db.entries().insert(Entry(kind = "note", title = "Wifi da casa da mãe", body = "senha: girassol42", sensitive = true, createdAt = now - 20 * day, updatedAt = now))
        ids["diary"] = db.entries().insert(Entry(kind = "diary", title = "Dia bom no escritório", body = "Reunião boa com o time, saiu o cronograma da migração. À noite corri 5 km.", createdAt = now - 6 * 3_600_000L, updatedAt = now))
        val pedro = db.graph().insertTopic(Topic(name = "Pedro", norm = "pedro", type = "person"))
        val torre = db.graph().insertTopic(Topic(name = "Torre Campinas", norm = "torre campinas", type = "project"))
        val ana = db.graph().insertTopic(Topic(name = "Ana", norm = "ana", type = "person"))
        val mae = db.graph().insertTopic(Topic(name = "Mãe", norm = "mae", type = "person"))
        val migr = db.graph().insertTopic(Topic(name = "Migração", norm = "migracao", type = "project"))
        ids["topic-pedro"] = pedro
        listOf(ids["contract"]!! to pedro, ids["contract"]!! to torre, ids["gift"]!! to ana, ids["wifi"]!! to mae, ids["diary"]!! to migr, ids["diary"]!! to pedro, ids["idea"]!! to migr)
            .forEach { (e, t) -> db.graph().tie(EntryTopic(e, t)) }
        ids
    }

    private fun apiThatAnswers(planJson: String) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath.endsWith("/audio/transcriptions") ->
                    MockResponse.Builder().body("""{"text":"Amanhã às nove eu preciso ligar pro Pedro sobre o contrato, e lembra de comprar o presente da Ana. Ah, e hoje foi um dia bom."}""").build()
                request.url.encodedPath.endsWith("/chat/completions") ->
                    MockResponse.Builder().body("""{"choices":[{"message":{"content":${org.json.JSONObject.quote(planJson)}}}]}""").build()
                request.url.encodedPath.endsWith("/models") -> MockResponse.Builder().body("""{"data":[{"id":"gpt-6-luna"},{"id":"whisper"}]}""").build()
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        // The test's phone has a network (Robolectric starts without one: what needs the internet would wait in the line).
        val net = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(android.net.ConnectivityManager::class.java)
        org.robolectric.Shadows.shadowOf(net).setDefaultNetworkActive(true)
        val reaches = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        org.robolectric.Shadows.shadowOf(reaches).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        org.robolectric.Shadows.shadowOf(net).setNetworkCapabilities(net.activeNetwork, reaches)
        runBlocking {
            val s = graph.settings
            s.setApiBase(server.url("/openai/v1").toString())
            s.setApiKey("test-key")
            s.setThink(Source.API); s.setThinkModel("gpt-6-luna")
            s.setHintSeen()
        }
    }

    @Test
    fun everyScreen() {
        val ids = seed()
        val tomorrow9 = LocalDate.now(zone).plusDays(1).toString() + "T09:00"
        apiThatAnswers(
            """{"reply":"Anotei a ligação pro Pedro amanhã às 9 e o presente da Ana. E guardei o seu dia.","create":[{"kind":"task","title":"Ligar pro Pedro sobre o contrato","due":"$tomorrow9","remind_at":"$tomorrow9","entities":[{"name":"Pedro","type":"person"}],"related":[${ids["contract"]}]},{"kind":"diary","title":"Hoje foi um dia bom","body":"Hoje foi um dia bom."}],"update":[{"id":${ids["gift"]},"append":"Lembrar de comprar.","remind_at":"$tomorrow9"}]}""",
        )
        val nav = Nav()

        // 1. Idle.
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { HomeScreen(nav, talkAbout = null, onTalkHandled = {}) } }
        compose.onNodeWithText("O que está na sua cabeça?").assertExists()
        // Next to the camera, the gallery.
        compose.onNodeWithContentDescription("Câmera").assertExists()
        compose.onNodeWithContentDescription("Galeria").assertExists()
        shot("01-home-idle")

        // 2. Something written goes through the API (hearing is always on the phone) and comes back organized.
        graph.mind.write("Amanhã às nove eu preciso ligar pro Pedro sobre o contrato, e lembra de comprar o presente da Ana. Ah, e hoje foi um dia bom.")
        val answer = runBlocking { withTimeout(20_000) { graph.mind.told.first { it is MindState.Answer || it is MindState.Problem } } }
        assertTrue("$answer", answer is MindState.Answer)
        answer as MindState.Answer
        assertEquals(3, answer.outcomes.size)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Ligar pro Pedro sobre o contrato").fetchSemanticsNodes().isNotEmpty() }
        shot("02-home-answer")
        // The request carried the context: the open tasks with their ids.
        val prompt = (1..server.requestCount).map { server.takeRequest() }.first { it.url.encodedPath.endsWith("chat/completions") }.body!!.utf8()
        assertTrue(prompt.contains("#${ids["contract"]} tarefa[doing]"))
    }

    @Test
    fun theLineSitsUnderTheButtonAndTheButtonStaysFree() {
        val (stopped, failed) = runBlocking {
            graph.db.captures().insert(Capture(createdAt = now - 2000, source = Capture.TEXT, transcript = "ligar pro Pedro amanhã cedo", state = Capture.STOPPED, error = "Parei. O que você disse ficou guardado.")) to
                graph.db.captures().insert(Capture(createdAt = now - 1000, source = Capture.TEXT, transcript = "comprar o presente da Ana", state = Capture.STOPPED, error = "Parei. O que você disse ficou guardado."))
        }
        graph.mind.restored()
        val nav = Nav()
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { HomeScreen(nav, talkAbout = null, onTalkHandled = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Parado").fetchSemanticsNodes().size == 2 }
        // The button is the button it always is: nothing took the screen.
        compose.onNodeWithContentDescription("Falar").assertExists()
        compose.onNodeWithText("ligar pro Pedro amanhã cedo", substring = true).assertExists()
        compose.mainClock.advanceTimeBy(600)
        shot("01b-home-line")
        // One thrown away: it leaves the line and what was kept of it goes.
        compose.onNodeWithTag("line-$failed").performTouchInput { swipeRight() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Parado").fetchSemanticsNodes().size == 1 }
        assertNull(runBlocking { graph.db.captures().get(failed) })
        assertNotNull(runBlocking { graph.db.captures().get(stopped) })
    }

    @Test
    fun listsAndDetails() {
        val ids = seed()
        val nav = Nav()
        val screen = androidx.compose.runtime.mutableStateOf<Screen>(Screen.Library(Filter.TODAY))
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val s = screen.value) {
                    is Screen.Library -> LibraryScreen(nav, s)
                    is Screen.Entry -> EntryScreen(nav, s.id)
                    is Screen.Settings -> SettingsScreen(nav)
                    else -> Unit
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Pagar o IPVA").fetchSemanticsNodes().isNotEmpty() }
        shot("03-today")
        // The Hoje tab doesn't say "hoje" again on each card.
        assertTrue(compose.onAllNodesWithText("hoje").fetchSemanticsNodes().isEmpty())
        screen.value = Screen.Library(Filter.TASKS)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Presente de aniversário da Ana").fetchSemanticsNodes().isNotEmpty() }
        shot("04-tasks")
        screen.value = Screen.Library(Filter.DIARY)
        shot("05-diary")
        screen.value = Screen.Library(Filter.ALL, search = true, query = "senha mãe")
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Wifi da casa da mãe").fetchSemanticsNodes().isNotEmpty() }
        shot("06-search")
        screen.value = Screen.Entry(ids["contract"]!!)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Fechar contrato da torre de Campinas").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(1_000)
        shot("07-entry-task")
        // One text per item: no "Andamento" apart, no "Conexões" repeating what the text says.
        assertTrue(compose.onAllNodesWithText("Andamento").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Conexões").fetchSemanticsNodes().isEmpty())
        screen.value = Screen.Settings()
        shot("08-settings")
        // Conexões and Tudo are hidden for now, Arquivos is gone: the last tab is Galeria.
        screen.value = Screen.Library(Filter.TODAY)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Galeria").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("Conexões").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Tudo").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Arquivos").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theDaysDiaryShowsTheDaysPhotos() {
        val ids = seed()
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = File(context.filesDir, "captures").apply { mkdirs() }
        // Three photos today, one yesterday (that one belongs to yesterday's diary).
        val colors = listOf(0xFFE8A87C, 0xFF85CDCA, 0xFFC38D9E, 0xFF41B3A3).map { it.toInt() }
        // (The three are of the diary's own day — it was written six hours ago, which before 6 in the
        // morning is yesterday — whatever the hour the test runs at.)
        val written = now - 6 * 3_600_000L
        val lastOfThatDay = java.time.Instant.ofEpochMilli(written).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        val times = listOf(0L, 60_000L, 120_000L).map { minOf(written + it, lastOfThatDay) } + (written - day)
        runBlocking {
            colors.forEachIndexed { i, color ->
                val f = File(dir, "photo-test-$i.jpg")
                val b = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                graph.db.captures().insert(com.villamediana.novelo.data.Capture(createdAt = times[i], source = "photo", imagePath = f.path, state = com.villamediana.novelo.data.Capture.DONE))
            }
        }
        val nav = Nav()
        val screen = androidx.compose.runtime.mutableStateOf<Screen>(Screen.Entry(ids["diary"]!!))
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val s = screen.value) {
                    is Screen.Entry -> EntryScreen(nav, s.id)
                    is Screen.Library -> LibraryScreen(nav, s)
                    else -> Unit
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("day-photo-0").fetchSemanticsNodes().isNotEmpty() }
        // Today's three slide sideways (yesterday's belongs to yesterday's diary).
        val row = compose.onNodeWithTag("day-photo-row").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.CollectionInfo]
        assertEquals(3, row.columnCount)
        compose.mainClock.advanceTimeBy(1_000)
        shot("20-diary-photos")
        compose.onNodeWithTag("day-photo-1").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithContentDescription("photo-viewer").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("2 / 3").assertExists()
        compose.mainClock.advanceTimeBy(500)
        shot("21-photo-viewer")
        compose.onNodeWithContentDescription("Fechar").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithContentDescription("photo-viewer").fetchSemanticsNodes().isEmpty() }
        // On the diary's card, the day's photos in a strip of different widths.
        screen.value = Screen.Library(Filter.DIARY)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Dia bom no escritório").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(1_000)
        shot("25-diary-card-photos")
    }

    @Test
    fun aSoundKeptPlaysInItsItem() {
        seed()
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val wav = File(File(context.filesDir, "captures").apply { mkdirs() }, "voice-sung.wav")
        com.villamediana.novelo.audio.Wav.write(wav, FloatArray(com.villamediana.novelo.audio.Wav.RATE * 3) { i ->
            (kotlin.math.sin(i / 9.0) * (0.2 + 0.6 * kotlin.math.abs(kotlin.math.sin(i / 4000.0)))).toFloat()
        })
        val note = runBlocking {
            val id = graph.db.entries().insert(com.villamediana.novelo.data.Entry(kind = "note", title = "Música que eu inventei", body = "A do caminho de casa.", createdAt = now, updatedAt = now))
            val c = graph.db.captures().insert(
                com.villamediana.novelo.data.Capture(
                    createdAt = now, source = "voice", audioPath = wav.path, sound = true, durationMs = 3000, transcript = "lá lá lá",
                    state = com.villamediana.novelo.data.Capture.DONE, outcomes = """[{"entryId":$id,"action":"created"}]""",
                ),
            )
            graph.db.entries().update(graph.db.entries().get(id)!!.copy(captureId = c))
            id
        }
        val nav = Nav()
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { com.villamediana.novelo.ui.entry.EntryScreen(nav, note) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Ouvir o áudio").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("0:03").assertExists()
        compose.mainClock.advanceTimeBy(1_000)
        shot("27-entry-sound")
    }

    @Test
    fun aLongNoteShowsItsPointsAboveItsText() {
        seed()
        val body = "Pensei em fazer o aniversário da Ana na chácara do tio, mas se chover pode ser no salão do prédio.\n\n" +
            "Seria no sábado dia 12, à tarde, umas quatro horas.\n\nPra comer, churrasco, e o bolo eu peço pra Dona Lúcia, que faz aquele de cenoura com chocolate que ela adora."
        val points = listOf("Local: a chácara do tio; se chover, o salão do prédio", "Sábado, dia 12, às 16h", "Comida: churrasco; o bolo de cenoura com a Dona Lúcia")
        val note = runBlocking {
            graph.db.entries().insert(com.villamediana.novelo.data.Entry(kind = "note", title = "Aniversário da Ana", body = body, summary = com.villamediana.novelo.mind.Summary.write(points), createdAt = now, updatedAt = now))
        }
        val nav = Nav()
        var open by androidx.compose.runtime.mutableLongStateOf(note)
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { androidx.compose.runtime.key(open) { com.villamediana.novelo.ui.entry.EntryScreen(nav, open) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Em tópicos").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("entry-points").assertExists()
        compose.onNodeWithText("Sábado, dia 12, às 16h").assertExists()
        shot("30-entry-points")
        // A short note has none: nothing above its text.
        val short = runBlocking { graph.db.entries().insert(com.villamediana.novelo.data.Entry(kind = "note", title = "Senha do wifi", body = "girassol", createdAt = now, updatedAt = now)) }
        compose.runOnIdle { open = short }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Senha do wifi").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("entry-points").assertDoesNotExist()
    }

    @Test
    fun photosWaitOnTheMainScreenAndATaskKeepsThem() {
        seed()
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val colors = listOf(0xFF85CDCA, 0xFFE8A87C, 0xFFC38D9E).map { it.toInt() }
        val files = colors.mapIndexed { i, color ->
            File(context.cacheDir, "wait-$i.jpg").also { f ->
                val b = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }
        }
        graph.mind.stage(files.map { it to now })
        val nav = Nav()
        val screen = androidx.compose.runtime.mutableStateOf<Screen>(Screen.Home)
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val s = screen.value) {
                    is Screen.Entry -> EntryScreen(nav, s.id)
                    else -> HomeScreen(nav, null) {}
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("staged-2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Enviar as fotos").assertExists()
        compose.mainClock.advanceTimeBy(1_000)
        shot("28-home-photos-waiting")
        // One let go.
        compose.onAllNodesWithContentDescription("Tirar a foto")[2].performClick()
        compose.waitUntil(3_000) { graph.mind.staged.value.size == 2 }

        // A task holding photos shows them under its text.
        val task = runBlocking {
            val id = graph.db.entries().insert(com.villamediana.novelo.data.Entry(kind = "task", title = "Comprar o tênis azul pra Alma", status = "todo", createdAt = now, updatedAt = now))
            val said = graph.db.captures().insert(
                com.villamediana.novelo.data.Capture(createdAt = now, source = "text", transcript = "comprar isso pra Alma", state = com.villamediana.novelo.data.Capture.DONE, outcomes = """[{"entryId":$id,"action":"created","photos":true}]"""),
            )
            graph.mind.staged.value.forEach { s ->
                val f = File(context.filesDir, s.file.name).also { s.file.copyTo(it, overwrite = true) }
                graph.db.captures().insert(com.villamediana.novelo.data.Capture(createdAt = now, source = "photo", imagePath = f.path, state = com.villamediana.novelo.data.Capture.DONE, partOf = said))
            }
            id
        }
        screen.value = Screen.Entry(task)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-photo-1").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(1_000)
        shot("29-task-photos")
    }

    @Test
    fun theGalleryHasEveryPhotoAndTheSearchFindsThemByWhatTheyShow() {
        seed()
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = File(context.filesDir, "captures").apply { mkdirs() }
        // Different shapes: the gallery keeps each one's.
        val shots = listOf(
            Triple(0xFFE8A87C.toInt(), 60 to 80, "Pôr do sol na praia de Itacaré, céu laranja"),
            Triple(0xFF85CDCA.toInt(), 80 to 50, "Alma no aeroporto de Guarulhos com a mala azul"),
            Triple(0xFFC38D9E.toInt(), 60 to 60, "Café da manhã com pão de queijo"),
            Triple(0xFF41B3A3.toInt(), 50 to 90, null),
        )
        runBlocking {
            shots.forEachIndexed { i, (color, size, about) ->
                val f = File(dir, "gallery-test-$i.jpg")
                val b = Bitmap.createBitmap(size.first, size.second, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                graph.db.captures().insert(com.villamediana.novelo.data.Capture(createdAt = now - i * day, source = "photo", imagePath = f.path, state = com.villamediana.novelo.data.Capture.DONE, description = about))
            }
        }
        val nav = Nav()
        val screen = androidx.compose.runtime.mutableStateOf<Screen>(Screen.Library(Filter.GALLERY))
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { (screen.value as? Screen.Library)?.let { LibraryScreen(nav, it) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("gallery-photo-0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Galeria").assertExists()
        compose.mainClock.advanceTimeBy(1_000)
        shot("22-gallery")
        compose.onNodeWithTag("gallery-photo-0").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithContentDescription("photo-viewer").fetchSemanticsNodes().isNotEmpty() }
        // What it shows is only for the search: never under the photo.
        assertTrue(compose.onAllNodesWithText("Pôr do sol na praia de Itacaré, céu laranja").fetchSemanticsNodes().isEmpty())
        // The light menu under it turns the photo, and the turn stays with it.
        compose.onAllNodesWithContentDescription("Girar")[0].performClick() // the page next to it is drawn too
        compose.mainClock.advanceTimeBy(600)
        val turned = runBlocking { withTimeout(5_000) { graph.db.captures().allPhotos().first { it.imagePath!!.endsWith("gallery-test-0.jpg") }.let { c -> while (graph.db.captures().get(c.id)!!.turn != 90) kotlinx.coroutines.delay(20); graph.db.captures().get(c.id)!! } } }
        assertEquals(90, turned.turn)
        shot("24-viewer-turned")
        assertTrue(compose.onAllNodesWithContentDescription("Baixar").fetchSemanticsNodes().isNotEmpty())
        // Taking it out of Novelo asks once more; then it is gone, its file too.
        compose.onAllNodesWithContentDescription("Remover")[0].performClick()
        compose.mainClock.advanceTimeBy(400)
        shot("26-viewer-remove")
        compose.onNodeWithContentDescription("Remover a foto").performClick()
        runBlocking { withTimeout(5_000) { while (graph.db.captures().get(turned.id) != null) kotlinx.coroutines.delay(20) } }
        assertTrue(!File(turned.imagePath!!).exists())
        compose.waitUntil(3_000) { compose.onAllNodesWithText("1 / 3").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Fechar").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithContentDescription("photo-viewer").fetchSemanticsNodes().isEmpty() }

        // The search finds a photo by what it shows, even by the start of a word.
        screen.value = Screen.Library(Filter.ALL, search = true, query = "aeroport")
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("found-photo-0").fetchSemanticsNodes().isNotEmpty() }
        val found = compose.onNodeWithTag("found-photo-row").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.CollectionInfo]
        assertEquals(1, found.columnCount)
        shot("23-search-photo")
    }

    @Test
    fun aTurnedPhotoIsRedrawnWhereItShows() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val f = File(context.cacheDir, "turn-test.jpg")
        Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF85CDCA.toInt()) }
            .let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        val turn = androidx.compose.runtime.mutableIntStateOf(0)
        var size = 0 to 0
        compose.setContent {
            val b = com.villamediana.novelo.ui.components.rememberPhoto(f.path, 200, turn.intValue)
            size = (b?.width ?: 0) to (b?.height ?: 0)
        }
        compose.waitUntil(5_000) { size == 80 to 40 }
        // Turned (from the viewer), the same photo on screen follows without leaving it.
        turn.intValue = 90
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(100)
        runCatching { compose.waitUntil(5_000) { size == 40 to 80 } }.onFailure { throw AssertionError("still $size") }
    }

    @Test
    fun swipesMoveAlongTheLine() {
        seed()
        val nav = Nav()
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val s = nav.top) {
                    Screen.Home -> HomeScreen(nav, talkAbout = null, onTalkHandled = {})
                    is Screen.Library -> LibraryScreen(nav, s)
                    else -> Box(Modifier.fillMaxSize())
                }
            }
        }
        fun slide(toLeft: Boolean) { compose.onRoot().performTouchInput {
            val y = height * 0.72f
            val (a, b) = if (toLeft) width * 0.85f to width * 0.15f else width * 0.15f to width * 0.85f
            swipe(Offset(a, y), Offset(b, y), durationMillis = 250)
        } }
        // Main screen: to the right is the camera, to the left the library's first tab.
        slide(toLeft = false)
        compose.waitUntil(3_000) { nav.top == Screen.Camera }
        nav.back()
        compose.waitForIdle()
        slide(toLeft = true)
        compose.waitUntil(3_000) { (nav.top as? Screen.Library)?.filter == Filter.TODAY }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Pagar o IPVA").fetchSemanticsNodes().isNotEmpty() }
        // In the library a swipe to the left is the next tab, to the right the one before.
        slide(toLeft = true)
        compose.waitUntil(3_000) { (nav.top as? Screen.Library)?.filter == Filter.TASKS }
        slide(toLeft = false)
        compose.waitUntil(3_000) { (nav.top as? Screen.Library)?.filter == Filter.TODAY }
        // On the first tab, back to the right is home.
        slide(toLeft = false)
        compose.waitUntil(3_000) { nav.top == Screen.Home }
        assertEquals(1, nav.stack.size)
    }

    @Test
    fun aThumbSwipeOnHomeGoesEvenWhenItIsNotStraight() {
        val nav = Nav()
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { HomeScreen(nav, talkAbout = null, onTalkHandled = {}) } }
        compose.waitForIdle()
        // Under the button there is a part that scrolls up and down: a thumb's swipe is never
        // straight, and its little bit of up/down must not take the swipe away.
        val scrolls = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange))
            .fetchSemanticsNodes().first().boundsInRoot
        compose.onRoot().performTouchInput {
            val y = scrolls.top + scrolls.height * 0.3f
            swipe(Offset(width * 0.9f, y), Offset(width * 0.1f, y + scrolls.height * 0.6f), durationMillis = 250)
        }
        compose.waitUntil(3_000) { (nav.top as? Screen.Library)?.filter == Filter.TODAY }
    }

    @Test
    fun homeGoesAlongWithTheFinger() {
        val nav = Nav()
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { HomeScreen(nav, talkAbout = null, onTalkHandled = {}) } }
        compose.waitForIdle()
        val before = compose.onNodeWithText("Hoje").fetchSemanticsNode().boundsInRoot.center.x
        // A little push back, not much: the screen goes 70% of the finger's way.
        val dp = compose.density.density
        compose.onRoot().performTouchInput {
            down(Offset(width * 0.85f, height * 0.72f))
            moveBy(Offset(-20 * dp, 0f))
            moveBy(Offset(-30 * dp, 0f))
        }
        compose.waitForIdle()
        // 50 dp of finger, less the touch slop (16 dp here): 0.3 leaned ~10 dp, 1 ~34 dp, 0.6 ~20 dp, 0.7 ~24 dp.
        val leaned = (before - compose.onNodeWithText("Hoje").fetchSemanticsNode().boundsInRoot.center.x) / dp
        assertTrue("leaned $leaned dp", leaned in 21.5f..27f)
        compose.onRoot().performTouchInput { up() }
    }

    @Test
    fun homeComesBackToTheMiddleAfterASwipe() {
        val nav = Nav()
        // The main screen kept on (as when she comes back before its way out ended).
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { HomeScreen(nav, talkAbout = null, onTalkHandled = {}) } }
        compose.waitForIdle()
        val before = compose.onNodeWithText("Hoje").fetchSemanticsNode().boundsInRoot.center.x
        compose.onRoot().performTouchInput {
            val y = height * 0.72f
            swipe(Offset(width * 0.85f, y), Offset(width * 0.15f, y), durationMillis = 250)
        }
        compose.waitUntil(3_000) { nav.top is Screen.Library }
        compose.waitForIdle()
        nav.back()
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitForIdle()
        val after = compose.onNodeWithText("Hoje").fetchSemanticsNode().boundsInRoot.center.x
        assertEquals(before, after, 2f)
    }

    @Test
    fun theLibraryComesBackToTheMiddleAfterASwipeHome() {
        seed()
        val nav = Nav().apply { go(Screen.Library(Filter.TODAY)) }
        // The library kept on (as when she comes right back before its way out ended).
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { LibraryScreen(nav, Screen.Library(Filter.TODAY)) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Pagar o IPVA").fetchSemanticsNodes().isNotEmpty() }
        val before = compose.onAllNodesWithText("Pagar o IPVA")[0].fetchSemanticsNode().boundsInRoot.left
        compose.onRoot().performTouchInput {
            val y = height * 0.72f
            swipe(Offset(width * 0.15f, y), Offset(width * 0.85f, y), durationMillis = 120)
        }
        compose.waitUntil(3_000) { nav.top == Screen.Home }
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitForIdle()
        val after = compose.onAllNodesWithText("Pagar o IPVA")[0].fetchSemanticsNode().boundsInRoot.left
        assertEquals(before, after, 2f)
    }

    @Test
    fun aPhotoZoomsInAndThenHoldsTheFinger() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val photos = (0..1).map { i ->
            val f = File(context.filesDir, "zoom-$i.jpg")
            Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(if (i == 0) 0xFFE8A87C.toInt() else 0xFF7CA8E8.toInt()) }
                .let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
            com.villamediana.novelo.mind.Photo(i + 1L, f.path, now - i * day, null, null)
        }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { com.villamediana.novelo.ui.components.PhotoViewer(photos, 0, onClose = {}) } }
        compose.waitUntil(3_000) { compose.onAllNodesWithText("1 / 2").fetchSemanticsNodes().isNotEmpty() }
        fun swipe() = compose.onAllNodesWithContentDescription("photo-viewer")[0].performTouchInput {
            swipe(Offset(width * 0.8f, height * 0.4f), Offset(width * 0.2f, height * 0.4f), durationMillis = 200)
        }
        // Two taps: zoomed in — a swipe now moves around in the photo, not to the next one.
        compose.onAllNodesWithContentDescription("photo-viewer")[0].performTouchInput { doubleClick(center) }
        compose.mainClock.advanceTimeBy(600)
        swipe()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("1 / 2").assertExists()
        // Two taps again: whole again, and a swipe is the next photo.
        compose.onAllNodesWithContentDescription("photo-viewer")[0].performTouchInput { doubleClick(center) }
        compose.mainClock.advanceTimeBy(600)
        swipe()
        compose.waitUntil(3_000) { compose.onAllNodesWithText("2 / 2").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aSensitiveItemHidesItsPhotosToo() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val id = runBlocking {
            val e = graph.db.entries().insert(Entry(kind = "note", title = "RG e CPF", body = "RG 12.345.678-9", sensitive = true, createdAt = now, updatedAt = now))
            val said = graph.db.captures().insert(Capture(createdAt = now, source = "text", transcript = "meus documentos", state = Capture.DONE, outcomes = """[{"entryId":$e,"action":"created","photos":true}]"""))
            val f = File(context.filesDir, "rg.jpg")
            Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF7CA8E8.toInt()) }.let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
            graph.db.captures().insert(Capture(createdAt = now, source = "photo", imagePath = f.path, state = Capture.DONE, partOf = said))
            e
        }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { EntryScreen(Nav(), id) } }
        // Hidden: the text and its photo (a tap on the photo asks like the text's).
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-photo-hidden-0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Toque pra ver").assertExists()
        compose.mainClock.advanceTimeBy(600)
        shot("50-sensitive-hidden")
        compose.onNodeWithTag("entry-photo-hidden-0").performClick()
        // (No lock asked here: she didn't turn it on.) Shown: the photo opens.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-photo-0").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("Toque pra ver").fetchSemanticsNodes().isEmpty())
    }

    /** The ⋮ menu has what makes sense for what the item is; deleting asks once, the phone's way. */
    @Test
    fun theMenuOffersWhatMakesSense() {
        val ids = runBlocking {
            listOf("task", "note", "diary").associateWith { k -> graph.db.entries().insert(Entry(kind = k, title = "Um $k", body = "Texto.", status = if (k == "task") "todo" else null, createdAt = now, updatedAt = now)) }
        }
        val open = androidx.compose.runtime.mutableStateOf(ids.getValue("task"))
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { androidx.compose.runtime.key(open.value) { EntryScreen(Nav(), open.value) } } }
        // Another item opens in a new screen (its menu closed).
        fun menu(id: Long): List<String> {
            open.value = id
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Mais").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Mais").performClick()
            compose.waitUntil(3_000) { compose.onAllNodesWithTag("menu-delete").fetchSemanticsNodes().isNotEmpty() }
            val shown = listOf("menu-share", "menu-sensitive", "menu-delete").filter { compose.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }
            return shown
        }
        assertEquals(listOf("menu-delete"), menu(ids.getValue("task")))
        assertEquals(listOf("menu-sensitive", "menu-delete"), menu(ids.getValue("diary")))
        assertEquals(listOf("menu-share", "menu-sensitive", "menu-delete"), menu(ids.getValue("note")))
        compose.mainClock.advanceTimeBy(400)
        shot("56-note-menu")
        // Deleting: a dialog in the middle, and only "Apagar" takes it away.
        compose.onNodeWithTag("menu-delete").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("confirm-yes").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(400)
        shot("57-delete-dialog")
        compose.onNodeWithTag("confirm-yes").performClick()
        runBlocking { withTimeout(5_000) { while (graph.db.entries().get(ids.getValue("note")) != null) kotlinx.coroutines.delay(20) } }
    }

    /** Hidden, a file's preview is there blurred like the text (consistent), not left out. */
    @Test
    fun aHiddenItemBlursItsFilesPreview() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val id = runBlocking {
            val e = graph.db.entries().insert(Entry(kind = "note", title = "Senhas", body = "As do banco.", sensitive = true, createdAt = now, updatedAt = now))
            val f = File(File(context.filesDir, "captures/files/7-7").apply { mkdirs() }, "senhas.txt").apply { writeText("banco 1234\ncartão 9876") }
            graph.db.captures().insert(
                Capture(createdAt = now, source = Capture.FILE, filePath = f.path, fileName = f.name, fileMime = "text/plain", fileSize = f.length(), state = Capture.DONE, outcomes = """[{"entryId":$e,"action":"created","files":true}]"""),
            )
            e
        }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { EntryScreen(Nav(), id) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-file-hidden-0").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-file-preview-0", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Toque pra ver").assertExists()
        compose.mainClock.advanceTimeBy(600)
        shot("58-hidden-file-preview")
    }

    /**
     * A task that repeats (1.70–1.71): each of its times in Hoje — the one half an hour ago in Pra hoje, the one
     * 3 hours ago (not ticked) in Atrasadas — and on its page today's times, each ticked on its own.
     */
    @Test
    fun aRepeatingTaskHasEachOfItsTimes() {
        fun hhmm(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).let { "%02d:%02d".format(it.hour, it.minute) }
        val minute = 60_000L
        val early = (now - 3 * 3_600_000L) / minute * minute
        val near = (now - 30 * minute) / minute * minute
        val rule = com.villamediana.novelo.remind.Repeat(com.villamediana.novelo.remind.Repeat.DAY, time = hhmm(early), times = listOf(hhmm(early), hhmm(near)).sorted())
        val id = runBlocking {
            graph.db.entries().insert(
                Entry(
                    kind = "task", title = "Comida meninos", body = "Oferecer alimentação.", status = "todo", category = "Pessoal",
                    remindAt = rule.next(now, zone), repeat = com.villamediana.novelo.remind.Repeat.write(rule), occursFrom = early - minute,
                    createdAt = early - minute, updatedAt = now,
                ),
            )
        }
        val nav = Nav()
        val screen = androidx.compose.runtime.mutableStateOf<Screen>(Screen.Library(Filter.TODAY))
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val s = screen.value) {
                    is Screen.Entry -> EntryScreen(nav, s.id)
                    is Screen.Library -> LibraryScreen(nav, s)
                    else -> {}
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Comida meninos").fetchSemanticsNodes().size == 2 }
        compose.onNodeWithText("Atrasadas").assertExists()
        compose.onNodeWithText("Pra hoje").assertExists()
        compose.mainClock.advanceTimeBy(600)
        shot("80-today-repeating-times")
        // Its page: the two times to tick; the one half an hour ago, ticked, is done — the other one still isn't.
        screen.value = Screen.Entry(id)
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-time-$near").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("entry-time-$near").performClick()
        compose.waitUntil(5_000) { runBlocking { near in com.villamediana.novelo.remind.Repeat.doneOf(graph.db.entries().get(id)!!) } }
        assertTrue(runBlocking { early !in com.villamediana.novelo.remind.Repeat.doneOf(graph.db.entries().get(id)!!) })
        compose.onNodeWithTag("entry-time-$early").assertExists()
        if (early >= today) compose.onNodeWithText(hhmm(early)).assertExists()
        compose.mainClock.advanceTimeBy(600)
        shot("81-entry-repeating-times")
    }

    @Test
    fun filesLiveInTheirItemAndTheSearchFindsThem() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val id = runBlocking {
            val e = graph.db.entries().insert(Entry(kind = "note", title = "Meu currículo", body = "A versão de 2026.", createdAt = now, updatedAt = now))
            val f = File(File(context.filesDir, "captures/files/1-1").apply { mkdirs() }, "CV Miguel 2026.pdf").apply { writeBytes(ByteArray(240_000)) }
            graph.db.captures().insert(
                Capture(
                    createdAt = now, source = Capture.FILE, filePath = f.path, fileName = "CV Miguel 2026.pdf", fileMime = "application/pdf", fileSize = f.length(),
                    description = "currículo do Miguel", state = Capture.DONE, outcomes = """[{"entryId":$e,"action":"created","files":true}]""",
                ),
            )
            e
        }
        val nav = Nav()
        val screen = androidx.compose.runtime.mutableStateOf<Screen>(Screen.Entry(id))
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val s = screen.value) {
                    is Screen.Entry -> EntryScreen(nav, s.id)
                    is Screen.Library -> LibraryScreen(nav, s)
                    else -> {}
                }
            }
        }
        // In its note: one line with its name, kind and size.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-file-0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("CV Miguel 2026.pdf").assertExists()
        compose.onNodeWithText("PDF · 234 KB").assertExists()
        compose.mainClock.advanceTimeBy(600)
        shot("52-entry-file")
        // The search finds it by what it is, saying where it lives.
        screen.value = Screen.Library(Filter.ALL, search = true, query = "curriculo")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("found-file-0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("PDF · 234 KB · Meu currículo").assertExists()
        compose.mainClock.advanceTimeBy(600)
        shot("54-files-search")
    }

    /** A file in its item shows what it looks like: a photo, the first words of a text (a PDF's first page: on the phone, Robolectric draws no PDF). */
    @Test
    fun filesShowWhatTheyLookLike() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = File(context.filesDir, "captures/files/9-9").apply { mkdirs() }
        val photo = File(dir, "Planta da sala.png").apply {
            val b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF85CDCA.toInt()) }
            outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val text = File(dir, "Lista da mudança.txt").apply { writeText("Caixas da cozinha\nLivros da estante\nRoupas de inverno") }
        val id = runBlocking {
            val e = graph.db.entries().insert(Entry(kind = "note", title = "Mudança", body = "O que vai na mudança.", createdAt = now, updatedAt = now))
            listOf(Triple(photo, "image/png", 0), Triple(text, "text/plain", 1)).forEach { (f, mime, k) ->
                graph.db.captures().insert(
                    Capture(
                        createdAt = now + k, source = Capture.FILE, filePath = f.path, fileName = f.name, fileMime = mime, fileSize = f.length(),
                        state = Capture.DONE, outcomes = """[{"entryId":$e,"action":"created","files":true}]""",
                    ),
                )
            }
            e
        }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { EntryScreen(Nav(), id) } }
        // The card is one tap (its parts merged): the previews are looked for inside it.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-file-preview-0", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-file-preview-1", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Caixas da cozinha", substring = true).assertExists()
        compose.mainClock.advanceTimeBy(800)
        shot("55-file-previews")
    }

    /** A file held: open it, share it, or delete it (asked once). */
    @Test
    fun aFileHeldOffersWhatMakesSense() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val f = File(File(context.filesDir, "captures/files/8-8").apply { mkdirs() }, "recibo.txt").apply { writeText("Recibo do aluguel") }
        val (id, fileId) = runBlocking {
            val e = graph.db.entries().insert(Entry(kind = "note", title = "Aluguel", body = "O recibo de novembro.", createdAt = now, updatedAt = now))
            e to graph.db.captures().insert(
                Capture(createdAt = now, source = Capture.FILE, filePath = f.path, fileName = f.name, fileMime = "text/plain", fileSize = f.length(), state = Capture.DONE, outcomes = """[{"entryId":$e,"action":"created","files":true}]"""),
            )
        }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { EntryScreen(Nav(), id) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-file-0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("entry-file-0").performTouchInput { longClick() }
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("file-menu-delete").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("file-menu-open").assertExists()
        compose.onNodeWithTag("file-menu-share").assertExists()
        compose.mainClock.advanceTimeBy(400)
        shot("59-file-menu")
        compose.onNodeWithTag("file-menu-delete").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("confirm-yes").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("confirm-yes").performClick()
        runBlocking { withTimeout(5_000) { while (graph.db.captures().get(fileId)?.filePath != null && f.exists()) kotlinx.coroutines.delay(20) } }
    }

    @Test
    fun theMainScreenAttachesFiles() {
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { com.villamediana.novelo.ui.home.HomeScreen(Nav(), null) {} } }
        compose.onNodeWithContentDescription("Anexar arquivo").assertExists()
        // A file waiting shows as a small sheet with its kind, and goes with what she says next.
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val f = File(context.cacheDir, "picked-x").apply { writeBytes(ByteArray(100)) }
        graph.mind.stageFiles(listOf(f to "Contrato aluguel.pdf"))
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("staged-0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Fale ou escreva o que é esse arquivo, ou envie assim").assertExists()
            compose.onNodeWithText("PDF").assertExists()
            compose.mainClock.advanceTimeBy(600)
            shot("55-staged-file")
        } finally {
            graph.mind.staged.value.forEach(graph.mind::unstage)
        }
    }

    @Test
    fun theWorkSaysWhereItIs() {
        fun w(stage: com.villamediana.novelo.mind.Stage, step: Int = 0, of: Int = 0) = com.villamediana.novelo.ui.home.stageText(MindState.Working(1, stage, "", step = step, of = of))
        assertEquals("Transcrevendo… parte 2 de 4", w(com.villamediana.novelo.mind.Stage.HEARING, 2, 4))
        assertEquals("Transcrevendo…", w(com.villamediana.novelo.mind.Stage.HEARING, 1, 1))
        assertEquals("Olhando as fotos… 1 de 3", w(com.villamediana.novelo.mind.Stage.SEEING, 1, 3))
        assertEquals("Olhando a foto…", w(com.villamediana.novelo.mind.Stage.SEEING))
        assertEquals("Olhando as 3 fotos…", w(com.villamediana.novelo.mind.Stage.SEEING, 0, 3))
        assertEquals("Lendo as fotos… 2 de 3", w(com.villamediana.novelo.mind.Stage.READING, 2, 3))
        assertEquals("Lendo a foto…", w(com.villamediana.novelo.mind.Stage.READING))
        assertEquals("Vendo o que é o arquivo…", w(com.villamediana.novelo.mind.Stage.FILES, 1, 1))
        assertEquals("Organizando…", w(com.villamediana.novelo.mind.Stage.THINKING))
    }

    @Test
    fun aTaskMadeByHandOpensOnItsTitle() {
        val nav = Nav().apply { go(Screen.Library(Filter.TASKS)) }
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val s = nav.top) {
                    is Screen.Library -> LibraryScreen(nav, s)
                    is Screen.Entry -> EntryScreen(nav, s.id)
                    else -> {}
                }
            }
        }
        compose.onNodeWithContentDescription("Nova tarefa").performClick()
        compose.waitUntil(5_000) { nav.top is Screen.Entry }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Título").fetchSemanticsNodes().isNotEmpty() }
        // The quiet chips say what they are.
        compose.onNodeWithText("Lembrete").assertExists()
        compose.onNodeWithText("Prazo").assertExists()
        compose.mainClock.advanceTimeBy(600)
        shot("56-new-task")
        val id = (nav.top as Screen.Entry).id
        // Left with nothing written: not kept.
        nav.back()
        compose.waitForIdle()
        runBlocking { withTimeout(5_000) { while (graph.db.entries().get(id) != null) kotlinx.coroutines.delay(20) } }
    }

    @Test
    fun theLineShowsWhatIsGoingWhatWaitsAndWhatStopped() {
        fun row(id: Long, where: Waiting.Where, text: String, message: String? = null) = Waiting(id, Waiting.Kind.VOICE, text, where, message)
        val going = androidx.compose.runtime.mutableStateOf<MindState.Working?>(MindState.Working(7, com.villamediana.novelo.mind.Stage.HEARING, "fui correr de manhã", step = 2, of = 3))
        val line = androidx.compose.runtime.mutableStateOf(
            listOf(
                row(7, Waiting.Where.GOING, ""),
                row(8, Waiting.Where.IN_LINE, "comprar pão na volta"),
                row(9, Waiting.Where.LATER, "ligar pro Pedro", "Sem conexão agora. Guardei; vai sozinho quando a internet voltar."),
            ),
        )
        var stopped = 0
        val retried = mutableListOf<Long>()
        val discarded = mutableListOf<Long>()
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().paper(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
                    com.villamediana.novelo.ui.home.LineTray(line.value, going.value, onStop = { stopped++ }, onRetry = { retried += it }, onDiscard = { discarded += it }, onSettings = {})
                }
            }
        }
        // The one going: what it is doing and the words as they are heard, with its one button (a touch stops it).
        compose.onNodeWithText("Transcrevendo… parte 2 de 3").assertExists()
        compose.onNodeWithText("fui correr de manhã", substring = true).assertExists()
        compose.onNodeWithContentDescription("Parar").performClick()
        assertEquals(1, stopped)
        // The ones waiting: for their turn, or for the internet (to send again or throw away by hand too).
        compose.onNodeWithText("Na fila").assertExists()
        compose.onNodeWithText("Sem internet · vai sozinho quando voltar").assertExists()
        compose.onNodeWithContentDescription("Tentar de novo").performClick()
        compose.onNodeWithContentDescription("Descartar").performClick()
        assertEquals(listOf(9L), retried)
        assertEquals(listOf(9L), discarded)
        compose.mainClock.advanceTimeBy(400)
        shot("57-line")

        // Organizing: only what it is doing (the words are known by then).
        going.value = MindState.Working(7, com.villamediana.novelo.mind.Stage.THINKING, "fui correr de manhã")
        line.value = line.value.map { if (it.id == 7L) it.copy(text = "fui correr de manhã") else it }
        compose.waitForIdle()
        compose.onNodeWithText("Organizando…").assertExists()

        // A row swiped to the side is thrown away.
        compose.onNodeWithTag("line-8").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(listOf(9L, 8L), discarded)

        // A recording nobody could hear yet (no network for the ear): told by how long it is.
        line.value = listOf(Waiting(5, Waiting.Kind.VOICE, "", Waiting.Where.LATER, "Sem conexão agora. Guardei; vai sozinho quando a internet voltar.", durationMs = 72_000))
        compose.waitForIdle()
        compose.onNodeWithText("Áudio · 1:12").assertExists()

        // Stopped by hand: send again · throw away.
        line.value = listOf(row(7, Waiting.Where.STOPPED, "fui correr de manhã", "Parei. O que você disse ficou guardado."))
        going.value = null
        compose.waitForIdle()
        compose.onNodeWithText("Parado").assertExists()
        compose.onNodeWithContentDescription("Tentar de novo").performClick()
        assertEquals(listOf(9L, 7L), retried)
        shot("58-line-stopped")
    }

    @Test
    fun aNoteHasNoReminderBellATaskHas() {
        val (note, task) = runBlocking {
            graph.db.entries().insert(Entry(kind = "note", title = "Senha do wifi", createdAt = now, updatedAt = now)) to
                graph.db.entries().insert(Entry(kind = "task", title = "Ligar pro Pedro", status = "todo", createdAt = now, updatedAt = now))
        }
        val screen = androidx.compose.runtime.mutableStateOf(note)
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { androidx.compose.runtime.key(screen.value) { EntryScreen(Nav(), screen.value) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Senha do wifi").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("Lembrete").fetchSemanticsNodes().isEmpty())
        screen.value = task
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Ligar pro Pedro").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Lembrete").assertExists()
    }

    @Test
    fun aReminderThatComesBackSetByHand() {
        val id = runBlocking { graph.db.entries().insert(Entry(kind = "task", title = "Academia", status = "todo", createdAt = now, updatedAt = now)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { EntryScreen(Nav(), id) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Academia").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Lembrete").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Dias da semana").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Dias da semana").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("repeat-day-1").fetchSemanticsNodes().isNotEmpty() }
        // Two days that aren't the reminder's (it comes chosen: a tap on it would take it out). It is today's,
        // or tomorrow's once today's hour for it has gone by (this failed in the evening).
        val chosen = runBlocking {
            withTimeout(5_000) {
                var at = graph.db.entries().get(id)!!.remindAt
                while (at == null) { kotlinx.coroutines.delay(20); at = graph.db.entries().get(id)!!.remindAt }
                java.time.Instant.ofEpochMilli(at).atZone(zone).dayOfWeek.value
            }
        }
        val (a, b) = (1..7).filter { it != chosen }.take(2)
        compose.onNodeWithTag("repeat-day-$a").performClick()
        compose.onNodeWithTag("repeat-day-$b").performClick()
        compose.mainClock.advanceTimeBy(500)
        shot("58-reminder-repeat")
        // Nothing to save: it is kept as it is set (1.82).
        compose.onNodeWithTag("reminder-save").assertDoesNotExist()
        val rule = runBlocking { withTimeout(5_000) { var r: com.villamediana.novelo.remind.Repeat? = null; while (r == null || r.days.size < 3) { r = com.villamediana.novelo.remind.Repeat.read(graph.db.entries().get(id)!!.repeat); if (r == null || r.days.size < 3) kotlinx.coroutines.delay(20) }; r } }
        assertEquals(com.villamediana.novelo.remind.Repeat.WEEK, rule.every)
        assertTrue("${rule.days}", a in rule.days && b in rule.days)
        assertTrue(runBlocking { graph.db.entries().get(id)!!.remindAt!! } > System.currentTimeMillis())
    }

    @Test
    fun aReminderRingsAsAnAlarmUnlessSheTurnsItOff() {
        val id = runBlocking { graph.db.entries().insert(Entry(kind = "task", title = "Tirar o bolo", status = "todo", createdAt = now, updatedAt = now)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { EntryScreen(Nav(), id) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Tirar o bolo").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Lembrete").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("alarm-toggle").fetchSemanticsNodes().isNotEmpty() }
        // On by default: it rings until she stops it.
        compose.onNodeWithText("Toca até você parar").assertExists()
        compose.mainClock.advanceTimeBy(500)
        shot("58b-reminder-alarm")
        compose.onNodeWithTag("alarm-toggle").performClick()
        compose.onNodeWithText("Só uma notificação").assertExists()
        // Opening it put the reminder (as Ajustes says: an alarm); turned off, it is kept so at once.
        val e = runBlocking { withTimeout(5_000) { var x = graph.db.entries().get(id)!!; while (x.remindAt == null || x.alarm) { kotlinx.coroutines.delay(20); x = graph.db.entries().get(id)!! }; x } }
        assertTrue(e.remindAt != null && !e.alarm)
    }

    @Test
    fun theAlarmRinging() {
        val at = java.time.LocalDate.now().atTime(16, 30).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        var stopped = false
        var snoozed = false
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                com.villamediana.novelo.ui.alarm.AlarmScreen(
                    com.villamediana.novelo.remind.Ringing("Tirar o bolo do forno", "Antes que queime a borda", at, entryId = 1, task = true),
                    onStop = { stopped = true }, onSnooze = { snoozed = true }, onDone = {},
                )
            }
        }
        compose.mainClock.advanceTimeBy(700)
        shot("59-alarm")
        compose.onNodeWithText("16:30").assertExists()
        compose.onNodeWithTag("alarm-done").assertExists()
        compose.onNodeWithTag("alarm-snooze").performClick()
        compose.onNodeWithTag("alarm-stop").performClick()
        assertTrue(stopped && snoozed)
    }

    @Test
    fun theMedicinesAlarmDark() {
        val at = java.time.LocalDate.now().atTime(8, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        compose.setContent {
            NoveloTheme(ThemeMode.DARK) {
                com.villamediana.novelo.ui.alarm.AlarmScreen(
                    com.villamediana.novelo.remind.Ringing("Remédios das 08:00", "Amoxicilina · ½ comprimido · Cooper\nLosartana · 1 comprimido", at, meds = true, task = true),
                    onStop = {}, onSnooze = {}, onDone = {},
                )
            }
        }
        compose.mainClock.advanceTimeBy(700)
        shot("59b-alarm-meds-dark")
        compose.onNodeWithText("Tomado").assertExists()
    }

    /** A finger held on [node] (as long as a long press) and then moved down, [steps] times by [by] of its height. */
    private fun holdAndDrag(node: androidx.compose.ui.test.SemanticsNodeInteraction, steps: Int, by: Float) {
        compose.mainClock.autoAdvance = false
        node.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        repeat(steps) {
            node.performTouchInput { moveBy(Offset(0f, height * by)) }
            compose.mainClock.advanceTimeBy(48)
        }
        node.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun stepsTickByTheCircleHoldToMoveTapToWrite() {
        val id = runBlocking {
            graph.db.entries().insert(Entry(kind = "task", title = "Mudança", status = "todo", steps = com.villamediana.novelo.mind.Steps.write(listOf(com.villamediana.novelo.data.Step("caixas"), com.villamediana.novelo.data.Step("fita"), com.villamediana.novelo.data.Step("caminhão"))), createdAt = now, updatedAt = now))
        }
        fun steps() = runBlocking { com.villamediana.novelo.mind.Steps.read(graph.db.entries().get(id)!!.steps) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { EntryScreen(Nav(), id) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("caixas").fetchSemanticsNodes().isNotEmpty() }
        // Held: it neither ticks nor goes; dragged down, it moves.
        holdAndDrag(compose.onNodeWithText("caixas"), steps = 12, by = 0.25f)
        compose.waitUntil(5_000) { steps().map { it.text } != listOf("caixas", "fita", "caminhão") }
        assertEquals(listOf("fita", "caminhão", "caixas"), steps().map { it.text })
        assertTrue(steps().none { it.done })
        // A tap on the words writes them again; emptied, the step goes.
        compose.onNodeWithText("fita").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("step-editor").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("step-editor").performTextReplacement("")
        compose.onNodeWithTag("step-editor").performImeAction()
        compose.waitUntil(5_000) { steps().size == 2 }
        assertEquals(listOf("caminhão", "caixas"), steps().map { it.text })
    }

    @Test
    fun aStepIsKeptAsItIsWrittenAndTheCursorGoesWhereTheFingerWas() {
        val id = runBlocking { graph.db.entries().insert(Entry(kind = "task", title = "Mudança", status = "todo", createdAt = now, updatedAt = now)) }
        fun steps() = runBlocking { com.villamediana.novelo.mind.Steps.read(graph.db.entries().get(id)!!.steps).map { it.text } }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { EntryScreen(Nav(), id) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Mudança").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Etapas").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("step-new").fetchSemanticsNodes().isNotEmpty() }
        // No button and no Enter: a pause and it is there; more words, the same step written again.
        compose.onNodeWithTag("step-new").performTextInput("comprar caixas")
        compose.waitUntil(5_000) { steps() == listOf("comprar caixas") }
        compose.onNodeWithTag("step-new").performTextInput(" grandes")
        compose.waitUntil(5_000) { steps() == listOf("comprar caixas grandes") }
        // Enter: the next one starts.
        compose.onNodeWithTag("step-new").performTextInput("\n")
        compose.onNodeWithTag("step-new").performTextInput("fita")
        compose.waitUntil(5_000) { steps() == listOf("comprar caixas grandes", "fita") }
        compose.onNodeWithTag("step-new").assert(androidx.compose.ui.test.hasText("fita"))
        // A tap at the start of a step's words: the cursor there, not at the end.
        compose.onNodeWithTag("step-new").performTextInput("\n")
        compose.waitUntil(3_000) { compose.onAllNodesWithText("comprar caixas grandes").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("comprar caixas grandes").performTouchInput { click(androidx.compose.ui.geometry.Offset(12.dp.toPx(), height / 2f)) }
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("step-editor").fetchSemanticsNodes().isNotEmpty() }
        val at = compose.onNodeWithTag("step-editor").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.TextSelectionRange]
        assertTrue("$at", at.start <= 2)
        shot("97-step-kept-as-written")
    }

    @Test
    fun anItemInTheWrongPlaceIsSentWhereSheSays() {
        val id = runBlocking { graph.db.entries().insert(Entry(kind = "note", title = "Trocar o pneu", body = "Do carro, essa semana.", createdAt = now, updatedAt = now)) }
        apiThatAnswers("""{"reply":"Pronto, virou tarefa.","create":[{"kind":"task","title":"Trocar o pneu do carro","steps":["ver o preço","levar na borracharia"]}]}""")
        val nav = Nav().apply { go(com.villamediana.novelo.ui.Screen.Entry(id)) }
        // The page, and the main screen once she is sent there.
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { if (nav.top is com.villamediana.novelo.ui.Screen.Entry) EntryScreen(nav, id) else HomeScreen(nav, talkAbout = null, onTalkHandled = {}) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Trocar o pneu").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Mais").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("menu-redo").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("menu-redo").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("redo-task").fetchSemanticsNodes().isNotEmpty() }
        // Where it is now says so and can't be picked.
        compose.onNodeWithText("agora").assertExists()
        compose.mainClock.advanceTimeBy(500)
        shot("98-redo-sheet")
        compose.onNodeWithTag("redo-task").performClick()
        // She goes to the main screen, where it goes through the line; the note becomes the task.
        assertEquals(com.villamediana.novelo.ui.Screen.Home, nav.top)
        val a = runBlocking { withTimeout(20_000) { graph.mind.told.first { it is MindState.Answer || it is MindState.Problem } } }
        assertTrue("$a", a is MindState.Answer)
        runBlocking {
            assertNull(graph.db.entries().get(id))
            val task = graph.db.entries().all().single { it.title == "Trocar o pneu do carro" }
            assertEquals(com.villamediana.novelo.data.Kind.TASK, task.kindEnum)
        }
        // Just made: its card has the same "Mudar o tipo", one touch away.
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Trocar o pneu do carro").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Mudar o tipo").assertExists()
        shot("98b-redo-answer")
    }

    @Test
    fun hojeLooksAheadAndPointsToWhatIsWorthDoingSoon() {
        val ids = seed()
        val trip = runBlocking {
            graph.db.entries().insert(
                Entry(kind = "task", title = "Viagem pra Floripa", status = "todo", dueAt = LocalDate.now(zone).plusDays(6).atStartOfDay(zone).toInstant().toEpochMilli(),
                    steps = Steps.write(listOf(Step("reservar o hotel"), Step("comprar protetor"))), createdAt = now - day, updatedAt = now),
            )
        }
        apiThatAnswers("""{"tips":[{"id":$trip,"step":"reservar o hotel","why":"a viagem é em 6 dias e os hotéis lotam"},{"id":${ids["gift"]},"why":"o presente pode levar dias pra chegar"},{"id":${ids["contract"]},"why":"já está no Hoje"}]}""")
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { LibraryScreen(Nav().apply { go(Screen.Library(Filter.TODAY)) }, Screen.Library(Filter.TODAY)) } }
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("advice").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Vale adiantar").assertExists()
        compose.onNodeWithText("reservar o hotel").assertExists()
        // One already in Hoje (tomorrow's contract, in Próximos dias) isn't repeated up there.
        compose.onNodeWithText("já está no Hoje", substring = true).assertDoesNotExist()
        // Tomorrow's contract is in Próximos dias.
        compose.onNodeWithTag("entries").performScrollToNode(androidx.compose.ui.test.hasText("Próximos dias"))
        compose.onNodeWithText("Fechar contrato da torre de Campinas").assertExists()
        compose.onNodeWithTag("entries").performScrollToIndex(0)
        compose.mainClock.advanceTimeBy(500)
        shot("99-today-advice")
        // Ticked there, the step is done in the task (and the line goes); "Ocultar por hoje" hides the rest.
        compose.onNodeWithTag("advice-0").onChildren().onFirst().performClick()
        compose.waitUntil(5_000) { runBlocking { Steps.read(graph.db.entries().get(trip)!!.steps)[0].done } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("reservar o hotel").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("advice-hide-all").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("advice").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun anAnswerCanShowStepsAloneWithoutTheirTask() {
        val party = Entry(
            id = 5, kind = "task", title = "Festa", status = "todo", createdAt = now, updatedAt = now,
            steps = Steps.write(listOf(Step("convidar", done = true), Step("decorar"), Step("encomendar os doces"), Step("comprar bebidas"))),
        )
        val trip = Entry(id = 6, kind = "task", title = "Viagem", status = "todo", createdAt = now, updatedAt = now, steps = Steps.write(listOf(Step("reservar o hotel"))))
        val refs = listOf(com.villamediana.novelo.mind.ShowRef(5, "Encomendar os doces"), com.villamediana.novelo.mind.ShowRef(6), com.villamediana.novelo.mind.ShowRef(5, "não existe mais"))
        var ticked: Pair<Long, Int>? = null
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                com.villamediana.novelo.ui.home.AnswerList(refs, mapOf(5L to party, 6L to trip), onOpen = {}, onToggle = {}, onToggleStep = { id, k -> ticked = id to k })
            }
        }
        // The step alone, with its task small under it; no line of the task itself; the trip whole, with no steps chosen.
        compose.onNodeWithTag("answer-alone-5-2").assertExists()
        compose.onNodeWithText("Festa", substring = true).assertExists()
        compose.onNodeWithTag("answer-task-5").assertDoesNotExist()
        compose.onNodeWithTag("answer-task-6").assertExists()
        compose.onNodeWithText("reservar o hotel").assertDoesNotExist()
        listOf("decorar", "comprar bebidas", "não existe mais").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithTag("answer-alone-5-2").onChildren().onFirst().performClick()
        assertEquals(5L to 2, ticked)
        shot("02d-answer-steps-alone")
    }

    @Test
    fun aQuestionIsAnsweredInLinesWithItsTasksToTickRightThere() {
        val ids = seed()
        val more = runBlocking { graph.db.entries().insert(Entry(kind = "task", title = "Arrumar o armário", status = "todo", steps = Steps.write(listOf(Step("separar roupas"), Step("doar o que não serve"))), createdAt = now - day, updatedAt = now)) }
        apiThatAnswers(
            """{"reply":"Eu começaria por estas, que estão mais perto do prazo.\n\n- O IPVA vence hoje\n- O armário dá pra fazer em partes\n\nO resto pode esperar a semana.","show":[${ids["pay"]},$more],"show_steps":{"$more":["doar o que não serve"]}}""",
        )
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { HomeScreen(Nav(), talkAbout = null, onTalkHandled = {}) } }
        graph.mind.write("quais tarefas você acha que seria bom eu fazer pra não ficar pra trás?")
        val answer = runBlocking { withTimeout(20_000) { graph.mind.told.first { it is MindState.Answer || it is MindState.Problem } } }
        assertTrue("$answer", answer is MindState.Answer)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("answer-list").fetchSemanticsNodes().isNotEmpty() }
        // The words in lines (not one block), the tasks a list: no cards of where the answer came from.
        compose.onNodeWithText("O IPVA vence hoje").assertExists()
        compose.onNodeWithText("O resto pode esperar a semana.").assertExists()
        compose.onNodeWithText("Nova tarefa").assertDoesNotExist()
        // Only the step the answer chose (1.83), and no "o que você escreveu" for a question.
        compose.onNodeWithText("separar roupas").assertDoesNotExist()
        compose.onNodeWithText("o que você escreveu").assertDoesNotExist()
        // "Hoje" by hand on the one not in Hoje by its dates; the one due today has none.
        compose.onNodeWithTag("my-day-${ids["pay"]}").assertDoesNotExist()
        compose.onNodeWithTag("my-day-$more").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { graph.db.entries().get(more)!!.myDay != null } }
        shot("02b-home-answer-list")
        // A step ticked there is ticked in the task itself; the circle ticks the task.
        compose.onNodeWithTag("answer-step-$more-1").performScrollTo().performClick()
        compose.onNodeWithTag("answer-step-$more-0").assertDoesNotExist()
        compose.waitUntil(5_000) { runBlocking { Steps.read(graph.db.entries().get(more)!!.steps)[1].done } }
        compose.onNodeWithTag("answer-task-${ids["pay"]}").performScrollTo()
        compose.onNodeWithTag("answer-task-${ids["pay"]}").onChildren().onFirst().performClick()
        compose.waitUntil(5_000) { runBlocking { graph.db.entries().get(ids["pay"]!!)!!.statusEnum == com.villamediana.novelo.data.Status.DONE } }
        shot("02c-home-answer-ticked")
    }

    @Test
    fun theDiaryIsCrossedByItsEdgeAndKeepsItsPlace() {
        // Two hundred days of diary: the first one far down the list.
        val start = LocalDate.now(zone).minusDays(200)
        runBlocking {
            for (i in 0 until 200) {
                val at = start.plusDays(i.toLong()).atTime(21, 0).atZone(zone).toInstant().toEpochMilli()
                graph.db.entries().insert(Entry(kind = "diary", title = if (i == 0) "O primeiro dia" else "Dia $i", body = "O que foi o dia $i.", createdAt = at, updatedAt = at))
            }
        }
        val nav = Nav().apply { go(Screen.Library(Filter.DIARY)) }
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                val kept = rememberLibraryKept(nav)
                when (val s = nav.top) {
                    is Screen.Library -> kept.SaveableStateProvider(LIBRARY_KEPT) { LibraryScreen(nav, s) }
                    is Screen.Entry -> EntryScreen(nav, s.id)
                    else -> Unit
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Dia 199").fetchSemanticsNodes().isNotEmpty() }
        // The list moves: the handle slides in. Still a moment, it goes (nothing on the edge); the
        // list moves again, it comes back.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("entries").performTouchInput { swipe(Offset(centerX, bottom - 100f), Offset(centerX, bottom - 500f), 200) }
        compose.mainClock.advanceTimeBy(300)
        assertTrue(compose.onAllNodesWithTag("fast-scroll").fetchSemanticsNodes().isNotEmpty())
        compose.mainClock.advanceTimeBy(3_000)
        assertTrue(compose.onAllNodesWithTag("fast-scroll").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("entries").performTouchInput { swipe(Offset(centerX, bottom - 100f), Offset(centerX, bottom - 300f), 200) }
        compose.mainClock.advanceTimeBy(100)
        assertTrue(compose.onAllNodesWithTag("fast-scroll").fetchSemanticsNodes().isNotEmpty())
        // Taken anywhere along the edge (here far below the handle) and down to the end: the month
        // there beside the finger.
        compose.onNodeWithTag("fast-scroll-track").performTouchInput { down(Offset(centerX, height * 0.6f)); moveBy(Offset(0f, 60f)); moveTo(Offset(centerX, bottom - 1f)) }
        compose.mainClock.advanceTimeBy(300)
        val first = start.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, com.villamediana.novelo.ui.components.PT)
            .replaceFirstChar { it.titlecase(com.villamediana.novelo.ui.components.PT) } + " " + start.year
        compose.onNodeWithTag("fast-scroll-label").assertTextEquals(first)
        shot("26-diary-fast-scroll")
        compose.onNodeWithTag("fast-scroll-track").performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitUntil(5_000) { compose.onAllNodesWithText("O primeiro dia").fetchSemanticsNodes().isNotEmpty() }
        // Opened and back: the list is where it was, not at the top.
        compose.onNodeWithText("O primeiro dia").performClick()
        compose.waitUntil(5_000) { nav.top is Screen.Entry }
        compose.waitForIdle()
        nav.back()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("O primeiro dia").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("Dia 199").fetchSemanticsNodes().isEmpty())
        // Home and in again: from the top.
        nav.back()
        compose.waitForIdle()
        nav.go(Screen.Library(Filter.DIARY))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Dia 199").fetchSemanticsNodes().isNotEmpty() }
    }

    /** Every tab has the handle on the edge: Notas says the month, Tarefas the group under the finger. */
    @Test
    fun everyTabIsCrossedByItsEdge() {
        val start = LocalDate.now(zone).minusDays(120)
        runBlocking {
            for (i in 0 until 120) {
                val at = start.plusDays(i.toLong()).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
                graph.db.entries().insert(Entry(kind = "note", title = if (i == 0) "A nota mais antiga" else "Nota $i", body = "Uma ideia.", createdAt = at, updatedAt = at))
            }
            for (i in 0 until 40) graph.db.entries().insert(Entry(kind = "task", title = "Tarefa $i", status = "todo", position = i.toLong(), createdAt = now - i * 60_000L, updatedAt = now))
        }
        val nav = Nav().apply { go(Screen.Library(Filter.NOTES)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { (nav.top as? Screen.Library)?.let { LibraryScreen(nav, it) } } }
        fun crossToTheEnd(expect: String) {
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("entries").performTouchInput { swipe(Offset(centerX, bottom - 100f), Offset(centerX, bottom - 400f), 200) }
            compose.mainClock.advanceTimeBy(300)
            compose.onNodeWithTag("fast-scroll-track").performTouchInput { down(Offset(centerX, height * 0.5f)); moveBy(Offset(0f, 60f)); moveTo(Offset(centerX, bottom - 1f)) }
            compose.mainClock.advanceTimeBy(300)
            compose.onNodeWithTag("fast-scroll-label").assertTextEquals(expect)
            compose.onNodeWithTag("fast-scroll-track").performTouchInput { up() }
            compose.mainClock.autoAdvance = true
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Nota 119").fetchSemanticsNodes().isNotEmpty() }
        crossToTheEnd(start.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, com.villamediana.novelo.ui.components.PT).replaceFirstChar { it.titlecase(com.villamediana.novelo.ui.components.PT) } + " " + start.year)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("A nota mais antiga").fetchSemanticsNodes().isNotEmpty() }
        nav.go(Screen.Library(Filter.TASKS))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Tarefa 0").fetchSemanticsNodes().isNotEmpty() }
        crossToTheEnd("Sem categoria")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Tarefa 39").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aTaskHeldAndDraggedMovesInItsGroup() {
        val ids = runBlocking {
            listOf("Primeira", "Segunda", "Terceira").mapIndexed { i, title -> graph.db.entries().insert(Entry(kind = "task", title = title, status = "todo", position = i.toLong(), createdAt = now, updatedAt = now)) }
        }
        val nav = Nav().apply { go(Screen.Library(Filter.TASKS)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { LibraryScreen(nav, Screen.Library(Filter.TASKS)) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Primeira").fetchSemanticsNodes().isNotEmpty() }
        holdAndDrag(compose.onNodeWithText("Primeira"), steps = 16, by = 0.3f)
        val order = runBlocking {
            withTimeout(5_000) {
                var o: List<Long>
                while (true) {
                    val pos = ids.associateWith { graph.db.entries().get(it)!!.position }
                    o = ids.sortedBy { pos[it] }
                    if (o.first() != ids[0]) break
                    kotlinx.coroutines.delay(20)
                }
                o
            }
        }
        assertEquals(ids[1], order.first())
    }

    /** Something to hear or think with missing: the button is locked (a lock, nothing records) and a card says what, with the way to it. */
    @Test
    fun theButtonIsLockedUntilItCanHearAndThink() {
        val st = graph.settings
        runBlocking {
            st.setHear(Source.API)
            st.setApiProvider(com.villamediana.novelo.settings.Job.HEAR, "")
            st.setApiKey(com.villamediana.novelo.settings.Job.HEAR, "")
            st.setModel(com.villamediana.novelo.settings.Job.HEAR, "")
            // Who thinks is all set (her API; this build has no Novelo server): only who hears is missing.
            st.setThink(Source.API)
            st.setApiProvider(com.villamediana.novelo.settings.Job.THINK, "custom")
            st.setApiBase(com.villamediana.novelo.settings.Job.THINK, "https://example.invalid/v1")
            st.setApiKey(com.villamediana.novelo.settings.Job.THINK, "k")
            st.setModel(com.villamediana.novelo.settings.Job.THINK, "m")
            st.setHintSeen()
        }
        val nav = Nav()
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { HomeScreen(nav, talkAbout = null, onTalkHandled = {}) } }
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("ready-card").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Falta configurar quem ouve.").assertExists()
            compose.onNodeWithText("Configurar").assertExists()
            assertTrue(compose.onAllNodesWithText("O que está na sua cabeça?").fetchSemanticsNodes().isEmpty())
            // A tap on the button records nothing.
            compose.onNodeWithContentDescription("Falar").performClick()
            compose.mainClock.advanceTimeBy(500)
            assertTrue(graph.mind.state.value !is MindState.Listening)
            shot("64-home-locked")
            // Set up: the card goes, the button is itself again.
            server.start()
            runBlocking {
                st.setApiProvider(com.villamediana.novelo.settings.Job.HEAR, "custom")
                st.setApiBase(com.villamediana.novelo.settings.Job.HEAR, server.url("/v1").toString())
                st.setApiKey(com.villamediana.novelo.settings.Job.HEAR, "k")
                st.setModel(com.villamediana.novelo.settings.Job.HEAR, "whisper-1")
            }
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("ready-card").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("O que está na sua cabeça?").assertExists()
        } finally {
            runBlocking {
                st.setThink(Source.NOVELO)
                st.setApiProvider(com.villamediana.novelo.settings.Job.THINK, "")
                st.setApiBase(com.villamediana.novelo.settings.Job.THINK, "")
                st.setApiKey(com.villamediana.novelo.settings.Job.THINK, "")
                st.setModel(com.villamediana.novelo.settings.Job.THINK, "")
                st.setHear(Source.LOCAL)
                st.setApiProvider(com.villamediana.novelo.settings.Job.HEAR, "")
                st.setApiBase(com.villamediana.novelo.settings.Job.HEAR, "")
                st.setApiKey(com.villamediana.novelo.settings.Job.HEAR, "")
                st.setModel(com.villamediana.novelo.settings.Job.HEAR, "")
            }
        }
    }

    /** The card when the ears are missing: the download right there, or her API instead (in Ajustes). */
    @Test
    fun theEarsCanComeFromTheMainScreen() {
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                Box(Modifier.fillMaxSize().background(NoveloColors.Background).padding(22.dp)) {
                    com.villamediana.novelo.ui.home.ReadyCard(listOf(com.villamediana.novelo.ui.home.Missing.EARS, com.villamediana.novelo.ui.home.Missing.THINK_API), nudge = 0, onSettings = {})
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("ou ouvir pela sua API").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Falta configurar quem pensa.").assertExists()
        compose.mainClock.advanceTimeBy(500)
        shot("64b-ready-card-ears")
    }

    /** Tarefas: the categories as filters on top, each card says its own; in the task, a chip to change it. */
    @Test
    fun tasksGoByCategory() {
        val ids = runBlocking {
            listOf("Mandar o relatório" to "Trabalho", "Consertar a pia" to "Casa", "Ligar pro cliente" to "Trabalho", "Comprar ração" to "Casa", "Marcar dentista" to "Saúde")
                .mapIndexed { i, (title, c) -> graph.db.entries().insert(Entry(kind = "task", title = title, status = "todo", category = c, createdAt = now - i, updatedAt = now)) }
        }
        val nav = Nav().apply { go(Screen.Library(Filter.TASKS)) }
        val screen = androidx.compose.runtime.mutableStateOf<Screen>(Screen.Library(Filter.TASKS))
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val sc = screen.value) {
                    is Screen.Library -> LibraryScreen(nav, sc)
                    is Screen.Entry -> EntryScreen(nav, sc.id)
                    else -> Unit
                }
            }
        }
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("category-filter").fetchSemanticsNodes().isNotEmpty() }
            // All, then the ones with the most open tasks; each card with its category.
            for (c in listOf("Todas", "Trabalho", "Casa", "Saúde")) compose.onAllNodesWithText(c)[0].assertExists()
            compose.mainClock.advanceTimeBy(800)
            shot("62-tasks-categories")
            // One category: only its tasks.
            compose.onAllNodesWithText("Casa")[0].performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Mandar o relatório").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("Consertar a pia").assertExists()
            compose.onNodeWithText("Comprar ração").assertExists()
            compose.mainClock.advanceTimeBy(800)
            shot("62b-tasks-one-category")
            // In the task: its category as a chip; a tap opens them, another puts it in another.
            screen.value = Screen.Entry(ids[1])
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-category").fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(500)
            shot("63-task-category")
            compose.onNodeWithTag("entry-category").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("category-new").fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(500)
            shot("63b-task-category-sheet")
            compose.onAllNodesWithText("Trabalho")[0].performClick()
            compose.waitUntil(5_000) { runBlocking { graph.db.entries().get(ids[1])!!.category } == "Trabalho" }
            // The sheet closed, and the chip in the task says the new one.
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("category-new").fetchSemanticsNodes().isEmpty() }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Trabalho", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(compose.onAllNodesWithText("Casa", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        } finally {
            runBlocking { ids.forEach { graph.db.entries().delete(it) } }
        }
    }

    /**
     * Remédios: today's times to tick (by person when there are some), the medicines in use with their
     * dose and treatment, the people filter; Hoje shows the day's times; a medicine is set by hand.
     */
    @Test
    fun medicinesHaveTheirOwnTab() {
        val start = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        // Losartana an hour ago (to tick in Hoje, which shows from 2 hours ago to the day's end) and later today.
        val hourAgo = java.time.LocalTime.now(zone).minusHours(1).withSecond(0).withNano(0)
        val later = hourAgo.plusHours(4)
        fun times(vararg t: String) = com.villamediana.novelo.meds.Doses.writeTimes(t.map { java.time.LocalTime.parse(it) })
        val ids = runBlocking {
            val m = graph.db.meds()
            listOf(
                com.villamediana.novelo.data.Med(name = "Amoxicilina", strength = "500 mg", dose = "½ comprimido", person = "Cooper", times = times("08:00", "16:00", "00:00"), everyHours = 8, startsAt = start - 2 * day, endsAt = com.villamediana.novelo.meds.Doses.endOf(LocalDate.now(zone).plusDays(4), zone), notes = "depois de comer", createdAt = now, updatedAt = now),
                com.villamediana.novelo.data.Med(name = "Losartana", strength = "50 mg", dose = "1 comprimido", times = com.villamediana.novelo.meds.Doses.writeTimes(listOf(hourAgo, later)), startsAt = start - 30 * day, createdAt = now, updatedAt = now),
                com.villamediana.novelo.data.Med(name = "Vitamina D", strength = "2000 UI", dose = "1 cápsula", person = "Aurora", times = times("09:00"), startsAt = start - day, createdAt = now, updatedAt = now),
                com.villamediana.novelo.data.Med(name = "Dipirona", strength = "1 g", dose = "1 comprimido", startsAt = start - day, createdAt = now, updatedAt = now),
            ).map { m.insert(it) }
        }
        val nav = Nav().apply { go(Screen.Library(Filter.MEDS)) }
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val sc = nav.top) {
                    is Screen.Library -> LibraryScreen(nav, sc)
                    is Screen.Med -> com.villamediana.novelo.ui.meds.MedScreen(nav, sc.id)
                    else -> Unit
                }
            }
        }
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Amoxicilina").fetchSemanticsNodes().isNotEmpty() }
            for (w in listOf("Todos", "Você", "Cooper", "Aurora")) compose.onAllNodesWithText(w)[0].assertExists()
            compose.mainClock.advanceTimeBy(800)
            shot("70-meds")
            // Further down, the cards: the dose worked out, the one only when needed.
            compose.onNodeWithTag("meds").performScrollToNode(androidx.compose.ui.test.hasText("½ comprimido · 250 mg (de 500 mg)"))
            compose.mainClock.advanceTimeBy(800)
            assertTrue(compose.onAllNodesWithTag("dose-dots", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            shot("70a-meds-cards")
            compose.onNodeWithTag("meds").performScrollToNode(androidx.compose.ui.test.hasText("quando precisar"))
            compose.onNodeWithTag("meds").performScrollToIndex(0)
            // Remédios is the list: no times of the day here (they are Hoje's).
            assertTrue(compose.onAllNodesWithTag("today-time").fetchSemanticsNodes().isEmpty())
            // Only Cooper's.
            compose.onAllNodesWithText("Cooper")[0].performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Losartana").fetchSemanticsNodes().isEmpty() }
            compose.onAllNodesWithText("Amoxicilina")[0].assertExists()
            compose.mainClock.advanceTimeBy(800)
            shot("70b-meds-cooper")
            // Hoje: its times from 2 hours ago on, in Pra hoje; the Losartana of an hour ago, ticked there.
            nav.go(Screen.Library(Filter.TODAY))
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("today-time").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Pra hoje").assertExists()
            val ago = LocalDate.now(zone).atTime(hourAgo).atZone(zone).toInstant().toEpochMilli()
            if (hourAgo.isBefore(java.time.LocalTime.now(zone))) {
                compose.onNodeWithTag("tick-${ids[1]}-$ago", useUnmergedTree = true).performClick()
                compose.waitUntil(5_000) { runBlocking { graph.db.meds().takenBetween(ago, ago).any { it.medId == ids[1] } } }
            }
            compose.mainClock.advanceTimeBy(800)
            shot("71-today-meds")
            // A medicine set by hand: half a tablet comes to 250 mg; one is the box itself.
            nav.go(Screen.Med(ids[0]))
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("med-name").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("med-amount").assertExists()
            compose.mainClock.advanceTimeBy(800)
            shot("72-med")
            compose.onNodeWithText("1").performClick()
            compose.waitUntil(5_000) { runBlocking { graph.db.meds().get(ids[0])!!.dose } == "1 comprimido" }
            assertTrue(compose.onAllNodesWithTag("med-amount").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithText("Horários certos").performClick()
            compose.waitUntil(5_000) { runBlocking { graph.db.meds().get(ids[0])!!.everyHours } == null }
            compose.onNodeWithText("7 dias").performScrollTo().performClick()
            compose.waitUntil(5_000) {
                runBlocking { graph.db.meds().get(ids[0])!! }.let { it.endsAt == com.villamediana.novelo.meds.Doses.endOf(com.villamediana.novelo.meds.Doses.dayOf(it.startsAt, zone).plusDays(6), zone) }
            }
            compose.mainClock.advanceTimeBy(800)
            shot("72b-med-fixed")
            // Changed elsewhere while open (the model): the page follows it.
            runBlocking { graph.db.meds().update(graph.db.meds().get(ids[0])!!.copy(name = "Amoxicilina infantil")) }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Amoxicilina infantil").fetchSemanticsNodes().isNotEmpty() }
            // A new one by hand: it opens on its name; left without one, it isn't kept.
            nav.back()
            nav.go(Screen.Library(Filter.MEDS))
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Novo remédio").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Novo remédio").performClick()
            compose.waitUntil(5_000) { nav.top is Screen.Med }
            val made = (nav.top as Screen.Med).id
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("med-name").fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(800)
            shot("73-med-new")
            nav.back()
            compose.waitUntil(5_000) { runBlocking { graph.db.meds().get(made) } == null }
        } finally {
            runBlocking { graph.db.meds().all().forEach { graph.db.meds().delete(it.id) } }
        }
    }

    /** Feitas folds: in Tarefas and in Hoje only its name and how many; a tap opens it and the done ones come down under it. */
    @Test
    fun theDoneOnesFold() {
        val ids = runBlocking {
            listOf(
                Entry(kind = "task", title = "Mandar o relatório", status = "todo", category = "Trabalho", createdAt = now, updatedAt = now),
                Entry(kind = "task", title = "Consertar a pia", status = "todo", category = "Casa", createdAt = now, updatedAt = now),
                Entry(kind = "task", title = "Pagar a luz", status = "done", category = "Casa", doneAt = now, createdAt = now - day, updatedAt = now),
                Entry(kind = "task", title = "Comprar ração", status = "done", category = "Casa", doneAt = now, createdAt = now - day, updatedAt = now),
            ).map { graph.db.entries().insert(it) }
        }
        val nav = Nav().apply { go(Screen.Library(Filter.TASKS)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { (nav.top as? Screen.Library)?.let { LibraryScreen(nav, it) } } }
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Mandar o relatório").fetchSemanticsNodes().isNotEmpty() }
            // A group per category, under its name; Feitas folded with its count.
            compose.onAllNodesWithText("Trabalho")[0].assertExists()
            compose.onNodeWithText("Feitas").assertExists()
            assertTrue(compose.onAllNodesWithText("Pagar a luz").fetchSemanticsNodes().isEmpty())
            compose.mainClock.advanceTimeBy(800)
            shot("74-tasks-by-category")
            compose.onNodeWithTag("fold").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Pagar a luz").fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(800)
            shot("74b-tasks-done-open")
            // Hoje: the done ones of today folded too.
            nav.go(Screen.Library(Filter.TODAY))
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Feitas hoje").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(compose.onAllNodesWithText("Comprar ração").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("fold").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Comprar ração").fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(800)
            shot("75-today-done-open")
        } finally {
            runBlocking { ids.forEach { graph.db.entries().delete(it) } }
        }
    }

    /** Ajustes › Abas: the tabs in their order, an eye on each; one hidden is gone from the library. */
    @Test
    fun theTabsAreSetInAjustes() {
        runBlocking { graph.settings.setTabs(emptyList(), emptySet()) }
        val nav = Nav().apply { go(Screen.Settings()) }
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val sc = nav.top) {
                    is Screen.Settings -> SettingsScreen(nav)
                    is Screen.Library -> LibraryScreen(nav, sc)
                    else -> Unit
                }
            }
        }
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Abas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Abas").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("tab-eye-gallery").fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(800)
            shot("76-settings-tabs")
            compose.onNodeWithTag("tab-eye-gallery").performScrollTo().performClick()
            compose.waitUntil(5_000) { graph.settings.now.value.tabsHidden == "gallery" }
            // The library: Hoje, Tarefas, Diário… and no Galeria.
            nav.go(Screen.Library(Filter.TODAY))
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Tarefas").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(compose.onAllNodesWithText("Galeria").fetchSemanticsNodes().isEmpty())
        } finally {
            runBlocking { graph.settings.setTabs(emptyList(), emptySet()) }
        }
    }

    /**
     * Hoje by its times (1.67, 1.69): one card per hour from 2 hours ago to the day's end, the medicines and the
     * tasks of that hour together (the next one in the accent); one left more than 2 hours, in Atrasadas; the
     * others "ao longo do dia".
     */
    @Test
    fun hojeGoesByTheHour() {
        val today = LocalDate.now(zone)
        val nowTime = java.time.LocalTime.now(zone).withSecond(0).withNano(0)
        // Kept inside today whatever the hour the test runs.
        val earlierTime = nowTime.minusHours(3).let { if (it.isAfter(nowTime)) java.time.LocalTime.MIN else it }
        val earlier = today.atTime(earlierTime).atZone(zone).toInstant().toEpochMilli()
        val nextTime = nowTime.plusHours(1).let { if (it.isBefore(nowTime)) java.time.LocalTime.of(23, 59) else it }
        val next = today.atTime(nextTime).atZone(zone).toInstant().toEpochMilli()
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val ids = runBlocking {
            listOf(
                Entry(kind = "task", title = "Ligar pro banco", status = "todo", dueAt = earlier, dueHasTime = true, createdAt = now, updatedAt = now),
                Entry(kind = "task", title = "Comida meninos", status = "todo", remindAt = next, createdAt = now, updatedAt = now),
                Entry(kind = "task", title = "Pagar a luz", status = "todo", dueAt = start, createdAt = now, updatedAt = now),
            ).map { graph.db.entries().insert(it) }
        }
        // A medicine at the same hour as the boys' dinner: the same card.
        val med = runBlocking {
            graph.db.meds().insert(com.villamediana.novelo.data.Med(name = "Vitamina D", dose = "1 cápsula", person = "Aurora", times = com.villamediana.novelo.meds.Doses.writeTimes(listOf(nextTime)), startsAt = start - day, createdAt = now, updatedAt = now))
        }
        val nav = Nav().apply { go(Screen.Library(Filter.TODAY)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { (nav.top as? Screen.Library)?.let { LibraryScreen(nav, it) } } }
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Comida meninos").fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Vitamina D").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Pra hoje").assertExists()
            compose.onNodeWithText("Ao longo do dia").assertExists()
            compose.onAllNodesWithText("próximo")[0].assertExists()
            val together = androidx.compose.ui.test.hasTestTag("today-time") and
                androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Comida meninos")) and
                androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Vitamina D"))
            assertEquals(1, compose.onAllNodes(together, useUnmergedTree = true).fetchSemanticsNodes().size)
            // 3 hours ago and not done: in Atrasadas, not among the times.
            if (nowTime.hour >= 3) {
                compose.onNodeWithText("Atrasadas").assertExists()
                val inTimes = androidx.compose.ui.test.hasTestTag("today-time") and androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Ligar pro banco"))
                assertTrue(compose.onAllNodes(inTimes, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            }
            compose.mainClock.advanceTimeBy(800)
            shot("77-today-by-the-hour")
            // The task ticked at its hour: done, it leaves the card; the medicine stays.
            compose.onNodeWithTag("check-task-${ids[1]}", useUnmergedTree = true).performClick()
            compose.waitUntil(5_000) { runBlocking { graph.db.entries().get(ids[1])!!.status } == "done" }
            compose.onAllNodesWithText("Vitamina D")[0].assertExists()
        } finally {
            runBlocking { ids.forEach { graph.db.entries().delete(it) }; graph.db.meds().delete(med) }
        }
    }

    /**
     * The swipe on tasks is paused (1.81.1; it fought with the tabs' and was easy to do by mistake): a swipe on a task,
     * in Hoje (at its hour) or in Tarefas, turns the tab as before 1.81 and leaves the task as it was.
     */
    @Test
    fun aSwipeOnATaskTurnsTheTabAndLeavesItAsItWas() {
        val today = LocalDate.now(zone)
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val nowTime = java.time.LocalTime.now(zone).withSecond(0).withNano(0)
        val nextTime = nowTime.plusHours(1).let { if (it.isBefore(nowTime)) java.time.LocalTime.of(23, 59) else it }
        val next = today.atTime(nextTime).atZone(zone).toInstant().toEpochMilli()
        val rule = com.villamediana.novelo.remind.Repeat(com.villamediana.novelo.remind.Repeat.DAY, time = "%02d:%02d".format(nextTime.hour, nextTime.minute))
        val ids = runBlocking {
            listOf(
                Entry(kind = "task", title = "Academia", status = "todo", remindAt = next, repeat = com.villamediana.novelo.remind.Repeat.write(rule), occursFrom = start, category = "Saúde", createdAt = now, updatedAt = now),
                Entry(kind = "task", title = "Trocar a lâmpada da sala", status = "todo", category = "Casa", createdAt = now, updatedAt = now),
            ).map { graph.db.entries().insert(it) }
        }
        val before = runBlocking { ids.map { graph.db.entries().get(it)!! } }
        val nav = Nav().apply { go(Screen.Library(Filter.TODAY)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { (nav.top as? Screen.Library)?.let { LibraryScreen(nav, it) } } }
        fun e(i: Int) = runBlocking { graph.db.entries().get(ids[i])!! }
        fun same(i: Int) = e(i).let { it.status == before[i].status && it.doneTimes == before[i].doneTimes && it.skippedTimes == before[i].skippedTimes && it.dueAt == before[i].dueAt && it.remindAt == before[i].remindAt }
        try {
            // Hoje, a task at its hour: no swipe actions for a screen reader any more, and a swipe to the left goes to Tarefas.
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("today-task-${ids[0]}").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(null, compose.onNodeWithTag("today-task-${ids[0]}").fetchSemanticsNode().config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsActions.CustomActions) { null })
            compose.onNodeWithTag("today-task-${ids[0]}").performTouchInput { swipeLeft() }
            compose.waitUntil(5_000) { (nav.top as Screen.Library).filter == Filter.TASKS }
            compose.waitForIdle()
            assertTrue(same(0))
            // Tarefas: a swipe to the left on a task goes on to the next tab, the task untouched.
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Trocar a lâmpada da sala").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(androidx.compose.ui.test.hasText("Trocar a lâmpada da sala") and androidx.compose.ui.test.hasClickAction()).performTouchInput { swipeLeft() }
            compose.waitUntil(5_000) { (nav.top as Screen.Library).filter == Filter.DIARY }
            compose.waitForIdle()
            assertTrue(same(1))
            assertTrue(same(0))
        } finally {
            runBlocking { ids.forEach { graph.db.entries().delete(it) } }
        }
    }

    /** A time let go while the swipe was there (1.81.0) still shows on the task's page, and a tap brings it back. */
    @Test
    fun aTimeLetGoBeforeStillShowsOnItsPage() {
        val today = LocalDate.now(zone)
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val nowTime = java.time.LocalTime.now(zone).withSecond(0).withNano(0)
        val nextTime = nowTime.plusHours(1).let { if (it.isBefore(nowTime)) java.time.LocalTime.of(23, 59) else it }
        val next = today.atTime(nextTime).atZone(zone).toInstant().toEpochMilli()
        val rule = com.villamediana.novelo.remind.Repeat(com.villamediana.novelo.remind.Repeat.DAY, time = "%02d:%02d".format(nextTime.hour, nextTime.minute))
        val id = runBlocking {
            graph.db.entries().insert(
                Entry(kind = "task", title = "Academia", status = "todo", remindAt = next, repeat = com.villamediana.novelo.remind.Repeat.write(rule), occursFrom = start, category = "Saúde", createdAt = now, updatedAt = now),
            ).also { graph.library.skipTime(it, next) }
        }
        fun e() = runBlocking { graph.db.entries().get(id)!! }
        assertTrue(next in com.villamediana.novelo.remind.Repeat.skippedOf(e()))
        val nav = Nav().apply { go(Screen.Entry(id)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { (nav.top as? Screen.Entry)?.let { EntryScreen(nav, it.id) } } }
        try {
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-skipped-$next").fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(600)
            shot("90-entry-a-time-let-go")
            compose.onNodeWithTag("entry-skipped-$next").performClick()
            compose.waitUntil(5_000) { com.villamediana.novelo.remind.Repeat.skippedOf(e()).isEmpty() }
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-time-$next").fetchSemanticsNodes().isNotEmpty() }
            assertEquals("todo", e().status)
        } finally {
            runBlocking { graph.db.entries().delete(id) }
        }
    }

    /** Notas: one list in the order she sets — the newest on top, a note held and dragged moves; each card says its day. */
    @Test
    fun aNoteHeldAndDraggedMoves() {
        val ids = runBlocking {
            listOf("Primeira", "Segunda", "Terceira").mapIndexed { i, title -> graph.db.entries().insert(Entry(kind = "note", title = title, body = "Ideia $i.", createdAt = now - (3 - i) * day, updatedAt = now)) }
        }
        val nav = Nav().apply { go(Screen.Library(Filter.NOTES)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { LibraryScreen(nav, Screen.Library(Filter.NOTES)) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Terceira").fetchSemanticsNodes().isNotEmpty() }
        // The newest first, no day labels; the day on the card.
        fun top(t: String) = compose.onNodeWithText(t).fetchSemanticsNode().boundsInRoot.top
        assertTrue(top("Terceira") < top("Segunda") && top("Segunda") < top("Primeira"))
        assertTrue(compose.onAllNodesWithText("Hoje").fetchSemanticsNodes().size <= 1) // only the tab, no day label
        compose.mainClock.advanceTimeBy(400)
        shot("60-notes-by-hand")
        holdAndDrag(compose.onNodeWithText("Terceira"), steps = 16, by = 0.3f)
        val order = runBlocking {
            withTimeout(5_000) {
                var o: List<Long>
                while (true) {
                    val pos = ids.associateWith { graph.db.entries().get(it)!!.position }
                    o = ids.filter { pos[it] != null }.sortedBy { pos[it] }
                    if (o.size == 3) break
                    kotlinx.coroutines.delay(20)
                }
                o
            }
        }
        // Terceira went down: Segunda is on top now.
        assertEquals(ids[1], order.first())
    }

    /** Diário: the day's photos slide sideways on its card; a tap opens the photo big (not the entry), the day's side by side. */
    @Test
    fun theDiaryCardsPhotosAreACarousel() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = File(context.filesDir, "captures").apply { mkdirs() }
        val colors = listOf(0xFFE8A87C, 0xFF85CDCA, 0xFFC38D9E, 0xFF41B3A3, 0xFFE27D60, 0xFF659DBD).map { it.toInt() }
        runBlocking {
            graph.db.entries().insert(Entry(kind = "diary", title = "Dia de praia", body = "Fomos à praia.", createdAt = now - 3_600_000L, updatedAt = now))
            colors.forEachIndexed { i, color ->
                val f = File(dir, "beach-$i.jpg")
                val b = Bitmap.createBitmap(if (i % 2 == 0) 80 else 48, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                graph.db.captures().insert(com.villamediana.novelo.data.Capture(createdAt = now - 3_000_000L + i * 60_000L, source = "photo", imagePath = f.path, state = com.villamediana.novelo.data.Capture.DONE))
            }
        }
        val nav = Nav().apply { go(Screen.Library(Filter.DIARY)) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { (nav.top as? Screen.Library)?.let { LibraryScreen(nav, it) } } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("diary-photo-0", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("6 fotos", substring = true, useUnmergedTree = true).assertExists()
        compose.mainClock.advanceTimeBy(800)
        shot("61-diary-carousel")
        compose.onNodeWithTag("diary-photo-1", useUnmergedTree = true).performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithContentDescription("photo-viewer").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("2 / 6").assertExists()
        // Still on the list (the entry didn't open); closed, back where it was.
        assertTrue(nav.top is Screen.Library)
        compose.onNodeWithContentDescription("Fechar").performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithContentDescription("photo-viewer").fetchSemanticsNodes().isEmpty() }
        assertTrue(nav.top is Screen.Library)
        // Swiped on to its end and past it, again and again: the carousel stops there, the tab stays Diário.
        repeat(4) {
            compose.onNodeWithTag("diary-photos", useUnmergedTree = true).performTouchInput { swipe(Offset(right - 10f, centerY), Offset(left + 10f, centerY), 150) }
            compose.mainClock.advanceTimeBy(600)
        }
        compose.waitForIdle()
        assertEquals(Filter.DIARY, (nav.top as Screen.Library).filter)
        compose.onNodeWithText("Dia de praia").assertExists()
    }

    /** Diário: a + writes today's by hand while today has none; once today has one, no +. */
    @Test
    fun theDiaryPlusWritesTodayOnly() {
        runBlocking { graph.db.entries().insert(Entry(kind = "diary", title = "Ontem", body = "Foi bom.", createdAt = now - day, updatedAt = now)) }
        val nav = Nav().apply { go(Screen.Library(Filter.DIARY)) }
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                when (val s = nav.top) {
                    is Screen.Library -> LibraryScreen(nav, s)
                    is Screen.Entry -> EntryScreen(nav, s.id)
                    else -> Unit
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Diário de hoje").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Diário de hoje").performClick()
        compose.waitUntil(5_000) { nav.top is Screen.Entry }
        val made = runBlocking { graph.db.entries().get((nav.top as Screen.Entry).id)!! }
        assertEquals("diary", made.kind)
        // Written without a title and left: kept, with its day's title.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("entry-title").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("entry-body").performTextInput("Hoje escrevi à mão.")
        compose.mainClock.advanceTimeBy(300)
        nav.back()
        compose.waitUntil(5_000) { runBlocking { graph.db.entries().get(made.id)?.title } == com.villamediana.novelo.mind.DayDiary.title(made.createdAt, zone) }
        // Today has one now: no +.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Hoje escrevi à mão.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithContentDescription("Diário de hoje").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun privacyInSettings() {
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { SettingsScreen(Nav()) } }
        compose.onNodeWithText("Privacidade").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Biometria para dados sensíveis").assertExists()
        // No line explaining what biometrics is (she knows).
        assertTrue(compose.onAllNodesWithText("Digital, rosto", substring = true).fetchSemanticsNodes().isEmpty())
        shot("51-settings-privacy")
    }

    @Test
    fun theVoiceCommandIsPausedHiddenAndOffEvenForWhoHadItOn() {
        // 1.85.5: paused. Someone who had it on before the update: off, and nothing turns it on again.
        val app = graph.appContext as android.app.Application
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS)
        app.getSharedPreferences("wake", android.content.Context.MODE_PRIVATE).edit().putBoolean("on", true).commit()
        assertFalse(com.villamediana.novelo.wake.WakePrefs.ENABLED)
        assertFalse(com.villamediana.novelo.wake.WakePrefs.on(app))
        com.villamediana.novelo.wake.WakeService.sync(app)
        assertFalse(app.getSharedPreferences("wake", android.content.Context.MODE_PRIVATE).getBoolean("on", true))
        com.villamediana.novelo.wake.WakePrefs.set(app, true)
        assertFalse(com.villamediana.novelo.wake.WakePrefs.on(app))
        assertNull(org.robolectric.Shadows.shadowOf(app).nextStartedService)
        // Ajustes has no "Comando de voz".
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { SettingsScreen(Nav()) } }
        compose.mainClock.advanceTimeBy(600)
        assertTrue(compose.onAllNodesWithText("Comando de voz").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theVoiceCommandIsTurnedOnInItsSection() {
        // Paused since 1.85.5: comes back with WakePrefs.ENABLED.
        org.junit.Assume.assumeTrue(com.villamediana.novelo.wake.WakePrefs.ENABLED)
        val app = graph.appContext as android.app.Application
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS)
        com.villamediana.novelo.wake.WakePrefs.set(app, false)
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { androidx.compose.foundation.layout.Column { com.villamediana.novelo.ui.settings.VoiceSection() } } }
        try {
            compose.onNodeWithText("Ouvir “Novelo”").assertExists()
            compose.onNodeWithText("Desligado").assertExists()
            // No "Conversar agora" (1.85.3): only the word opens a conversation.
            assertTrue(compose.onAllNodesWithText("Conversar agora").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("voice-wake").performClick()
            compose.waitUntil(5_000) { com.villamediana.novelo.wake.WakePrefs.on(app) }
            compose.onNodeWithText("Com o celular bloqueado", substring = true).assertExists()
            shot("120-settings-voice")
            compose.onNodeWithTag("voice-wake").performClick()
            compose.waitUntil(5_000) { !com.villamediana.novelo.wake.WakePrefs.on(app) }
        } finally {
            com.villamediana.novelo.wake.WakePrefs.set(app, false)
        }
    }

    @Test
    fun theAlarmInSettingsAndANewReminderThatFollowsIt() {
        val id = runBlocking {
            graph.settings.setAlarmByDefault(true)
            graph.settings.setAlarmSound("")
            graph.db.entries().insert(Entry(kind = "task", title = "Tirar o bolo", status = "todo", createdAt = now, updatedAt = now))
        }
        val inSettings = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { if (inSettings.value) SettingsScreen(Nav()) else EntryScreen(Nav(), id) } }
        try {
            // Closed, its line says the sound and how new ones are born.
            compose.onNodeWithText("O do celular · tocam como alarme").performScrollTo().assertExists()
            compose.onNodeWithText("Alarme").performClick()
            compose.mainClock.advanceTimeBy(600)
            compose.onNodeWithText("Som do alarme").assertExists()
            compose.onNodeWithText("Novos lembretes tocam como alarme").assertExists()
            shot("51b-settings-alarm")
            compose.onNodeWithTag("alarm-default").performClick()
            compose.waitUntil(5_000) { !graph.settings.now.value.alarmByDefault }
            compose.onNodeWithText("Lembretes e remédios com hora só avisam", substring = true).assertExists()
            // A reminder put now is born only notifying (she can still turn the alarm on there).
            inSettings.value = false
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Tirar o bolo").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Lembrete").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("alarm-toggle").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Só uma notificação").assertExists()
        } finally {
            runBlocking { graph.settings.setAlarmByDefault(true) }
        }
    }

    @Test
    fun photosSeenBeforeAreThereAtOnceWhenTheirCardComesBack() {
        val photos = listOf(com.villamediana.novelo.mind.Photo(1, "/nao/existe/a.jpg", now, null, null), com.villamediana.novelo.mind.Photo(2, "/nao/existe/b.jpg", now, null, null, turn = 90))
        val shown = androidx.compose.runtime.mutableStateOf(true)
        val firstSeen = ArrayList<Map<Long, Float>?>()
        var latest: Map<Long, Float>? = null
        compose.setContent {
            if (shown.value) {
                val aspects = com.villamediana.novelo.ui.components.rememberAspects(photos, min = 0.5f, max = 2f)
                androidx.compose.runtime.remember { firstSeen += aspects; 0 }
                latest = aspects
            }
        }
        // The first time, read off the main thread (nothing on the first frame).
        compose.waitUntil(5_000) { latest != null }
        org.junit.Assert.assertNull(firstSeen.single())
        // Scrolled away and back: there on its first frame (nothing comes in again).
        shown.value = false
        compose.waitForIdle()
        shown.value = true
        compose.waitForIdle()
        assertEquals(2, firstSeen.size)
        assertEquals(mapOf(1L to 1f, 2L to 1f), firstSeen.last())
    }

    @Test
    fun theAlarmTriesHerSoundFirstThenThePhones() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val mine = "content://media/internal/audio/media/42"
        assertEquals(android.net.Uri.parse(mine), com.villamediana.novelo.remind.AlarmService.sounds(context, mine).first())
        // None chosen: only the phone's (whatever this phone has), never an empty one.
        assertTrue(com.villamediana.novelo.remind.AlarmService.sounds(context, "").none { it.toString() == mine || it.toString().isBlank() })
    }

    @Test
    fun theme() {
        val nav = Nav()
        // (mode, accent, the main screen instead of Tema)
        val look = androidx.compose.runtime.mutableStateOf(Triple(ThemeMode.LIGHT, "", false))
        compose.setContent {
            val (mode, accent, home) = look.value
            NoveloTheme(mode, accent = accent) {
                if (home) HomeScreen(nav, talkAbout = null, onTalkHandled = {})
                else Box(Modifier.fillMaxSize().background(NoveloColors.Background).padding(16.dp)) { ThemeSection() }
            }
        }
        shot("14-theme")
        runBlocking { graph.settings.setAccent("green"); graph.settings.setTheme(ThemeMode.DARK) }
        look.value = Triple(ThemeMode.DARK, "green", false)
        compose.mainClock.advanceTimeBy(600)
        shot("15-theme-dark-green")
        look.value = Triple(ThemeMode.DARK, "graphite", true)
        compose.mainClock.advanceTimeBy(600)
        shot("16-home-dark-graphite")
    }

    @Test
    fun settingsIsOnePageThatOpensInPlace() {
        runBlocking { graph.settings.setBackupFolder("", "") }
        val nav = Nav()
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { SettingsScreen(nav) } }
        // One page: each part a line, closed, saying how it is.
        for (part in listOf("Inteligência", "Tema", "Backup", "Idioma")) compose.onNodeWithText(part).assertExists()
        assertTrue(compose.onAllNodesWithText("Quem pensa").fetchSemanticsNodes().isEmpty())
        // No folder yet: its line says so.
        compose.onNodeWithText("escolher onde guardar").assertExists()
        shot("12-settings")
        // A part opens right there (no other page), one at a time.
        compose.onNodeWithText("Inteligência").performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Quem pensa").assertExists()
        assertEquals(1, nav.stack.size) // nothing was opened on top of it
        shot("12b-settings-intelligence-open")
        compose.onNodeWithText("Backup").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        // Backup is only the folder now (it goes by itself; a folder with a backup brings it back).
        compose.onNodeWithText("Pasta").assertExists()
        assertTrue(compose.onAllNodesWithText("Quem pensa").fetchSemanticsNodes().isEmpty())
        shot("12c-settings-backup-open")
    }

    @Test
    fun theIntelligencePageShowsOnlyWhatTheChoiceNeeds() {
        runBlocking { graph.settings.setThink(Source.API); graph.settings.setHear(Source.LOCAL) }
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { Box(Modifier.fillMaxSize().background(NoveloColors.Background).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp)) { com.villamediana.novelo.ui.settings.IntelligenceSection() } } }
        try {
            // Who hears, who sees and who thinks, each the Novelo or her API.
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Quem pensa").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Quem ouve").assertExists()
            compose.onNodeWithText("Quem vê").assertExists()
            // The Novelo hears and sees: its model is the download here (no API that hears to fill).
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Ouvido e olhos do Novelo").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(compose.onAllNodesWithText("API de quem ouve").fetchSemanticsNodes().isEmpty())
            // Her API thinks: its provider and key, no button to test (it tests by itself).
            compose.onNodeWithText("API de quem pensa").assertExists()
            assertTrue(compose.onAllNodesWithText("Conexão").fetchSemanticsNodes().isEmpty())
            compose.mainClock.advanceTimeBy(500)
            shot("30-settings-intelligence")
            // Her API hears and sees: their own providers (for hearing only those that hear), keys and models; no download.
            runBlocking { graph.settings.setHear(Source.API); graph.settings.setSee(Source.API); graph.settings.setThink(Source.NOVELO) }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("API de quem ouve").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("API de quem vê").assertExists()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Ouvido e olhos do Novelo").fetchSemanticsNodes().isEmpty() && compose.onAllNodesWithText("Olhos do Novelo").fetchSemanticsNodes().isEmpty() }
            assertTrue(compose.onAllNodesWithText("API de quem pensa").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("provider-line-hear").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("OpenAI").fetchSemanticsNodes().isNotEmpty() }
            for (deaf in listOf("Anthropic", "OpenRouter", "Kimi")) assertTrue(deaf, compose.onAllNodesWithText(deaf).fetchSemanticsNodes().isEmpty())
            compose.onNodeWithText("OpenAI").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Chave").fetchSemanticsNodes().isNotEmpty() }
            compose.mainClock.advanceTimeBy(500)
            shot("30b-settings-intelligence-hears-api")
            // All the Novelo's: nothing to fill, only its model.
            runBlocking { graph.settings.setHear(Source.LOCAL); graph.settings.setSee(Source.LOCAL) }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Chave").fetchSemanticsNodes().isEmpty() }
            compose.mainClock.advanceTimeBy(500)
            shot("30c-settings-intelligence-novelo")
        } finally {
            runBlocking {
                graph.settings.setHear(Source.LOCAL); graph.settings.setSee(Source.LOCAL)
                graph.settings.setApiProvider(com.villamediana.novelo.settings.Job.HEAR, ""); graph.settings.setApiProvider(com.villamediana.novelo.settings.Job.SEE, "")
            }
        }
    }

    @Test
    fun backupInSettings() {
        val nav = Nav()
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().background(NoveloColors.Background).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp)) {
                    com.villamediana.novelo.ui.settings.BackupSection()
                }
            }
        }
        try {
            // No folder yet: the one line, to choose it.
            compose.onNodeWithText("escolher onde guardar").performScrollTo().assertExists()
            runBlocking {
                graph.settings.setBackupFolder("content://com.android.externalstorage.documents/tree/primary%3ADocuments", "Documents/Novelo backup.zip")
                graph.settings.setBackupDone(System.currentTimeMillis(), "120 itens · 34 fotos")
            }
            // The folder, and when the last backup went (it goes by itself after every change): nothing
            // to do by hand, nothing to import (choosing a folder with a backup brings it back).
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Documents/Novelo backup.zip").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(compose.onAllNodesWithText("último: hoje", substring = true).fetchSemanticsNodes().isNotEmpty())
            for (gone in listOf("Importar backup", "Fazer agora", "Automático")) assertTrue(gone, compose.onAllNodesWithText(gone).fetchSemanticsNodes().isEmpty())
            compose.mainClock.advanceTimeBy(500)
            shot("18-settings-backup")
        } finally {
            runBlocking { graph.settings.setBackupFolder("", "") }
        }
    }

    @Test
    fun theOpeningIsTheButton() {
        // The opening's icon box is 288dp: its ball has to be the button's (168dp) and whole (inside the 192dp mask).
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                Box(Modifier.fillMaxSize().background(NoveloColors.Background), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.res.painterResource(com.villamediana.novelo.R.drawable.novelo_splash_vermilion),
                        contentDescription = null,
                        modifier = Modifier.size(androidx.compose.ui.unit.Dp(288f)),
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(300)
        shot("31-opening")
    }

    @Test
    fun theFirstStepsGoOneByOne() {
        // A new phone: nothing of her own intelligence set up yet.
        runBlocking {
            graph.settings.setApiProvider("")
            graph.settings.setApiBase("")
            graph.settings.setApiKey("")
            graph.settings.setThinkModel("")
            graph.settings.setBackupFolder("", "")
            graph.settings.setThink(com.villamediana.novelo.settings.Source.NOVELO)
            // …nor of the one that hears.
            graph.settings.setHear(com.villamediana.novelo.settings.Source.LOCAL)
            graph.settings.setApiProvider(com.villamediana.novelo.settings.Job.HEAR, "")
            graph.settings.setApiBase(com.villamediana.novelo.settings.Job.HEAR, "")
            graph.settings.setApiKey(com.villamediana.novelo.settings.Job.HEAR, "")
            graph.settings.setModel(com.villamediana.novelo.settings.Job.HEAR, "")
        }
        var done = false
        compose.setContent { NoveloTheme(ThemeMode.LIGHT) { com.villamediana.novelo.ui.setup.SetupScreen(onDone = { done = true }) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Microfone").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(500)
        shot("32-setup-permissions")
        compose.onNodeWithText("Agora não").performClick()
        // Right after the permissions, who hears her: the Novelo's ears (they come only when she agrees,
        // Baixar, and go on in the background) or her own API (nothing to download). (This build has
        // no engine: it can't have the ears, so it lets her go; with the engine, Continuar waits for her Baixar.)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Quem vai ouvir você?").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("O ouvido do Novelo").assertExists()
        compose.mainClock.advanceTimeBy(800)
        shot("33a-setup-hear")
        // Her API: whose (only those that hear), then the key; it goes on only when it is whole.
        compose.onNodeWithText("Sua própria API").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("provider-line-hear").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Escolha de quem é a IA").assertExists()
        assertTrue(compose.onAllNodesWithText("Continuar").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("provider-line-hear").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("OpenAI").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("Anthropic").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("OpenAI").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Coloque a chave").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(800)
        shot("33b-setup-hear-own")
        // Back to the Novelo's ears.
        compose.onNodeWithText("O ouvido do Novelo").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Continuar").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continuar").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Onde guardar seu backup?").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(800)
        shot("33-setup-backup")
        // The folder is a must (nothing to skip), with the tip to pick a cloud drive.
        assertTrue(compose.onAllNodesWithText("Depois").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Dica:", substring = true).assertExists()
        runBlocking { graph.settings.setBackupFolder("content://com.android.externalstorage.documents/tree/primary%3ADocuments", "Documents/Novelo backup.zip") }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Continuar").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continuar").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Sua própria inteligência").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(800)
        shot("34-setup-intelligence")
        compose.onNodeWithText("Sua própria inteligência").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("provider-line-think").fetchSemanticsNodes().isNotEmpty() }
        // Her own goes on only when it is whole, and the button says what is missing: whose it is…
        compose.onNodeWithText("Escolha de quem é a IA").assertExists()
        assertTrue(compose.onAllNodesWithText("Continuar").fetchSemanticsNodes().isEmpty())
        // (one line that opens the list, not a row of names)
        compose.onNodeWithTag("provider-line-think").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Anthropic").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(500)
        shot("34b-setup-provider")
        compose.onNodeWithText("Anthropic").performClick()
        // …then the key (the fields only once she chose whose).
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Coloque a chave").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(800)
        shot("35-setup-own")
        // Back to the Novelo's: nothing to fill. The last step: Começar (with the engine, it waits
        // for the ears to be on the phone).
        compose.onNodeWithText("Inteligência do Novelo").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Começar").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Começar").performClick()
        compose.waitUntil(5_000) { done }
        runBlocking {
            graph.settings.setBackupFolder("", "")
            graph.settings.setApiProvider("")
            graph.settings.setApiProvider(com.villamediana.novelo.settings.Job.HEAR, "")
            graph.settings.setHear(com.villamediana.novelo.settings.Source.LOCAL)
            graph.settings.setThink(com.villamediana.novelo.settings.Source.API)
        }
    }

    @Test
    fun theWordsFollowTheChosenLanguage() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        com.villamediana.novelo.settings.Lang.set(context, com.villamediana.novelo.settings.AppLang.EN)
        try {
            val nav = Nav()
            compose.setContent { NoveloTheme(ThemeMode.LIGHT) { SettingsScreen(nav) } }
            compose.onNodeWithText("Settings").assertExists()
            compose.onNodeWithText("Intelligence").assertExists()
            compose.onNodeWithText("Language").assertExists()
            compose.onNodeWithText("English").assertExists()
            compose.mainClock.advanceTimeBy(500)
            shot("36-settings-english")
        } finally {
            com.villamediana.novelo.settings.Lang.set(context, com.villamediana.novelo.settings.AppLang.PT)
        }
    }

    @Test
    fun thePickerMovesWithTheLanguage() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        try {
            compose.setContent { NoveloTheme(ThemeMode.LIGHT) { SettingsScreen(Nav()) } }
            compose.onNodeWithText("Idioma").performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(600)
            compose.onNodeWithText("English").performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(600)
            compose.onNodeWithText("Language").assertExists()
            compose.onNodeWithText("English").assertIsSelected()
            compose.onNodeWithText("Português").assertIsNotSelected()
        } finally {
            com.villamediana.novelo.settings.Lang.set(context, com.villamediana.novelo.settings.AppLang.PT)
        }
    }

    @Test
    fun settingsDark() {
        val nav = Nav()
        compose.setContent { NoveloTheme(ThemeMode.DARK) { SettingsScreen(nav) } }
        compose.mainClock.advanceTimeBy(500)
        shot("13-settings-dark")
    }

    @Test
    fun theOrbAndTheDark() {
        val level = mutableFloatStateOf(0.7f)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            NoveloTheme(ThemeMode.DARK) {
                Box(Modifier.fillMaxSize().background(NoveloColors.Background)) {
                    Orb(OrbMode.HOLDING, level, onStart = { true }, onLock = {}, onStop = {}, onCancel = {}, modifier = Modifier.align(androidx.compose.ui.Alignment.Center))
                }
            }
        }
        compose.mainClock.advanceTimeBy(900)
        shot("10-orb-listening-dark")
    }

    @Test
    fun listeningByItselfHasAQuietCancel() {
        val now = System.currentTimeMillis()
        var cancelled = false
        compose.setContent {
            NoveloTheme(ThemeMode.DARK) {
                Box(Modifier.fillMaxSize().background(NoveloColors.Background)) {
                    androidx.compose.foundation.layout.Column(Modifier.align(androidx.compose.ui.Alignment.Center), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        com.villamediana.novelo.ui.home.ListeningText(MindState.Listening(startedAt = now, locked = true, focusId = null), inCancelZone = false, onCancel = { cancelled = true })
                    }
                }
            }
        }
        shot("17-listening-cancel")
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Cancelar")).performClick()
        assertTrue(cancelled)
    }

    @Test
    fun nearTheLongestItSaysQuietlyWhenItCloses() {
        val now = System.currentTimeMillis()
        var startedAt by androidx.compose.runtime.mutableLongStateOf(now - 5 * 60_000L)
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                Box(Modifier.fillMaxSize().background(NoveloColors.Background)) {
                    androidx.compose.foundation.layout.Column(Modifier.align(androidx.compose.ui.Alignment.Center), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        com.villamediana.novelo.ui.home.ListeningText(MindState.Listening(startedAt = startedAt, locked = true, focusId = null, closesAt = startedAt + com.villamediana.novelo.mind.Mind.LONGEST_MS), inCancelZone = false, onCancel = {})
                    }
                }
            }
        }
        // Far from it: nothing said.
        assertTrue(compose.onAllNodesWithTag("closes-in").fetchSemanticsNodes().isEmpty())
        // Two minutes before: a small line under the clock.
        startedAt = now - (com.villamediana.novelo.mind.Mind.LONGEST_MS - 90_000L)
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("closes-in").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("fecha sozinho em 1:", substring = true).assertExists()
        compose.mainClock.advanceTimeBy(500)
        shot("17b-listening-closes-soon")
    }

    @Test
    fun homeDark() {
        seed()
        val nav = Nav()
        compose.setContent { NoveloTheme(ThemeMode.DARK) { HomeScreen(nav, talkAbout = null, onTalkHandled = {}) } }
        shot("11-home-dark")
    }
}
