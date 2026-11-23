package com.villamediana.novelo.ui.friends

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.villamediana.novelo.NoveloApplication
import com.villamediana.novelo.R
import com.villamediana.novelo.settings.t
import com.villamediana.novelo.social.Friend
import com.villamediana.novelo.social.Friends
import com.villamediana.novelo.social.Shares
import com.villamediana.novelo.ui.components.CheckCircle
import com.villamediana.novelo.ui.components.Group
import com.villamediana.novelo.ui.components.NoveloIcons
import com.villamediana.novelo.ui.components.pressScale
import com.villamediana.novelo.ui.sheets.ConfirmDialog
import com.villamediana.novelo.ui.sheets.NoveloSheet
import com.villamediana.novelo.ui.theme.NoveloAccents
import com.villamediana.novelo.ui.theme.NoveloColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A friend's color: the accent they chose (its index in [NoveloAccents.all]), as it reads on this theme. */
@Composable
fun friendColor(hue: Int): Color {
    val a = NoveloAccents.all.getOrElse(hue) { NoveloAccents.all.first() }
    return if (NoveloColors.palette.dark) a.dark else a.light
}

/** Someone as a round mark: their initial on their color; [here]: on the page now (a soft ring that breathes). */
@Composable
fun Avatar(name: String, hue: Int, size: Dp = 36.dp, here: Boolean = false, modifier: Modifier = Modifier) {
    val color = friendColor(hue)
    val on = com.villamediana.novelo.ui.theme.onAccentFor(color)
    val breath = if (here) {
        val t = rememberInfiniteTransition(label = "here")
        t.animateFloat(0.35f, 0.9f, infiniteRepeatable(tween(1_100), RepeatMode.Reverse), label = "ring").value
    } else 0f
    Box(
        modifier
            .size(size)
            .then(if (here) Modifier.border(2.dp, color.copy(alpha = breath), CircleShape).padding(3.dp) else Modifier)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().firstOrNull()?.uppercase() ?: "?",
            color = on,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.42f).sp,
        )
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Novelo", text))
}

private fun shareLink(context: Context, link: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t(R.string.friends_invite_text, link))
    runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * Ajustes › Amigos: her name (how friends see her), "Convidar" (a link, copied and ready to send), the
 * friends — a touch on one ends the friendship, asked once — and the invites still open.
 */
@Composable
fun FriendsSection() {
    val graph = NoveloApplication.graph
    val friends = graph.friends
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val list by friends.list.collectAsStateWithLifecycle(initialValue = emptyList())
    val open by friends.invites.collectAsStateWithLifecycle(initialValue = emptyList())
    val name by friends.name.collectAsStateWithLifecycle()
    var editing by remember(name) { mutableStateOf(name) }
    var making by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    var ending by remember { mutableStateOf<Friend?>(null) }
    LaunchedEffect(Unit) { runCatching { friends.refresh() } }
    LaunchedEffect(said) { if (said != null) { delay(2_400); said = null } }

    Column(Modifier.fillMaxWidth()) {
        // Her name: how friends see her.
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(editing.ifBlank { "?" }, graph.settings.now.value.accent.let { id -> NoveloAccents.all.indexOfFirst { it.id == id }.coerceAtLeast(0) }, 40.dp)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                if (editing.isEmpty()) Text(t(R.string.friends_your_name), style = MaterialTheme.typography.titleMedium, color = NoveloColors.TextFaint)
                BasicTextField(
                    value = editing,
                    onValueChange = { editing = it.take(40) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(color = NoveloColors.Text),
                    cursorBrush = SolidColor(NoveloColors.Accent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { scope.launch { friends.setName(editing) } }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused && editing != name) scope.launch { friends.setName(editing) } }.testTag("friends-name"),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        // Convidar: the link is copied and the phone's share opens (WhatsApp, a message…).
        val interaction = remember { MutableInteractionSource() }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .pressScale(interaction, 0.97f)
                .clip(RoundedCornerShape(18.dp))
                .background(NoveloColors.Accent)
                .clickable(interactionSource = interaction, indication = null, enabled = !making) {
                    making = true
                    scope.launch {
                        try {
                            if (name.isBlank() && editing.isNotBlank()) friends.setName(editing)
                            val link = friends.invite()
                            copy(context, link)
                            said = t(R.string.friends_link_copied)
                            graph.social.watch()
                            shareLink(context, link)
                        } catch (e: Exception) {
                            said = t(R.string.friends_failed)
                        } finally {
                            making = false
                        }
                    }
                }
                .padding(vertical = 14.dp)
                .testTag("friends-invite"),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(NoveloIcons.Link, null, tint = NoveloColors.OnAccent, modifier = Modifier.size(20.dp).graphicsLayer { alpha = if (making) 0.5f else 1f })
            Spacer(Modifier.width(10.dp))
            Text(t(R.string.friends_invite), style = MaterialTheme.typography.titleMedium, color = NoveloColors.OnAccent)
        }
        AnimatedVisibility(said != null, enter = fadeIn(), exit = fadeOut()) {
            Text(said.orEmpty(), style = MaterialTheme.typography.labelLarge, color = NoveloColors.TextMuted, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("friends-said"), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        if (list.isNotEmpty() || open.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Group(
                Modifier,
                *list.map { f ->
                    @Composable {
                        Row(
                            Modifier.fillMaxWidth().clickable { ending = f }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("friend-${f.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Avatar(f.name, f.hue, 34.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(f.name, style = MaterialTheme.typography.titleMedium, color = NoveloColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                    }
                }.toTypedArray(),
                *open.map { i ->
                    @Composable {
                        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(34.dp).clip(CircleShape).border(1.4.dp, NoveloColors.TextFaint, CircleShape), contentAlignment = Alignment.Center) {
                                Icon(NoveloIcons.Link, null, tint = NoveloColors.TextFaint, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(t(R.string.friends_pending), style = MaterialTheme.typography.bodyMedium, color = NoveloColors.TextMuted, modifier = Modifier.weight(1f))
                            com.villamediana.novelo.ui.home.QuietIcon(NoveloIcons.Close, t(R.string.cancel), { scope.launch { friends.cancel(i.code) } }, alpha = 0.5f, size = 40.dp)
                        }
                    }
                }.toTypedArray(),
            )
        }
    }
    ending?.let { f ->
        ConfirmDialog(
            title = t(R.string.friends_end_title, f.name),
            line = t(R.string.friends_end_line),
            yes = t(R.string.friends_end),
            onYes = {
                ending = null
                scope.launch { runCatching { friends.unfriend(f.id) }.onFailure { said = t(R.string.friends_failed) } }
            },
            onDismiss = { ending = null },
        )
    }
}

/** How many friends, in a few words (Ajustes' line). */
fun friendsSummary(n: Int): String = when (n) {
    0 -> t(R.string.friends_none)
    1 -> t(R.string.friends_one)
    else -> t(R.string.friends_many, n)
}

/**
 * A friend link opened (from a message, the camera): who it is from, big, and "Aceitar". Her name is
 * asked here when she never said it (it is how the other one will see her).
 */
@Composable
fun InviteSheet(code: String, secret: ByteArray, onDone: () -> Unit) {
    val graph = NoveloApplication.graph
    val friends = graph.friends
    val scope = rememberCoroutineScope()
    var inv by remember { mutableStateOf<Friends.Invitation?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val name by friends.name.collectAsStateWithLifecycle()
    var mine by remember { mutableStateOf(name) }
    LaunchedEffect(code) {
        try {
            inv = friends.peek(code, secret).also { if (it.mine) problem = t(R.string.friends_own) }
        } catch (e: Friends.Gone) {
            problem = t(R.string.friends_gone)
        } catch (e: Exception) {
            problem = t(R.string.friends_failed)
        }
    }
    NoveloSheet(onDismissRequest = onDone) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val i = inv
            AnimatedVisibility(i != null, enter = scaleIn(initialScale = 0.6f) + fadeIn(), exit = fadeOut()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(i?.name ?: "", i?.hue ?: 0, 72.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(i?.name ?: "", style = MaterialTheme.typography.headlineSmall, color = NoveloColors.Text, modifier = Modifier.testTag("invite-name"))
                    Text(t(R.string.friends_invited_you), style = MaterialTheme.typography.bodyMedium, color = NoveloColors.TextMuted)
                }
            }
            if (problem != null) {
                Spacer(Modifier.height(16.dp))
                Text(problem.orEmpty(), style = MaterialTheme.typography.titleMedium, color = NoveloColors.TextMuted, modifier = Modifier.testTag("invite-problem"))
            } else if (i != null) {
                if (name.isBlank()) {
                    Spacer(Modifier.height(18.dp))
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(NoveloColors.Surface).padding(horizontal = 16.dp, vertical = 14.dp)) {
                        if (mine.isEmpty()) Text(t(R.string.friends_your_name), style = MaterialTheme.typography.titleMedium, color = NoveloColors.TextFaint)
                        BasicTextField(
                            value = mine, onValueChange = { mine = it.take(40) }, singleLine = true,
                            textStyle = MaterialTheme.typography.titleMedium.copy(color = NoveloColors.Text),
                            cursorBrush = SolidColor(NoveloColors.Accent),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                            modifier = Modifier.fillMaxWidth().testTag("invite-my-name"),
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
                val ready = !busy && (name.isNotBlank() || mine.isNotBlank())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        t(R.string.friends_not_now), style = MaterialTheme.typography.titleMedium, color = NoveloColors.TextMuted,
                        modifier = Modifier.clip(CircleShape).clickable(onClick = onDone).padding(horizontal = 18.dp, vertical = 12.dp),
                    )
                    Text(
                        t(R.string.friends_accept), style = MaterialTheme.typography.titleMedium, color = NoveloColors.OnAccent,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(NoveloColors.Accent.copy(alpha = if (ready) 1f else 0.4f))
                            .clickable(enabled = ready) {
                                busy = true
                                scope.launch {
                                    try {
                                        if (name.isBlank()) friends.setName(mine)
                                        friends.accept(i)
                                        graph.social.now()
                                        onDone()
                                    } catch (e: Friends.Gone) {
                                        problem = t(R.string.friends_gone)
                                    } catch (e: Friends.Own) {
                                        problem = t(R.string.friends_own)
                                    } catch (e: Exception) {
                                        problem = t(R.string.friends_failed)
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                            .padding(horizontal = 26.dp, vertical = 12.dp)
                            .testTag("invite-accept"),
                    )
                }
            }
        }
    }
}

/**
 * "Compartilhar com amigos" (the item's ⋮): her friends, each one a touch to put in or take out, and
 * "Pronto". Shared already by her: who is in it is ticked; "Parar de compartilhar" ends it for everyone.
 * No friends yet: the way to invite someone.
 */
@Composable
fun ShareSheet(entryId: Long, onInvite: () -> Unit, onDismiss: () -> Unit) {
    val graph = NoveloApplication.graph
    val scope = rememberCoroutineScope()
    val list by graph.friends.list.collectAsStateWithLifecycle(initialValue = emptyList())
    val shared by graph.shares.shared.collectAsStateWithLifecycle()
    val info = shared[entryId]
    val now = remember(info) { info?.people?.mapNotNull { it.friend }?.toSet().orEmpty() }
    var chosen by remember(info) { mutableStateOf(now) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    NoveloSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text(t(R.string.share_with), style = MaterialTheme.typography.headlineSmall, color = NoveloColors.Text)
            Spacer(Modifier.height(12.dp))
            if (list.isEmpty()) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(NoveloColors.Surface).clickable(onClick = onInvite).padding(16.dp).testTag("share-invite"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(NoveloIcons.Link, null, tint = NoveloColors.Accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(t(R.string.share_invite_first), style = MaterialTheme.typography.titleMedium, color = NoveloColors.Text)
                }
                return@Column
            }
            list.forEach { f ->
                val on = f.id in chosen
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { chosen = if (on) chosen - f.id else chosen + f.id }
                        .padding(horizontal = 6.dp)
                        .semantics { contentDescription = f.name }
                        .testTag("share-${f.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(f.name, f.hue, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(f.name, style = MaterialTheme.typography.titleMedium, color = NoveloColors.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    CheckCircle(on, friendColor(f.hue), { chosen = if (on) chosen - f.id else chosen + f.id })
                }
            }
            problem?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = NoveloColors.TextMuted, modifier = Modifier.padding(top = 8.dp)) }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (info?.owner == true) {
                    Text(
                        t(R.string.share_stop), style = MaterialTheme.typography.labelLarge, color = NoveloColors.Danger,
                        modifier = Modifier.clip(CircleShape).clickable {
                            busy = true
                            scope.launch { runCatching { graph.shares.stop(entryId) }; busy = false; onDismiss() }
                        }.padding(horizontal = 10.dp, vertical = 10.dp).testTag("share-stop"),
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    t(R.string.share_done), style = MaterialTheme.typography.titleMedium, color = NoveloColors.OnAccent,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(NoveloColors.Accent.copy(alpha = if (busy) 0.5f else 1f))
                        .clickable(enabled = !busy) {
                            val add = (chosen - now).toList()
                            val remove = (now - chosen).toList()
                            if (add.isEmpty() && remove.isEmpty()) return@clickable onDismiss()
                            busy = true
                            scope.launch {
                                try {
                                    if (add.isNotEmpty()) graph.shares.share(entryId, add)
                                    remove.forEach { graph.shares.unshareWith(entryId, it) }
                                    graph.social.watch()
                                    onDismiss()
                                } catch (e: Exception) {
                                    problem = t(R.string.friends_failed)
                                } finally {
                                    busy = false
                                }
                            }
                        }
                        .padding(horizontal = 26.dp, vertical = 12.dp)
                        .testTag("share-done"),
                )
            }
        }
    }
}

/**
 * Who a shared item is with, at the top of its page: their marks overlapping a little; the ones on the
 * page now with a ring that breathes (and their name when only one).
 */
@Composable
fun PeopleBar(info: Shares.Info, here: List<com.villamediana.novelo.social.Live.Seen>, onClick: () -> Unit) {
    val present = here.map { it.name }.toSet()
    Row(
        Modifier.clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp).testTag("people-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val people = info.people.map { it.name to it.hue } + here.filter { s -> info.people.none { it.name == s.name } }.map { it.name to it.hue }
        people.take(4).forEachIndexed { i, (n, h) ->
            Avatar(n, h, 28.dp, here = n in present, modifier = Modifier.offset(x = (-8 * i).dp))
        }
        if (people.isEmpty()) Icon(NoveloIcons.Friends, t(R.string.shared), tint = NoveloColors.TextMuted, modifier = Modifier.size(22.dp))
        val one = here.singleOrNull()
        AnimatedVisibility(one != null, enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut()) {
            Text(
                (one?.name ?: "") + " · " + t(R.string.shared_here),
                style = MaterialTheme.typography.labelLarge,
                color = friendColor(one?.hue ?: 0),
                modifier = Modifier.offset(x = (-8 * (people.size.coerceAtMost(4) - 1)).dp).padding(start = 8.dp),
            )
        }
    }
}
