package com.villamediana.novelo.social

import com.villamediana.novelo.data.Step
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/**
 * Something shared, as every phone in it holds it (1.84): written by all at once, the same in the end
 * whatever order the changes come in — no server in the middle deciding (the server can't read it).
 *
 * - The texts (title, body) are sequences of letters, each with an id that never changes (a Lamport
 *   number and the phone's own site): a letter goes "after" another by its id, and two put after the same
 *   one at the same time are ordered by their ids, the same on every phone (RGA). Deleted letters stay as
 *   marks, so a change that comes late still finds where it goes; a cursor is "after this letter", and
 *   stays there as the others write.
 * - The steps are a sequence the same way (one id per step), each step's text and tick the last one written.
 * - The rest (status, the due day, the points, what it is) is the last written, by the same order of ids.
 *
 * One change ([Op]) is idempotent: applied twice, nothing more happens. A change whose place hasn't
 * arrived yet waits ([waiting]) and goes in when it does.
 */
class SharedDoc(val site: String) {
    /** The latest number seen or made here: every new id is bigger than all ids seen. */
    var clock: Long = 0
        private set

    private val texts = HashMap<String, Seq>()
    private val steps = Steps()
    private val fields = HashMap<String, Lww>()
    private val waiting = ArrayList<Op>()

    fun text(field: String): String = texts[field]?.visible() ?: ""

    /** The steps as they are now. */
    fun steps(): List<Step> = steps.visible().map { Step(it.text.value, it.done.value) }

    fun stepIds(): List<Id> = steps.visible().map { it.id }

    /** The ids of the letters of [field] as they are now. */
    fun ids(field: String): List<Id> = texts[field]?.visibleIds() ?: emptyList()

    fun field(key: String): JsonElement = fields[key]?.value ?: JsonNull

    fun has(key: String): Boolean = fields.containsKey(key)

    // ------------------------------------------------------------------ changes made here

    /**
     * The text of [field] becomes [now] (from what it is): the letters that went out and the ones that came
     * in, as one change in the middle (what typing does). Empty when nothing changed.
     */
    fun edit(field: String, now: String): List<Op> {
        val seq = texts.getOrPut(field) { Seq() }
        val was = seq.visible()
        if (was == now) return emptyList()
        var p = 0
        val max = minOf(was.length, now.length)
        while (p < max && was[p] == now[p]) p++
        var q = 0
        while (q < max - p && was[was.length - 1 - q] == now[now.length - 1 - q]) q++
        return replace(field, p, was.length - q, now.substring(p, now.length - q))
    }

    /** Letters [from] until [to] (visible positions) of [field] become [text]. */
    fun replace(field: String, from: Int, to: Int, text: String): List<Op> {
        val seq = texts.getOrPut(field) { Seq() }
        val ids = seq.visibleIds()
        val out = ArrayList<Op>(2)
        if (to > from) out += Op.Del(field, ids.subList(from, to).map { it.pack() })
        if (text.isNotEmpty()) {
            val start = Id(clock + 1, site)
            clock += text.length
            out += Op.Ins(field, (if (from == 0) null else ids[from - 1])?.pack(), start.pack(), text)
        }
        out.forEach { apply(it) }
        return out
    }

    /**
     * The text of [field] was [baseText] (letters [baseIds]) somewhere else, which made it [now]: that
     * change, onto the doc as it is (whatever came in meanwhile stays).
     */
    fun replaceFrom(field: String, baseIds: List<Id>, baseText: String, now: String): List<Op> {
        if (baseIds.size != baseText.length) return edit(field, now)
        var p = 0
        val max = minOf(baseText.length, now.length)
        while (p < max && baseText[p] == now[p]) p++
        var q = 0
        while (q < max - p && baseText[baseText.length - 1 - q] == now[now.length - 1 - q]) q++
        val out = ArrayList<Op>(2)
        val gone = baseIds.subList(p, baseIds.size - q)
        if (gone.isNotEmpty()) out += Op.Del(field, gone.map { it.pack() })
        val text = now.substring(p, now.length - q)
        if (text.isNotEmpty()) {
            val start = Id(clock + 1, site)
            clock += text.length
            out += Op.Ins(field, (if (p == 0) null else baseIds[p - 1])?.pack(), start.pack(), text)
        }
        out.forEach { apply(it) }
        return out
    }

    /** The steps were [base] (ids [baseIds]) somewhere else, which made them [now]: that change, onto the doc as it is. */
    fun stepsFrom(baseIds: List<Id>, base: List<Step>, now: List<Step>): List<Op> {
        if (baseIds.size != base.size) return setSteps(now)
        val out = ArrayList<Op>()
        var p = 0
        val max = minOf(base.size, now.size)
        while (p < max && base[p] == now[p]) p++
        var q = 0
        while (q < max - p && base[base.size - 1 - q] == now[now.size - 1 - q]) q++
        val gone = base.indices.toList().subList(p, base.size - q)
        val came = now.subList(p, now.size - q)
        if (gone.size == came.size) {
            gone.zip(came).forEach { (k, n) ->
                if (base[k].text != n.text) out += Op.StepSet(baseIds[k].pack(), text = n.text, ts = next().pack())
                if (base[k].done != n.done) out += Op.StepSet(baseIds[k].pack(), done = n.done, ts = next().pack())
            }
        } else {
            gone.forEach { out += Op.StepDel(baseIds[it].pack()) }
            var after = if (p == 0) null else baseIds[p - 1]
            came.forEach { n ->
                val id = next()
                out += Op.StepIns(after?.pack(), id.pack(), n.text, n.done)
                after = id
            }
        }
        out.forEach { apply(it) }
        return out
    }

    /** [field] is set to [value] (the last one written wins). */
    fun set(key: String, value: JsonElement): List<Op> {
        if (fields[key]?.value == value) return emptyList()
        val op = Op.Set(key, value, next().pack())
        apply(op)
        return listOf(op)
    }

    /** The steps become [now] (each step's text and tick; the ones that went out and the new ones). */
    fun setSteps(now: List<Step>): List<Op> {
        val was = steps.visible()
        if (was.map { Step(it.text.value, it.done.value) } == now) return emptyList()
        val out = ArrayList<Op>()
        var p = 0
        val max = minOf(was.size, now.size)
        while (p < max && was[p].text.value == now[p].text && was[p].done.value == now[p].done) p++
        var q = 0
        while (q < max - p && was[was.size - 1 - q].text.value == now[now.size - 1 - q].text && was[was.size - 1 - q].done.value == now[now.size - 1 - q].done) q++
        val gone = was.subList(p, was.size - q)
        val came = now.subList(p, now.size - q)
        // The same number in the middle: the same steps, changed (a tick, a word) — they keep their ids.
        if (gone.size == came.size) {
            gone.zip(came).forEach { (s, n) ->
                if (s.text.value != n.text) out += Op.StepSet(s.id.pack(), text = n.text, ts = next().pack())
                if (s.done.value != n.done) out += Op.StepSet(s.id.pack(), done = n.done, ts = next().pack())
            }
        } else {
            gone.forEach { out += Op.StepDel(it.id.pack()) }
            var after = if (p == 0) null else was[p - 1].id
            came.forEach { n ->
                val id = next()
                out += Op.StepIns(after?.pack(), id.pack(), n.text, n.done)
                after = id
            }
        }
        out.forEach { apply(it) }
        return out
    }

    private fun next(): Id = Id(++clock, site)

    // ------------------------------------------------------------------ changes from anywhere

    /** Applies [op] (made here or anywhere); one whose place hasn't come yet waits for it. */
    fun apply(op: Op) {
        if (!tryApply(op)) {
            waiting += op
            return
        }
        // Something that came may be the place others were waiting for.
        var again = true
        while (again && waiting.isNotEmpty()) {
            again = false
            val it = waiting.iterator()
            while (it.hasNext()) {
                if (tryApply(it.next())) {
                    it.remove()
                    again = true
                }
            }
        }
    }

    fun applyAll(ops: List<Op>) = ops.forEach(::apply)

    /** Changes still waiting for their place (none, when everything came). */
    val pending: Int get() = waiting.size

    private fun see(counter: Long) {
        if (counter > clock) clock = counter
    }

    private fun tryApply(op: Op): Boolean = when (op) {
        is Op.Ins -> {
            val seq = texts.getOrPut(op.f) { Seq() }
            val start = Id.unpack(op.id)
            see(start.counter + op.s.length - 1)
            seq.insert(op.after?.let(Id::unpack), start, op.s)
        }
        is Op.Del -> {
            val seq = texts.getOrPut(op.f) { Seq() }
            op.ids.forEach { seq.delete(Id.unpack(it)) }
            true
        }
        is Op.Set -> {
            val ts = Id.unpack(op.ts)
            see(ts.counter)
            val cur = fields[op.k]
            if (cur == null || ts > cur.ts) fields[op.k] = Lww(op.v, ts)
            true
        }
        is Op.StepIns -> {
            val id = Id.unpack(op.id)
            see(id.counter)
            steps.insert(op.after?.let(Id::unpack), id, op.text, op.done)
        }
        is Op.StepSet -> {
            val ts = Id.unpack(op.ts)
            see(ts.counter)
            steps.set(Id.unpack(op.id), op.text, op.done, ts)
        }
        is Op.StepDel -> {
            steps.delete(Id.unpack(op.id))
            true
        }
    }

    // ------------------------------------------------------------------ cursors

    /** Where a cursor at visible [index] of [field] is, as "after this letter" (null: the start). */
    fun anchor(field: String, index: Int): Id? {
        val ids = texts[field]?.visibleIds() ?: return null
        return if (index <= 0) null else ids.getOrNull(minOf(index, ids.size) - 1)
    }

    /** The visible position right after [anchor] in [field] (the letter may have gone: just after where it was). */
    fun index(field: String, anchor: Id?): Int = texts[field]?.indexAfter(anchor) ?: 0

    // ------------------------------------------------------------------ the whole of it

    /** Everything as changes that make it (with the deleted marks): what one who comes later starts from. */
    fun whole(): List<Op> = buildList {
        texts.forEach { (f, seq) -> addAll(seq.whole(f)) }
        addAll(steps.whole())
        fields.forEach { (k, v) -> add(Op.Set(k, v.value, v.ts.pack())) }
    }

    private class Lww(val value: JsonElement, val ts: Id)

    /** A sequence of letters (RGA): runs of letters by one phone, split where something came in between. */
    private class Seq {
        private val ids = ArrayList<Id>()
        private val chars = StringBuilder()
        private val gone = ArrayList<Boolean>()
        private val where = HashMap<Id, Int>()
        /** Deleted before they arrived (a delete may pass the insert on the way). */
        private val early = HashSet<Id>()

        fun visible(): String {
            val sb = StringBuilder()
            for (i in ids.indices) if (!gone[i]) sb.append(chars[i])
            return sb.toString()
        }

        fun visibleIds(): List<Id> = ids.indices.filter { !gone[it] }.map { ids[it] }

        fun insert(after: Id?, start: Id, text: String): Boolean {
            if (after != null && !where.containsKey(after)) return false
            val last = Id(start.counter + text.length - 1, start.site)
            if (where.containsKey(start) && where.containsKey(last)) return true
            if (!where.containsKey(start) && !where.containsKey(last)) {
                // A new run: in one piece where it goes (nothing can be after its letters yet).
                var i = if (after == null) 0 else where.getValue(after) + 1
                while (i < ids.size && ids[i] > start) i++
                for (k in text.indices) {
                    val id = Id(start.counter + k, start.site)
                    ids.add(i + k, id)
                    chars.insert(i + k, text[k])
                    gone.add(i + k, early.remove(id))
                }
                reindex(i)
                return true
            }
            // Part of it is here already (a picture of the whole that joined two runs): letter by letter.
            var prev = after
            for (k in text.indices) {
                val id = Id(start.counter + k, start.site)
                if (!where.containsKey(id)) {
                    var i = if (prev == null) 0 else where.getValue(prev) + 1
                    while (i < ids.size && ids[i] > id) i++
                    ids.add(i, id)
                    chars.insert(i, text[k])
                    gone.add(i, early.remove(id))
                    reindex(i)
                }
                prev = id
            }
            return true
        }

        fun delete(id: Id) {
            val i = where[id]
            if (i == null) early += id else gone[i] = true
        }

        fun indexAfter(anchor: Id?): Int {
            if (anchor == null) return 0
            val at = where[anchor] ?: return 0
            var n = 0
            for (i in 0..at) if (!gone[i]) n++
            return n
        }

        fun whole(field: String): List<Op> = buildList {
            // Runs of consecutive ids of one phone, in order: each after the one before it.
            var i = 0
            var prev: Id? = null
            while (i < ids.size) {
                val start = ids[i]
                var j = i + 1
                while (j < ids.size && ids[j].site == start.site && ids[j].counter == start.counter + (j - i)) j++
                add(Op.Ins(field, prev?.pack(), start.pack(), chars.substring(i, j)))
                prev = ids[j - 1]
                i = j
            }
            val dead = ids.indices.filter { gone[it] }.map { ids[it].pack() }
            if (dead.isNotEmpty()) add(Op.Del(field, dead))
        }

        private fun reindex(from: Int) {
            for (k in from until ids.size) where[ids[k]] = k
        }
    }

    /** The steps: a sequence of ids the same way, each with its text and tick (the last written of each). */
    private class Steps {
        class Node(val id: Id, var text: Lww2<String>, var done: Lww2<Boolean>, var gone: Boolean = false)
        class Lww2<T>(val value: T, val ts: Id)

        private val nodes = ArrayList<Node>()
        private val early = HashSet<Id>()
        private val later = HashMap<Id, MutableList<Triple<String?, Boolean?, Id>>>()

        fun visible(): List<Node> = nodes.filter { !it.gone }

        fun insert(after: Id?, id: Id, text: String, done: Boolean): Boolean {
            if (nodes.any { it.id == id }) return true
            val from = if (after == null) 0 else (nodes.indexOfFirst { it.id == after }.takeIf { it >= 0 } ?: return false) + 1
            var i = from
            while (i < nodes.size && nodes[i].id > id) i++
            val n = Node(id, Lww2(text, id), Lww2(done, id), gone = early.remove(id))
            nodes.add(i, n)
            later.remove(id)?.forEach { (t, d, ts) -> set(n, t, d, ts) }
            return true
        }

        fun set(id: Id, text: String?, done: Boolean?, ts: Id): Boolean {
            val n = nodes.firstOrNull { it.id == id }
            if (n == null) {
                later.getOrPut(id) { mutableListOf() } += Triple(text, done, ts)
                return true
            }
            set(n, text, done, ts)
            return true
        }

        private fun set(n: Node, text: String?, done: Boolean?, ts: Id) {
            if (text != null && ts > n.text.ts) n.text = Lww2(text, ts)
            if (done != null && ts > n.done.ts) n.done = Lww2(done, ts)
        }

        fun delete(id: Id) {
            val n = nodes.firstOrNull { it.id == id }
            if (n == null) early += id else n.gone = true
        }

        fun whole(): List<Op> = buildList {
            var prev: Id? = null
            nodes.forEach { n ->
                add(Op.StepIns(prev?.pack(), n.id.pack(), n.text.value, n.done.value))
                if (n.text.ts != n.id) add(Op.StepSet(n.id.pack(), text = n.text.value, ts = n.text.ts.pack()))
                if (n.done.ts != n.id) add(Op.StepSet(n.id.pack(), done = n.done.value, ts = n.done.ts.pack()))
                if (n.gone) add(Op.StepDel(n.id.pack()))
                prev = n.id
            }
        }
    }
}

/** An id: a Lamport number and the phone (site) that made it; ordered by the number, then the site. */
data class Id(val counter: Long, val site: String) : Comparable<Id> {
    override fun compareTo(other: Id): Int = if (counter != other.counter) counter.compareTo(other.counter) else site.compareTo(other.site)

    /** "number.site", as it travels. */
    fun pack(): String = "$counter.$site"

    companion object {
        fun unpack(s: String): Id {
            val dot = s.indexOf('.')
            require(dot > 0) { "id" }
            return Id(s.substring(0, dot).toLong(), s.substring(dot + 1))
        }
    }
}

/** One change to a [SharedDoc], as it travels (JSON, encrypted). Ids are packed ("12.ab3f"). */
@Serializable
sealed class Op {
    /** Letters [s] in text [f], after letter [after] (null: at the start), the first one's id [id] (the rest follow). */
    @Serializable @kotlinx.serialization.SerialName("i")
    data class Ins(val f: String, val after: String?, val id: String, val s: String) : Op()

    /** Letters of text [f] deleted. */
    @Serializable @kotlinx.serialization.SerialName("d")
    data class Del(val f: String, val ids: List<String>) : Op()

    /** Field [k] set to [v] at [ts]. */
    @Serializable @kotlinx.serialization.SerialName("s")
    data class Set(val k: String, val v: JsonElement, val ts: String) : Op()

    @Serializable @kotlinx.serialization.SerialName("si")
    data class StepIns(val after: String?, val id: String, val text: String, val done: Boolean) : Op()

    @Serializable @kotlinx.serialization.SerialName("ss")
    data class StepSet(val id: String, val text: String? = null, val done: Boolean? = null, val ts: String) : Op()

    @Serializable @kotlinx.serialization.SerialName("sd")
    data class StepDel(val id: String) : Op()
}
