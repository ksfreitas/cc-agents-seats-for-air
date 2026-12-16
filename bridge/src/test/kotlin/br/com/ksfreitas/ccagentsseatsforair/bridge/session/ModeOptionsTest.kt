package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModeOptionsTest {

    private val messages = BridgeMessages("en")

    @Test
    fun `a custom model of claude code settings is listed right after default and is the current value`() {
        val model = modelOption(SessionSettings(model = "claude-opus-5-5"))

        assertEquals("claude-opus-5-5", model.text("currentValue"))
        val options = model.getValue("options").jsonArray
        assertEquals("default", options[0].jsonObject.text("value"))
        assertEquals("claude-opus-5-5", options[1].jsonObject.text("value"))
        assertEquals("claude-opus-5-5", options[1].jsonObject.text("name"))
    }

    @Test
    fun `the model option lists exactly the known model ids when the model is one of them`() {
        val model = modelOption(SessionSettings(model = "opus"))

        assertEquals(
            ModeOptions.MODEL_IDS,
            model.getValue("options").jsonArray.map { it.jsonObject.text("value") },
        )
    }

    @Test
    fun `a model id with the 1m suffix and a known alias are valid model values`() {
        assertTrue(ModeOptions.isValid(ModeOptions.MODEL_CONFIG_ID, "opus[1m]"))
        assertTrue(ModeOptions.isValid(ModeOptions.MODEL_CONFIG_ID, "opus"))
    }

    @Test
    fun `a model value that is not a model id is invalid`() {
        assertFalse(ModeOptions.isValid(ModeOptions.MODEL_CONFIG_ID, "-x"))
        assertFalse(ModeOptions.isValid(ModeOptions.MODEL_CONFIG_ID, "a b"))
    }

    /** The "model" option of the config options built for [settings]. */
    private fun modelOption(settings: SessionSettings): JsonObject =
        ModeOptions.configOptions(settings, emptyList(), messages)
            .map { it.jsonObject }
            .single { it.text("id") == ModeOptions.MODEL_CONFIG_ID }

    /** The string content of the primitive under [key]. */
    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content
}
