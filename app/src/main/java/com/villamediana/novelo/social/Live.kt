package com.villamediana.novelo.social

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * A shared entry open on its page (1.84): its title and text as the doc has them, each letter typed a
 * change at once, the others' changes moved in without moving her cursor (it is kept as "after this
 * letter"), and the others on the page — where each one is.
 *
 * Everything here runs on the doc thread (the main one): the page calls it from its own callbacks.
 */
@Stable
class Live internal constructor(
    private val shares: Shares,
    internal val row: Shared,
    private val doc: SharedDoc,
    private val me: () -> Pair<String, Int>,
) {
    var title by mutableStateOf(TextFieldValue(doc.text(Shares.TITLE)))
        private set
    var body by mutableStateOf(TextFieldValue(doc.text(Shares.BODY)))
        private set

    /** The others on the page now (their cursors as letters' ids). */
    var people by mutableStateOf<List<Seen>>(emptyList())
        private set

    /** Moves on with every change of the text (theirs or hers): where the others' cursors are is read again. */
    var version by mutableIntStateOf(0)
        private set

    /** No longer shared (ended by the owner, or she left): the page goes back to being only hers. */
    var ended by mutableStateOf(false)
        private set

    /** Something was typed (the page saves and sends it a beat after). */
    var onTyped: () -> Unit = {}

    /** Her cursor moved (or the field): where she is goes to the others a beat after. */
    var onMoved: () -> Unit = {}

    /** Someone on the page: name, color, the field and the cursor, and when it was last heard. */
    data class Seen(val tag: String, val name: String, val hue: Int, val field: String?, val start: Id?, val end: Id?, val typing: Boolean, val at: Long)

    /** Where she is now (null: no field focused). */
    var focus: String? = null
        private set

    val owner: Boolean get() = row.owner

    fun value(field: String): TextFieldValue = if (field == Shares.TITLE) title else body

    /** She typed (or moved the cursor): the change goes into the doc at once. */
    fun local(field: String, value: TextFieldValue) {
        val before = value(field)
        val ops = if (value.text != before.text) doc.edit(field, value.text) else emptyList()
        set(field, value)
        if (ops.isNotEmpty()) {
            shares.typed(row.doc, ops)
            version++
            onTyped()
        }
        if (value.selection != before.selection || ops.isNotEmpty()) {
            focus = field
            onMoved()
        }
    }

    fun focused(field: String?) {
        if (focus == field) return
        focus = field
        onMoved()
    }

    /** Where she is, as the others will see it. */
    fun presence(typing: Boolean): Presence? {
        val f = focus ?: return null
        val v = value(f)
        val (name, hue) = me()
        return Presence("", name, hue, f, doc.anchor(f, v.selection.start), doc.anchor(f, v.selection.end), typing)
    }

    private fun set(field: String, v: TextFieldValue) {
        if (field == Shares.TITLE) title = v else body = v
    }

    // Before the others' changes: each field's cursor (and what the keyboard is composing) as letters' ids.
    private var kept: Map<String, List<Id?>> = emptyMap()

    internal fun beforeRemote() {
        kept = listOf(Shares.TITLE, Shares.BODY).associateWith { f ->
            val v = value(f)
            listOf(doc.anchor(f, v.selection.start), doc.anchor(f, v.selection.end), v.composition?.let { doc.anchor(f, it.start) }, v.composition?.let { doc.anchor(f, it.end) })
        }
    }

    /** The others' changes are in the doc: each field shows them, the cursor where it was among the letters. */
    internal fun afterRemote() {
        var moved = false
        for (f in listOf(Shares.TITLE, Shares.BODY)) {
            val text = doc.text(f)
            val v = value(f)
            if (text == v.text) continue
            val a = kept[f]
            val sel = TextRange(doc.index(f, a?.get(0)), doc.index(f, a?.get(1)))
            val comp = if (v.composition != null && a?.get(2) != null) TextRange(doc.index(f, a[2]), doc.index(f, a[3])).takeIf { !it.collapsed } else null
            set(f, TextFieldValue(text, sel, comp))
            moved = true
        }
        if (moved) version++
    }

    internal fun seePeople(list: List<Presence>, now: Long) {
        people = list.map { Seen(it.tag, it.name, it.hue, it.field, it.start, it.end, it.typing, now) }
    }

    /** Where someone's cursor is in [field] now (visible positions), or null when they aren't in it. */
    fun cursorOf(s: Seen, field: String): IntRange? {
        if (s.field != field) return null
        val a = doc.index(field, s.start)
        val b = doc.index(field, s.end)
        return minOf(a, b)..maxOf(a, b)
    }

    internal fun ended() {
        ended = true
        people = emptyList()
    }

    fun close() = shares.close(this)
}
