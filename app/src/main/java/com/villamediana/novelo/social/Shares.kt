package com.villamediana.novelo.social

import androidx.room.withTransaction
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.Kind
import com.villamediana.novelo.data.NoveloDatabase
import com.villamediana.novelo.data.Status
import com.villamediana.novelo.data.Step
import com.villamediana.novelo.mind.Steps
import com.villamediana.novelo.server.NoveloServer
import com.villamediana.novelo.server.ServerException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.concurrent.ConcurrentHashMap

/**
 * What is shared with friends (1.84): a note, a diary or a task in each one's library, written by all at
 * once. Each shared thing is a [SharedDoc] on every phone in it; this keeps the doc, the entry and the
 * server in step:
 *
 * - **Changes made here** — on the item's page (each letter, at once) or anywhere else (the model joining
 *   news, a tick in Hoje, the computer): anything that changes the entry becomes changes of the doc
 *   ([settle] compares the entry with what was last written into it, [Shared.base]) and goes up.
 * - **Changes from the others** come in ([pull]) and are written into the entry; a page open on it moves
 *   them in under the cursor without moving it ([Live]).
 * - What each one has of their own stays theirs: reminders, repeating, category, sensitive, the order in
 *   the lists. Shared are what it is, its title, text, steps, whether it is done, its due day and the points.
 *
 * The docs live on one thread ([docThread], the main one in the app): the page changes them as it is typed,
 * synchronously, and everything else goes there to touch them.
 */
class Shares(
    private val db: NoveloDatabase,
    private val friends: Friends,
    private val server: NoveloServer?,
    private val scope: CoroutineScope,
    private val docThread: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.social()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; classDiscriminator = "t" }
    private val opsJson = ListSerializer(Op.serializer())

    // On [docThread] only.
    private val docs = HashMap<String, SharedDoc>()
    private val outbox = HashMap<String, MutableList<Op>>()
    private val lives = HashMap<String, MutableList<Live>>()

    private val locks = ConcurrentHashMap<String, Mutex>()
    private fun lockOf(doc: String) = locks.getOrPut(doc) { Mutex() }
    private val keys = ConcurrentHashMap<String, ByteArray>()

    /** What is shared, by entry: who it is with (for the cards and the page). */
    data class Info(val doc: String, val owner: Boolean, val people: List<Person>, val count: Int)

    /** Someone in a shared thing (a friend; or one only the owner knows, without a name here). */
    data class Person(val friend: String?, val name: String, val hue: Int)

    private val _shared = MutableStateFlow<Map<Long, Info>>(emptyMap())
    val shared: StateFlow<Map<Long, Info>> = _shared

    val available: Boolean get() = server?.available == true

    private suspend fun <T> onDocs(block: () -> T): T = withContext(docThread) { block() }

    // ------------------------------------------------------------------ the doc of a row

    private fun keyOf(row: Shared): ByteArray = keys.getOrPut(row.doc) { Sealer.open(row.key) }

    /** The doc as this phone has it (made from its saved changes the first time). Doc thread. */
    private fun docOf(row: Shared): SharedDoc = docs.getOrPut(row.doc) {
        SharedDoc(row.site).apply {
            applyAll(runCatching { json.decodeFromString(opsJson, row.state) }.getOrDefault(emptyList()))
            outbox[row.doc] = runCatching { json.decodeFromString(opsJson, row.outbox) }.getOrDefault(emptyList()).toMutableList()
        }
    }

    // ------------------------------------------------------------------ what is written into the entry

    /** The shared part of an entry as last written into it, with the ids of its letters and steps. */
    @Serializable
    private data class Base(
        val kind: String,
        val title: String,
        val body: String,
        val titleIds: List<String>,
        val bodyIds: List<String>,
        val steps: List<Step>,
        val stepIds: List<String>,
        val status: String?,
        val due: Long?,
        val dueTime: Boolean,
        val summary: String,
    )

    private fun baseOf(doc: SharedDoc, kind: String): Base = Base(
        kind = kind,
        title = doc.text(TITLE),
        body = doc.text(BODY),
        titleIds = IdRuns.pack(doc.ids(TITLE)),
        bodyIds = IdRuns.pack(doc.ids(BODY)),
        steps = doc.steps(),
        stepIds = doc.stepIds().map { it.pack() },
        status = doc.field(STATUS).str(),
        due = (doc.field(DUE) as? JsonPrimitive)?.longOrNull,
        dueTime = (doc.field(DUE_TIME) as? JsonPrimitive)?.booleanOrNull ?: false,
        summary = doc.field(SUMMARY).str() ?: "",
    )

    private fun kotlinx.serialization.json.JsonElement.str(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    /** Changes for whatever the entry got from elsewhere since [base] was written into it. Doc thread. */
    private fun fromEntry(doc: SharedDoc, base: Base, e: Entry): List<Op> = buildList {
        if (e.title != base.title) addAll(doc.replaceFrom(TITLE, IdRuns.unpack(base.titleIds), base.title, e.title))
        if (e.body != base.body) addAll(doc.replaceFrom(BODY, IdRuns.unpack(base.bodyIds), base.body, e.body))
        val steps = Steps.read(e.steps)
        if (steps != base.steps) addAll(doc.stepsFrom(base.stepIds.map(Id::unpack), base.steps, steps))
        if (e.kind != base.kind) addAll(doc.set(KIND, JsonPrimitive(e.kind)))
        if (e.status != base.status) addAll(doc.set(STATUS, JsonPrimitive(e.status)))
        if (e.dueAt != base.due || (e.dueAt != null && e.dueHasTime != base.dueTime)) {
            addAll(doc.set(DUE, JsonPrimitive(e.dueAt)))
            addAll(doc.set(DUE_TIME, JsonPrimitive(e.dueHasTime)))
        }
        if (e.summary != base.summary) addAll(doc.set(SUMMARY, JsonPrimitive(e.summary)))
    }

    /** The entry with the doc's shared part (the rest of it stays as it is). */
    private fun intoEntry(doc: SharedDoc, e: Entry): Entry {
        val status = if (doc.has(STATUS)) doc.field(STATUS).str() else e.status
        val wasDone = e.statusEnum == Status.DONE
        val done = Status.of(status) == Status.DONE
        val out = e.copy(
            kind = doc.field(KIND).str()?.takeIf { Kind.of(it) != null } ?: e.kind,
            title = doc.text(TITLE),
            body = doc.text(BODY),
            steps = Steps.write(doc.steps()),
            status = status,
            dueAt = if (doc.has(DUE)) (doc.field(DUE) as? JsonPrimitive)?.longOrNull else e.dueAt,
            dueHasTime = if (doc.has(DUE_TIME)) (doc.field(DUE_TIME) as? JsonPrimitive)?.booleanOrNull ?: false else e.dueHasTime,
            summary = doc.field(SUMMARY).str() ?: e.summary,
            doneAt = when {
                done && !wasDone -> e.doneAt ?: now()
                !done -> null
                else -> e.doneAt
            },
        )
        return if (out == e) e else out.copy(updatedAt = now())
    }

    /** The whole of an entry as changes (what it is when it starts being shared). Doc thread. */
    private fun initial(doc: SharedDoc, e: Entry): List<Op> = buildList {
        addAll(doc.set(KIND, JsonPrimitive(e.kind)))
        addAll(doc.edit(TITLE, e.title))
        addAll(doc.edit(BODY, e.body))
        addAll(doc.setSteps(Steps.read(e.steps)))
        addAll(doc.set(STATUS, JsonPrimitive(e.status)))
        addAll(doc.set(DUE, JsonPrimitive(e.dueAt)))
        addAll(doc.set(DUE_TIME, JsonPrimitive(e.dueHasTime)))
        if (e.summary.isNotBlank()) addAll(doc.set(SUMMARY, JsonPrimitive(e.summary)))
    }

    /**
     * The entry and the doc in step: what the entry got from elsewhere becomes changes (they go up), and
     * the doc's shared part is written into the entry. An entry gone (deleted here) ends its sharing.
     */
    suspend fun settle(docId: String) = lockOf(docId).withLock { settleLocked(docId) }

    private suspend fun settleLocked(docId: String) {
        val row = dao.sharedDoc(docId) ?: return
        var gone = false
        db.withTransaction {
            val e = db.entries().get(row.entryId)
            if (e == null) {
                gone = true
                return@withTransaction
            }
            val (merged, base, state, out) = onDocs {
                val doc = docOf(row)
                val b = runCatching { json.decodeFromString(Base.serializer(), row.base) }.getOrNull()
                if (b != null) {
                    val ops = fromEntry(doc, b, e)
                    if (ops.isNotEmpty()) outbox.getOrPut(row.doc) { mutableListOf() } += ops
                }
                val m = intoEntry(doc, e)
                Quad(m, json.encodeToString(Base.serializer(), baseOf(doc, m.kind)), json.encodeToString(opsJson, doc.whole()), json.encodeToString(opsJson, outbox[row.doc].orEmpty()))
            }
            if (merged != e) db.entries().update(merged)
            dao.putShared(row.copy(base = base, state = state, outbox = out))
        }
        if (gone) forget(row)
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    // ------------------------------------------------------------------ the server

    private fun s(): NoveloServer = server?.takeIf { it.available } ?: throw ServerException(0, "not_configured", "no server")

    private suspend fun call(method: String, path: String, body: kotlinx.serialization.json.JsonObject? = null, query: String = "") =
        s().parse(s().call(method, path, query, body?.toString()?.toByteArray()))

    /** The changes made here go up (sealed, in pieces the server takes). */
    suspend fun push(docId: String) = lockOf(docId).withLock { pushLocked(docId) }

    private suspend fun pushLocked(docId: String) {
        val row = dao.sharedDoc(docId) ?: return
        val pending = onDocs { docOf(row); outbox[row.doc].orEmpty().toList() }
        if (pending.isEmpty()) return
        val key = keyOf(row)
        val pieces = ArrayList<String>()
        var piece = ArrayList<Op>()
        var size = 0
        fun close() {
            if (piece.isEmpty()) return
            pieces += FriendCrypto.seal(key, row.doc, "op", json.encodeToString(opsJson, piece).toByteArray())
            piece = ArrayList()
            size = 0
        }
        for (op in pending) {
            val n = json.encodeToString(Op.serializer(), op).length
            if (size + n > PIECE && piece.isNotEmpty()) close()
            piece += op
            size += n
        }
        close()
        for (chunk in pieces.chunked(100)) {
            call("POST", "/v1/docs/${row.doc}/ops", buildJsonObject { putJsonArray("ops") { chunk.forEach { add(JsonPrimitive(it)) } } })
        }
        val left = onDocs {
            val list = outbox[row.doc] ?: return@onDocs emptyList<Op>()
            // What was made while it went stays for the next time.
            repeat(pending.size.coerceAtMost(list.size)) { list.removeAt(0) }
            list.toList()
        }
        dao.putShared((dao.sharedDoc(docId) ?: return).copy(outbox = json.encodeToString(opsJson, left)))
    }

    /**
     * The others' changes come in (and where they are, with [hv]): applied to the doc and written into
     * the entry. With [wait], waits on the server for news. Returns the presence version seen.
     */
    suspend fun pull(docId: String, wait: Int = 0, hv: Long = -1): Long {
        val row0 = dao.sharedDoc(docId) ?: return hv
        val r = try {
            call("GET", "/v1/docs/$docId/ops", query = "?since=${row0.seq}" + (if (wait > 0) "&wait=$wait" else "") + (if (hv >= 0) "&hv=$hv" else ""))
        } catch (e: ServerException) {
            // No longer in it (ended by the owner, or the friendship): it stays here as hers, no longer shared.
            if (e.status == 404) forget(row0, server = false)
            throw e
        }
        lockOf(docId).withLock {
            val row = dao.sharedDoc(docId) ?: return@withLock
            val key = keyOf(row)
            val incoming = ArrayList<Op>()
            (r["snap"] as? kotlinx.serialization.json.JsonObject)?.get("d")?.jsonPrimitive?.contentOrNull?.let { d ->
                runCatching { incoming += json.decodeFromString(opsJson, String(FriendCrypto.open(key, row.doc, "op", d))) }
            }
            var seq = row.seq
            r["ops"]?.jsonArray?.forEach { o ->
                val it = o.jsonObject
                seq = maxOf(seq, it["s"]?.jsonPrimitive?.longOrNull ?: seq)
                // One that doesn't open (not sealed by someone in it) is left out.
                runCatching { incoming += json.decodeFromString(opsJson, String(FriendCrypto.open(key, row.doc, "op", it["d"]!!.jsonPrimitive.content))) }
            }
            val people = r["here"]?.jsonArray?.mapNotNull { h ->
                val o = h.jsonObject
                runCatching { Presence.read(o["m"]!!.jsonPrimitive.content, String(FriendCrypto.open(key, row.doc, "here", o["d"]!!.jsonPrimitive.content))) }.getOrNull()
            }
            onDocs {
                val doc = docOf(row)
                val open = lives[row.doc].orEmpty()
                open.forEach { it.beforeRemote() }
                doc.applyAll(incoming)
                open.forEach { it.afterRemote() }
                if (people != null) open.forEach { it.seePeople(people, now()) }
            }
            if (seq != row.seq) dao.putShared(row.copy(seq = seq))
            if (incoming.isNotEmpty()) settleLocked(docId)
            // A long log: a picture of the whole shortens it (the owner makes it).
            if (row.owner && seq / SNAP_EVERY > row.seq / SNAP_EVERY) runCatching { snapshot(row.copy(seq = seq)) }
        }
        return r["hv"]?.jsonPrimitive?.longOrNull ?: hv
    }

    private suspend fun snapshot(row: Shared) {
        val whole = onDocs { docOf(row).whole() }
        val d = FriendCrypto.seal(keyOf(row), row.doc, "op", json.encodeToString(opsJson, whole).toByteArray())
        call("POST", "/v1/docs/${row.doc}/snapshot", buildJsonObject { put("upTo", row.seq); put("d", d) })
    }

    /**
     * Everything in step with the server: friends, the docs she is in (new ones come in as entries, the
     * ones she is no longer in stay as hers), their news, and what was made here goes up.
     */
    suspend fun sync() {
        if (!available) return
        runCatching { friends.refresh() }
        val r = call("GET", "/v1/docs")
        val there = r["docs"]!!.jsonArray.map { it.jsonObject }
        val here = dao.shared().associateBy { it.doc }
        for (o in there) {
            val id = o["id"]!!.jsonPrimitive.content
            val head = o["head"]?.jsonPrimitive?.longOrNull ?: 0
            val row = here[id]
            if (row == null) {
                runCatching { join(o) }
                continue
            }
            val owner = o["owner"]?.jsonPrimitive?.booleanOrNull == true
            val fr = o["friends"]?.jsonArray?.map { it.jsonPrimitive.content }
            val count = o["count"]?.jsonPrimitive?.longOrNull?.toInt() ?: row.count
            val me = o["me"]?.jsonPrimitive?.contentOrNull ?: row.me
            val friendsJson = fr?.let { json.encodeToString(ListSerializer(String.serializer()), it) } ?: row.friends
            if (owner != row.owner || count != row.count || me != row.me || friendsJson != row.friends) {
                dao.putShared(row.copy(owner = owner, count = count, me = me, friends = friendsJson))
            }
            settle(id)
            runCatching { push(id) }
            if (head > row.seq) runCatching { pull(id) }
        }
        // No longer in these (ended, left elsewhere, the friendship over): they stay as hers.
        val ids = there.map { it["id"]!!.jsonPrimitive.content }.toSet()
        here.values.filter { it.doc !in ids }.forEach { forget(it, server = false) }
        publish()
    }

    /** A doc she was put in: its key (from the friend who shared it), its changes, and an entry for it. */
    private suspend fun join(o: kotlinx.serialization.json.JsonObject) {
        val id = o["id"]!!.jsonPrimitive.content
        val via = o["via"]?.jsonPrimitive?.contentOrNull ?: return
        val wrapped = o["key"]?.jsonPrimitive?.contentOrNull ?: return
        val friend = friends.friend(via) ?: return
        val key = FriendCrypto.unwrapDocKey(friends.pairKey(friend), id, wrapped)
        val now = now()
        val entryId = db.entries().insert(Entry(kind = Kind.NOTE.key, title = "", createdAt = now, updatedAt = now))
        dao.putShared(
            Shared(
                doc = id, entryId = entryId, owner = false, via = via, key = Sealer.seal(key), site = FriendCrypto.newSite(),
                count = o["count"]?.jsonPrimitive?.longOrNull?.toInt() ?: 2, me = o["me"]?.jsonPrimitive?.contentOrNull ?: "",
            ),
        )
        try {
            pull(id)
            settle(id)
        } catch (e: Exception) {
            // Nothing came: no empty entry left behind (it comes again on the next look).
            val e2 = db.entries().get(entryId)
            if (e2 != null && e2.title.isBlank() && e2.body.isBlank()) {
                db.entries().delete(entryId)
                dao.dropShared(id)
                onDocs { docs.remove(id); outbox.remove(id) }
            }
            throw e
        }
    }

    // ------------------------------------------------------------------ sharing, from here

    /**
     * Shares entry [entryId] with [friendIds] (already shared: they are added). The others get it at once
     * (as long as they are online, or the next time they look).
     */
    suspend fun share(entryId: Long, friendIds: List<String>) {
        if (friendIds.isEmpty()) return
        val existing = dao.sharedOf(entryId)
        if (existing != null) {
            if (!existing.owner) return
            val key = keyOf(existing)
            call("PUT", "/v1/docs/${existing.doc}/members", buildJsonObject {
                putJsonArray("add") {
                    friendIds.forEach { fid ->
                        val f = friends.friend(fid) ?: return@forEach
                        add(buildJsonObject { put("friend", fid); put("key", FriendCrypto.wrapDocKey(friends.pairKey(f), existing.doc, key)) })
                    }
                }
            })
            sync()
            return
        }
        val e = db.entries().get(entryId) ?: return
        val id = FriendCrypto.newDocId()
        val key = FriendCrypto.newDocKey()
        val site = FriendCrypto.newSite()
        val members = friendIds.mapNotNull { fid -> friends.friend(fid)?.let { fid to FriendCrypto.wrapDocKey(friends.pairKey(it), id, key) } }
        if (members.isEmpty()) return
        val r = call("POST", "/v1/docs", buildJsonObject {
            put("id", id)
            putJsonArray("members") { members.forEach { (fid, k) -> add(buildJsonObject { put("friend", fid); put("key", k) }) } }
        })
        lockOf(id).withLock {
            val (state, out, base) = onDocs {
                val doc = SharedDoc(site)
                val ops = initial(doc, e)
                docs[id] = doc
                outbox[id] = ops.toMutableList()
                Triple(json.encodeToString(opsJson, doc.whole()), json.encodeToString(opsJson, ops), json.encodeToString(Base.serializer(), baseOf(doc, e.kind)))
            }
            keys[id] = key
            dao.putShared(
                Shared(
                    doc = id, entryId = entryId, owner = true, key = Sealer.seal(key), site = site, state = state, outbox = out, base = base,
                    friends = json.encodeToString(ListSerializer(String.serializer()), members.map { it.first }),
                    count = members.size + 1, me = r["me"]?.jsonPrimitive?.contentOrNull ?: "",
                ),
            )
            pushLocked(id)
        }
        publish()
    }

    /** The owner takes [friendId] out of it. */
    suspend fun unshareWith(entryId: Long, friendId: String) {
        val row = dao.sharedOf(entryId)?.takeIf { it.owner } ?: return
        call("PUT", "/v1/docs/${row.doc}/members", buildJsonObject { putJsonArray("remove") { add(JsonPrimitive(friendId)) } })
        sync()
    }

    /** No longer shared (the owner ends it for everyone; anyone else leaves). The entry stays, hers. */
    suspend fun stop(entryId: Long) {
        val row = dao.sharedOf(entryId) ?: return
        forget(row)
    }

    private suspend fun forget(row: Shared, server: Boolean = true) {
        if (server) runCatching { call("DELETE", "/v1/docs/${row.doc}") }
        dao.dropShared(row.doc)
        keys.remove(row.doc)
        onDocs {
            docs.remove(row.doc)
            outbox.remove(row.doc)
            lives[row.doc]?.forEach { it.ended() }
        }
        publish()
    }

    /** Friendships ended: the docs that came by them are gone from the server already; here they stay as hers. */
    suspend fun friendsGone(ids: Set<String>) {
        if (ids.isEmpty()) return
        runCatching { sync() }
    }

    /** Who each shared entry is with, for the cards and the page. */
    suspend fun publish() {
        val rows = dao.shared()
        val all = dao.friends().associateBy { it.id }
        _shared.value = rows.associate { r ->
            val ids: List<String> = if (r.owner) runCatching { json.decodeFromString(ListSerializer(String.serializer()), r.friends) }.getOrDefault(emptyList()) else listOfNotNull(r.via)
            r.entryId to Info(r.doc, r.owner, ids.mapNotNull { all[it] }.map { Person(it.id, it.name, it.hue) }, r.count)
        }
    }

    suspend fun rowOf(entryId: Long): Shared? = dao.sharedOf(entryId)

    // ------------------------------------------------------------------ the page open on one

    /**
     * The page open on shared entry: its title and text as the doc has them, changed letter by letter as
     * she types (synchronously, on the doc thread), the others' changes moved in under her cursor, and
     * where each one is.
     */
    suspend fun open(entryId: Long, me: () -> Pair<String, Int>): Live? {
        val row = dao.sharedOf(entryId) ?: return null
        return onDocs {
            val doc = docOf(row)
            Live(this, row, doc, me).also { lives.getOrPut(row.doc) { mutableListOf() } += it }
        }
    }

    /** The page open on [doc] (tests look at it). Doc thread. */
    internal fun liveOf(doc: String): Live? = lives[doc]?.lastOrNull()

    /** A doc as changes (for tests and the first state of a row). */
    internal fun stateOf(doc: SharedDoc): String = json.encodeToString(opsJson, doc.whole())

    internal fun close(live: Live) {
        lives[live.row.doc]?.remove(live)
    }

    /** A letter typed on the page: the doc's changes, waiting to go up. Doc thread. */
    internal fun typed(doc: String, ops: List<Op>) {
        if (ops.isNotEmpty()) outbox.getOrPut(doc) { mutableListOf() } += ops
    }

    /** Where she is on the page, sealed for the others in it (null: she left). */
    internal suspend fun here(row: Shared, p: Presence?) {
        val d = p?.let { FriendCrypto.seal(keyOf(row), row.doc, "here", it.write().toByteArray()) }
        call("PUT", "/v1/docs/${row.doc}/here", buildJsonObject { if (d == null) put("d", JsonNull) else put("d", d) })
    }

    companion object {
        const val TITLE = "title"
        const val BODY = "body"
        const val KIND = "kind"
        const val STATUS = "status"
        const val DUE = "due"
        const val DUE_TIME = "dueTime"
        const val SUMMARY = "summary"

        /** Changes put together in one sealed piece, at most (the server takes 64 KB each). */
        private const val PIECE = 40_000

        /** Every so many changes, the owner leaves a picture of the whole. */
        private const val SNAP_EVERY = 2_000L
    }
}

/** Where someone is on a shared page: their name and color, the field and the cursor (as letters' ids). */
data class Presence(val tag: String, val name: String, val hue: Int, val field: String?, val start: Id?, val end: Id?, val typing: Boolean = false) {
    fun write(): String = buildJsonObject {
        put("n", name)
        put("h", hue)
        field?.let { put("f", it) }
        start?.let { put("a", it.pack()) }
        end?.let { put("b", it.pack()) }
        if (typing) put("t", true)
    }.toString()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun read(tag: String, text: String): Presence {
            val o = json.parseToJsonElement(text).jsonObject
            return Presence(
                tag = tag,
                name = o["n"]?.jsonPrimitive?.contentOrNull?.take(40) ?: "?",
                hue = o["h"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()?.mod(360) ?: 0,
                field = o["f"]?.jsonPrimitive?.contentOrNull,
                start = o["a"]?.jsonPrimitive?.contentOrNull?.let { runCatching { Id.unpack(it) }.getOrNull() },
                end = o["b"]?.jsonPrimitive?.contentOrNull?.let { runCatching { Id.unpack(it) }.getOrNull() },
                typing = o["t"]?.jsonPrimitive?.booleanOrNull == true,
            )
        }
    }
}

/** Ids written as runs ("12.ab3f:5" = 12..16 of ab3f): what was written into an entry, compact. */
internal object IdRuns {
    fun pack(ids: List<Id>): List<String> = buildList {
        var i = 0
        while (i < ids.size) {
            val s = ids[i]
            var j = i + 1
            while (j < ids.size && ids[j].site == s.site && ids[j].counter == s.counter + (j - i)) j++
            add(if (j - i == 1) s.pack() else "${s.pack()}:${j - i}")
            i = j
        }
    }

    fun unpack(runs: List<String>): List<Id> = buildList {
        runs.forEach { r ->
            val colon = r.lastIndexOf(':')
            if (colon < 0) add(Id.unpack(r)) else {
                val s = Id.unpack(r.substring(0, colon))
                repeat(r.substring(colon + 1).toInt()) { add(Id(s.counter + it, s.site)) }
            }
        }
    }
}
