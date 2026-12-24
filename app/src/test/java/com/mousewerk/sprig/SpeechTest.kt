package com.mousewerk.sprig

import com.mousewerk.sprig.data.*
import com.mousewerk.sprig.domain.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/** Reading aloud: the text, the choice of the voice, the settings. */
class SpeechTest {
  @Test fun textForTheVoiceAsOnIos() {
    val all = Json.parseToJsonElement(resource("speech.json").decodeToString()).jsonArray.map { it.jsonObject }
    assertEquals(12, all.size)
    for (c in all) assertEquals("$c", c.getValue("aloud").jsonPrimitive.content, SpeechText.aloud(c.getValue("text").jsonPrimitive.content, c.getValue("language").jsonPrimitive.contentOrNull))
  }

  @Test fun abbreviationsWithFixedSpacesAndRegions() {
    assertEquals("zum Beispiel das heißt", SpeechText.aloud("Z.\u00A0B. d.\u202Fh.", "de-AT"))
    assertEquals("", SpeechText.aloud(" \n - \n".replace("-", ""), "de"))
  }

  @Test fun theBestVoiceThatNeedsNoNetwork() {
    fun v(id: String, tag: String, q: Int, network: Boolean = false, installed: Boolean = true) = SpeechVoices.Info(id, Locale.forLanguageTag(tag), q, network, installed)
    val all = listOf(v("net", "de-DE", 500, network = true), v("gone", "de-DE", 500, installed = false), v("b", "de-DE", 400), v("at", "de-AT", 400), v("a", "de-DE", 400), v("low", "de-DE", 200), v("en", "en-US", 500),
      SpeechVoices.Info("three", Locale("deu", "DEU"), 300))
    fun ids(region: String, standard: String?, home: String? = null) = SpeechVoices.forLanguage(all, "de", Locale("en", region), home, standard).map { it.id }
    assertEquals(listOf("at", "a", "b", "three", "low"), ids("AT", null)); assertEquals(listOf("b", "a", "at", "three", "low"), ids("DE", "b")); assertEquals("at", ids("US", "at").first())
    assertEquals("the main region comes before the standard voice", listOf("a", "b", "at"), ids("US", "at", "DE").take(3)); assertEquals("at", ids("AT", null, "DE").first())
    val english = listOf(v("au", "en-AU", 400), v("gb", "en-GB", 400), v("us", "en-US", 400)); assertEquals("us", SpeechVoices.pick(english, "en", null, Locale.GERMANY, "US", "au")?.id)
    assertEquals("low", SpeechVoices.pick(all, "de-DE", "low", Locale.US, null, null)?.id); assertEquals("a", SpeechVoices.pick(all, "de", "net", Locale.GERMANY, null, null)?.id); assertNull(SpeechVoices.pick(all, "fr", null, Locale.US, null, null))
    assertEquals("de", SpeechVoices.base("deu")); assertEquals("de", SpeechVoices.base("de_DE")); assertEquals("en", SpeechVoices.base("EN-us"))
  }

  @Test fun everySecondTapIsSlow() {
    val t = SpeakerTaps()
    assertEquals(listOf(false, true, false, true, false, false, true), listOf("a", "a", "a", "a", "b", "a", "a").map(t::tap))
  }

  @Test fun voicesStayOnTheDeviceAndDeckLanguagesTravel() {
    val t = TestStore(); val p = t.store.prefs
    p.setVoice("de", "x"); p.setVoice("en", "y"); p.setVoice("en", null); assertEquals("x", p.voice("de")); assertNull(p.voice("en"))
    p.setDeckLanguages("D", "de", null); assertEquals("de" to null, p.deckLanguages("D")); assertEquals("""{"D":{"q":"de"}}""", p.string(Prefs.DECK_LANGUAGES))
    p.setDeckLanguages("E", null, "en"); p.setDeckLanguages("E", null, null); assertEquals(null to null, p.deckLanguages("E"))
    p.set(Prefs.SPEECH_RATE, "1.15"); p.set(Prefs.AUTO_SPEAK, true)
    val (b, refs) = t.store.backupSnapshot(); val out = ByteArrayOutputStream(); Backup.write(b, refs, t.files, out)
    val o = TestStore(); o.store.mergeBackup(Backup.read(out.toByteArray().inputStream(), File(t.root, "spill")))
    val q = o.store.prefs; assertEquals("de" to null, q.deckLanguages("D")); assertEquals(1.15f, q.float(Prefs.SPEECH_RATE)); assertTrue(q.bool(Prefs.AUTO_SPEAK)); assertNull(q.voice("de"))
  }
}
