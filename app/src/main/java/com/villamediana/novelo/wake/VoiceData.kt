package com.villamediana.novelo.wake

import com.villamediana.novelo.data.Outcome

/**
 * What the Mind did, given to GPT-Live as data to tell in its own words (1.85.2), never a sentence to read out.
 * The screen's answer is a short line with cards under it ("Aqui estão suas tarefas de hoje" + the tasks): the
 * voice got the line alone and said nothing of the cards. Now it gets what the cards hold — the items that answer,
 * with their days, times and steps — and what was done. Since 1.85.5 it is said in the app's language ([lang], the
 * same as the session's instructions, [VoicePrompt]): the data may be in another, it translates.
 */
object VoiceData {
    /** GPT-Live takes up to ~500 tokens per append. */
    const val MAX = 1_800
    const val MAX_ITEMS = 8
    const val MAX_MEDS = 5
    private const val LINE = 320

    /** One thing done now: [action] (an [Outcome] action) to [line] (the item, as the model sees it; null: gone). */
    data class Done(val action: String, val line: String?)

    fun of(
        lang: String,
        said: String,
        reply: String,
        done: List<Done>,
        items: List<String>,
        meds: List<String>,
    ): String = buildString {
        append(head(lang))
        if (said.isNotBlank()) append("Pedido entendido: ").append(said.trim().take(300)).append('\n')
        if (reply.isNotBlank()) append("Resposta do app: ").append(reply.trim().take(600)).append('\n')
        if (done.isNotEmpty()) {
            append("Feito agora:\n")
            done.take(MAX_ITEMS).forEach { d -> append("- ").append(verb(d.action)).append(d.line?.let { ": " + clean(it) } ?: "").append('\n') }
        }
        if (items.isNotEmpty()) {
            append("Itens que respondem (").append(items.size).append("):\n")
            items.take(MAX_ITEMS).forEach { append("- ").append(clean(it)).append('\n') }
            if (items.size > MAX_ITEMS) append("- e mais ").append(items.size - MAX_ITEMS).append('\n')
        }
        if (meds.isNotEmpty()) {
            append("Remédios que respondem:\n")
            meds.take(MAX_MEDS).forEach { append("- ").append(clean(it)).append('\n') }
        }
        if (reply.isBlank() && done.isEmpty() && items.isEmpty() && meds.isEmpty()) append("O app não achou nada sobre isso.\n")
    }.take(MAX)

    /** When the Mind couldn't do it. */
    fun failed(lang: String, said: String, why: String): String = buildString {
        append(head(lang))
        if (said.isNotBlank()) append("Pedido entendido: ").append(said.trim().take(300)).append('\n')
        append("O app não conseguiu fazer agora").append(if (why.isNotBlank()) ": " + why.trim().take(300) else ".").append('\n')
    }.take(MAX)

    /** One short line on top: data, to be told briefly in the app's language ([VoicePrompt.name]). */
    private fun head(lang: String) = "DADOS DO APP — conte em $lang, com suas palavras, bem curto.\n"

    /** A line of the app's own ("couldn't hear it", "still organizing"). */
    fun note(lang: String, text: String): String = head(lang) + text.trim()

    private fun verb(action: String): String = when (action) {
        Outcome.CREATED -> "criado"
        Outcome.UPDATED -> "mudado"
        Outcome.DONE -> "marcado como feito"
        Outcome.DELETED -> "apagado"
        else -> action
    }

    /** A line of the model's context, for a voice: no item numbers, statuses in words. */
    fun clean(line: String): String = line
        .replace(Regex("""^#\d+\s+"""), "")
        .replace(Regex("""remédio#\d+\s*"""), "remédio ")
        .replace("tarefa[todo]", "tarefa a fazer")
        .replace("tarefa[doing]", "tarefa em andamento")
        .replace("tarefa[waiting]", "tarefa esperando")
        .replace("tarefa[done]", "tarefa feita")
        .replace("[x] ", "(feita) ")
        .replace("[ ] ", "")
        .trim()
        .take(LINE)
}
