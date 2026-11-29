package com.villamediana.novelo.wake

import com.villamediana.novelo.settings.AppLang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** GPT-Live's instructions: one fixed text, the app's language its only variable, at the very end. */
class VoicePromptTest {
    @Test fun theSameTextForEveryoneWithTheAppsLanguageLast() {
        val all = AppLang.entries.map { VoicePrompt.instructions(it) }
        // Everything up to the language is the same in every call and every language (a cached start reuses it all).
        for ((lang, text) in AppLang.entries.zip(all)) {
            assertTrue(text.startsWith(VoicePrompt.BASE))
            assertEquals(VoicePrompt.BASE + VoicePrompt.name(lang) + ".", text)
        }
        assertTrue(VoicePrompt.instructions(AppLang.ES).endsWith("fale sempre em espanhol."))
        assertTrue(VoicePrompt.instructions(AppLang.PT).endsWith("fale sempre em português do Brasil."))
        assertEquals(3, all.toSet().size)
    }

    @Test fun shortAndOneLanguageRuleNotHers() {
        val text = VoicePrompt.instructions(AppLang.EN)
        assertTrue(text.contains("Responda bem curto"))
        assertEquals(1, Regex("IDIOMA").findAll(text).count())
        assertFalse(text.contains("idioma em que ela"))
        // GPT-Live takes up to 8000 characters (the server's limit); shorter is better.
        assertTrue(text.length < 2_000)
    }
}
