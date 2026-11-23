package com.villamediana.novelo.social

import android.content.SharedPreferences
import android.net.Uri
import com.villamediana.novelo.server.NoveloServer
import com.villamediana.novelo.server.ServerException
import com.villamediana.novelo.sync.SyncCrypto.Companion.b64u
import com.villamediana.novelo.sync.SyncCrypto.Companion.unb64u
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/**
 * Friends (1.84, Miguel: "um link de amizade que é copiado, a outra pessoa abre e viram amigos; cada um
 * pode encerrar quando quiser"). No search, no list of people: a link goes by whatever she uses to talk
 * (it carries a secret only the two see), the other one opens it in the Novelo and accepts. Names and
 * keys go sealed (see [FriendCrypto]): the server knows only that two phones are friends.
 */
class Friends(
    private val dao: SocialDao,
    private val server: NoveloServer?,
    private val prefs: SharedPreferences,
    /** Where links point ("https://novelo…"): the app opens them (App Link), the site says to get the app. */
    private val linkBase: String,
    /** This phone's color (its accent's hue), in its card. */
    private val hue: () -> Int,
    private val now: () -> Long = System::currentTimeMillis,
) {
    val list: Flow<List<Friend>> = dao.observeFriends()
    val invites: Flow<List<FriendInvite>> = dao.observeInvites()

    private val _name = MutableStateFlow(prefs.getString(NAME, "") ?: "")

    /** How friends see this phone (empty: not said yet — asked the first time). */
    val name: StateFlow<String> = _name

    val available: Boolean get() = server?.available == true

    private val lock = Mutex()
    private val pairs = ConcurrentHashMap<String, ByteArray>()

    /** Something happened that the others should know (a friend came or went). */
    var onChanged: suspend (gone: Set<String>) -> Unit = {}

    class Gone : Exception("convite não existe mais")
    class Own : Exception("é o seu próprio convite")
    class Forged : Exception("o cartão não bate com a chave")

    /** An invite opened from its link: who sent it. */
    data class Invitation(val code: String, val secret: ByteArray, val name: String, val hue: Int, val pub: String, val mine: Boolean)

    // ------------------------------------------------------------------ this phone

    /** This phone's key pair for friends (made the first time; the private one sealed by the keystore). */
    private fun pair(): FriendCrypto.Pair {
        val pub = prefs.getString(PUB, null)
        val sealed = prefs.getString(PRIV, null)
        if (pub != null && sealed != null) return FriendCrypto.Pair(pub, Sealer.open(sealed))
        val p = FriendCrypto.newPair()
        prefs.edit().putString(PUB, p.pub).putString(PRIV, Sealer.seal(p.private)).apply()
        return p
    }

    private fun card(): FriendCrypto.Card = FriendCrypto.Card(name.value.ifBlank { "?" }, pair().pub, hue())

    /** A new name: kept, and told to every friend (sealed with what each one shares with this phone). */
    suspend fun setName(name: String) {
        val clean = name.replace(Regex("[\\p{Cntrl}\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069]"), "").trim().take(40)
        if (clean == _name.value) return
        prefs.edit().putString(NAME, clean).apply()
        _name.value = clean
        tellCards()
    }

    /** This phone's card again to every friend (a new name or color). */
    suspend fun tellCards() {
        val s = server ?: return
        for (f in dao.friends()) runCatching {
            val card = FriendCrypto.sealCard(pairKey(f), card())
            s.parse(s.call("PUT", "/v1/friends/${f.id}/card", body = buildJsonObject { put("card", card) }.toString().toByteArray()))
        }
    }

    // ------------------------------------------------------------------ invites

    /** A new invite: its link (to send to whoever she wants as a friend). */
    suspend fun invite(): String {
        val s = server ?: throw ServerException(0, "not_configured", "no server")
        val secret = FriendCrypto.newSecret()
        val p = pair()
        val r = s.parse(s.call("POST", "/v1/friends/invite", body = buildJsonObject {
            put("pub", p.pub)
            put("card", FriendCrypto.sealInviteCard(secret, card()))
        }.toString().toByteArray()))
        val code = r["code"]!!.jsonPrimitive.content
        dao.putInvite(FriendInvite(code, Sealer.seal(secret), now()))
        return link(code, secret)
    }

    fun link(code: String, secret: ByteArray): String = linkBase.trimEnd('/') + LINK_PATH + "#" + code + "." + b64u(secret)

    /** An invite she made, taken back (the link stops working). */
    suspend fun cancel(code: String) {
        dao.dropInvite(code)
        val s = server ?: return
        runCatching { s.parse(s.call("DELETE", "/v1/friends/invite/$code")) }
    }

    /** Who sent the invite of a link (its card opened with the link's secret, checked against its key). */
    suspend fun peek(code: String, secret: ByteArray): Invitation {
        val s = server ?: throw ServerException(0, "not_configured", "no server")
        val r = try {
            s.parse(s.call("GET", "/v1/friends/invite/$code"))
        } catch (e: ServerException) {
            if (e.status == 404) throw Gone()
            throw e
        }
        val pub = r["pub"]!!.jsonPrimitive.content
        val card = runCatching { FriendCrypto.openInviteCard(secret, r["card"]!!.jsonPrimitive.content) }.getOrNull() ?: throw Forged()
        if (card.pub != pub) throw Forged()
        return Invitation(code, secret, card.name, card.hue, pub, r["mine"]?.jsonPrimitive?.booleanOrNull == true)
    }

    /** Accepts [inv]: friends from now on. */
    suspend fun accept(inv: Invitation): Friend = lock.withLock {
        if (inv.mine) throw Own()
        val s = server ?: throw ServerException(0, "not_configured", "no server")
        val r = try {
            s.parse(s.call("POST", "/v1/friends/invite/${inv.code}/accept", body = buildJsonObject {
                put("pub", pair().pub)
                put("card", FriendCrypto.sealInviteCard(inv.secret, card()))
            }.toString().toByteArray()))
        } catch (e: ServerException) {
            when {
                e.status == 404 -> throw Gone()
                e.code == "own_invite" -> throw Own()
                else -> throw e
            }
        }
        val o = r["friend"]!!.jsonObject
        val id = o["id"]!!.jsonPrimitive.content
        // Friends already (another link between the two): that friendship, as it is.
        dao.friend(id)?.let { return@withLock it }
        val f = Friend(
            id = id,
            name = inv.name,
            pub = o["pub"]!!.jsonPrimitive.content,
            secret = Sealer.seal(inv.secret),
            invite = inv.code,
            inviter = false,
            since = o["since"]?.jsonPrimitive?.longOrNull ?: now(),
            hue = inv.hue,
            card = o["card"]?.jsonPrimitive?.contentOrNull ?: "",
        )
        check(f.pub == inv.pub) { "chave diferente da do convite" }
        dao.putFriend(f)
        f
    }

    // ------------------------------------------------------------------ friends

    /** The key this phone and [f] share. */
    fun pairKey(f: Friend): ByteArray = pairs.getOrPut(f.id) { FriendCrypto.pairKey(pair().private, f.pub, Sealer.open(f.secret), f.invite) }

    suspend fun friend(id: String): Friend? = dao.friend(id)

    /**
     * Brings the list in step with the server: new friends (the ones who accepted her invites), new
     * names, the ones who ended it (gone here too). Returns whether anything changed.
     */
    suspend fun refresh(): Boolean = lock.withLock {
        val s = server ?: return@withLock false
        val r: JsonObject = s.parse(s.call("GET", "/v1/friends"))
        val there = r["friends"]!!.jsonArray.map { it.jsonObject }
        val open = r["invites"]?.jsonArray?.mapNotNull { it.jsonObject["code"]?.jsonPrimitive?.contentOrNull }?.toSet() ?: emptySet()
        val here = dao.friends().associateBy { it.id }
        var changed = false
        for (o in there) {
            val id = o["id"]!!.jsonPrimitive.content
            val pub = o["pub"]!!.jsonPrimitive.content
            val card = o["card"]!!.jsonPrimitive.content
            val known = here[id]
            if (known != null) {
                if (known.card != card) {
                    val c = runCatching { FriendCrypto.openCard(pairKey(known), Sealer.open(known.secret), card) }.getOrNull()
                    if (c != null && c.pub == known.pub) {
                        dao.putFriend(known.copy(name = c.name, hue = c.hue, card = card))
                        changed = true
                    }
                }
                continue
            }
            // Someone accepted one of her invites: the invite's secret opens their card.
            val code = o["invite"]?.jsonPrimitive?.contentOrNull ?: continue
            if (o["inviter"]?.jsonPrimitive?.booleanOrNull != true) continue
            val inv = dao.invite(code) ?: continue
            val secret = Sealer.open(inv.secret)
            val c = runCatching { FriendCrypto.openInviteCard(secret, card) }.getOrNull() ?: continue
            if (c.pub != pub) continue
            dao.putFriend(Friend(id, c.name, pub, inv.secret, code, inviter = true, since = o["since"]?.jsonPrimitive?.longOrNull ?: now(), hue = c.hue, card = card))
            dao.dropInvite(code)
            changed = true
        }
        // Invites no longer open (accepted, taken back or expired).
        for (i in dao.invites()) if (i.code !in open && there.none { it["invite"]?.jsonPrimitive?.contentOrNull == i.code }) dao.dropInvite(i.code)
        // The ones who ended it (or whose end she did elsewhere): gone here too.
        val ids = there.map { it["id"]!!.jsonPrimitive.content }.toSet()
        val gone = here.keys - ids
        gone.forEach { dao.dropFriend(it); pairs.remove(it) }
        if (gone.isNotEmpty()) changed = true
        if (changed) onChanged(gone)
        changed
    }

    /** Ends the friendship with [id] (for both): what they shared through it is no longer shared. */
    suspend fun unfriend(id: String) {
        val s = server ?: return
        s.parse(s.call("DELETE", "/v1/friends/$id"))
        dao.dropFriend(id)
        pairs.remove(id)
        onChanged(setOf(id))
    }

    companion object {
        private const val NAME = "name"
        private const val PUB = "pub"
        private const val PRIV = "priv"
        const val LINK_PATH = "/web/amigo"

        /** The code and the secret of a friend link (null: not one). */
        fun parse(link: String): Pair<String, ByteArray>? {
            val uri = runCatching { Uri.parse(link.trim()) }.getOrNull() ?: return null
            if (uri.path?.trimEnd('/') != LINK_PATH) return null
            val frag = uri.fragment ?: return null
            val dot = frag.indexOf('.')
            if (dot <= 0) return null
            val code = frag.substring(0, dot)
            if (!Regex("^[A-Za-z0-9_-]{22}$").matches(code)) return null
            val secret = runCatching { unb64u(frag.substring(dot + 1)) }.getOrNull()?.takeIf { it.size == 16 } ?: return null
            return code to secret
        }
    }
}
