package com.villamediana.novelo.ui.friends

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.villamediana.novelo.NoveloApplication
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.settings.ThemeMode
import com.villamediana.novelo.social.Friend
import com.villamediana.novelo.social.FriendInvite
import com.villamediana.novelo.social.Presence
import com.villamediana.novelo.social.Sealer
import com.villamediana.novelo.social.Shared
import com.villamediana.novelo.social.SharedDoc
import com.villamediana.novelo.social.Shares
import com.villamediana.novelo.ui.Nav
import com.villamediana.novelo.ui.components.LocalShared
import com.villamediana.novelo.ui.entry.EntryScreen
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.villamediana.novelo.ui.components.paper
import com.villamediana.novelo.ui.theme.NoveloTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Ajustes › Amigos, the share sheet, and a shared page with a friend on it — the cursor where she is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FriendsScreensTest {
    @get:Rule val compose = createComposeRule()
    private val graph get() = NoveloApplication.graph
    private val now = System.currentTimeMillis()

    private fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/novelo-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun friends() = runBlocking {
        val dao = graph.db.social()
        val pub = "B" + "A".repeat(86)
        dao.putFriend(Friend("amizade-ana-0000000000", "Ana", pub, Sealer.seal(ByteArray(16)), "convite-ana-0000000000", true, now - 86_400_000, hue = 4))
        dao.putFriend(Friend("amizade-caio-000000000", "Caio", pub, Sealer.seal(ByteArray(16)), "convite-caio-000000000", false, now - 3_600_000, hue = 3))
        dao.putInvite(FriendInvite("convite-aberto-0000000", Sealer.seal(ByteArray(16)), now))
        runBlocking { graph.friends.setName("Miguel") }
    }

    @Test
    fun friendsInAjustes() {
        friends()
        // (Ajustes shows it only with the Novelo's server; the tests have none: the section itself.)
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().paper().padding(16.dp)) { FriendsSection() }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Caio").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Ana").assertExists()
        compose.onNodeWithText("Convite aberto").assertExists()
        compose.onNodeWithTag("friends-invite").assertExists()
        shot("110-friends")
        // A touch on a friend: ending it is asked once.
        compose.onNodeWithTag("friend-Caio").performClick()
        compose.onNodeWithText("Encerrar a amizade com Caio?").assertExists()
        shot("111-friends-end")
    }

    @Test
    fun shareSheetAndASharedPageWithAFriendWritingInIt() {
        friends()
        val id = runBlocking {
            graph.db.entries().insert(Entry(kind = "note", title = "Lista da viagem", body = "levar casaco\nprotetor solar\ncarregador", createdAt = now, updatedAt = now))
        }
        // Shared with Ana: the doc as this phone has it.
        val doc = SharedDoc("meu").apply { edit(Shares.TITLE, "Lista da viagem"); edit(Shares.BODY, "levar casaco\nprotetor solar\ncarregador") }
        runBlocking {
            graph.db.social().putShared(
                Shared(doc = "doc-da-viagem-000000000", entryId = id, owner = true, key = Sealer.seal(ByteArray(32)), site = "meu", state = graph.shares.stateOf(doc), friends = "[\"amizade-ana-0000000000\"]"),
            )
            graph.shares.publish()
        }
        val sheet = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            NoveloTheme(ThemeMode.LIGHT) {
                if (sheet.value) ShareSheet(id, onInvite = {}, onDismiss = {})
                else androidx.compose.runtime.CompositionLocalProvider(LocalShared provides graph.shares.shared.value) { EntryScreen(Nav(), id) }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("people-bar").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { graph.shares.liveOf("doc-da-viagem-000000000") != null }
        // Ana is on the page, her cursor after "protetor".
        compose.runOnIdle {
            val live = graph.shares.liveOf("doc-da-viagem-000000000")!!
            val docOf = live.javaClass.getDeclaredField("doc").apply { isAccessible = true }.get(live) as SharedDoc
            val at = docOf.anchor(Shares.BODY, "levar casaco\nprotetor".length)
            live.seePeople(listOf(Presence("ana", "Ana", 4, Shares.BODY, at, at, typing = true)), now)
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Ana · aqui").fetchSemanticsNodes().isNotEmpty() }
        shot("112-shared-page")

        compose.runOnIdle { sheet.value = true }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("share-Caio").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("share-stop").assertExists()
        shot("113-share-sheet")
        assertTrue(graph.shares.shared.value.containsKey(id))
    }
}
