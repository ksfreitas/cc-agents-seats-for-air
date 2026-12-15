package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class JsonExtTest {

    private val sample: JsonObject = Json.parseToJsonElement(
        """{"s":"x","b":true,"n":5,"num":7,"numStr":"7","boolStr":"true","o":{"k":1},"a":[1],"nul":null}""",
    ) as JsonObject

    @Test
    fun `string returns the value only for JSON strings`() {
        assertEquals("x", sample.string("s"))
        assertEquals("7", sample.string("numStr"))
        assertNull(sample.string("missing"))
        assertNull(sample.string("nul"))
        assertNull(sample.string("num"))
        assertNull(sample.string("b"))
        assertNull(sample.string("o"))
        assertNull(sample.string("a"))
    }

    @Test
    fun `bool returns the value only for JSON booleans`() {
        assertEquals(true, sample.bool("b"))
        assertNull(sample.bool("missing"))
        assertNull(sample.bool("nul"))
        assertNull(sample.bool("num"))
        assertNull(sample.bool("boolStr"))
        assertNull(sample.bool("s"))
    }

    @Test
    fun `long returns the value only for JSON numbers`() {
        assertEquals(5L, sample.long("n"))
        assertEquals(7L, sample.long("num"))
        assertNull(sample.long("missing"))
        assertNull(sample.long("nul"))
        assertNull(sample.long("numStr"))
        assertNull(sample.long("b"))
        assertNull(sample.long("o"))
    }

    @Test
    fun `obj and arr return null for absent, JSON null and wrong types`() {
        assertEquals(1L, sample.obj("o")?.long("k"))
        assertNull(sample.obj("missing"))
        assertNull(sample.obj("nul"))
        assertNull(sample.obj("a"))
        assertNull(sample.obj("s"))

        assertEquals(1, sample.arr("a")?.size)
        assertNull(sample.arr("missing"))
        assertNull(sample.arr("nul"))
        assertNull(sample.arr("o"))
        assertNull(sample.arr("s"))
    }

    @Test
    fun `with replaces in place, appends new keys and leaves the original unchanged`() {
        val base = jsonOf("a" to 1, "b" to 2, "c" to 3)

        val replaced = base.with("b", JsonPrimitive(20))
        assertEquals(listOf("a", "b", "c"), replaced.keys.toList())
        assertEquals(20L, replaced.long("b"))

        val appended = base.with("d", JsonPrimitive("x"))
        assertEquals(listOf("a", "b", "c", "d"), appended.keys.toList())
        assertEquals("x", appended.string("d"))

        assertEquals(listOf("a", "b", "c"), base.keys.toList())
        assertEquals(2L, base.long("b"))
    }

    @Test
    fun `with null stores JsonNull`() {
        val result = jsonOf("a" to 1).with("a", null)

        assertEquals(JsonNull, result["a"])
    }

    @Test
    fun `without removes the key, keeps the rest and ignores absent keys`() {
        val base = jsonOf("a" to 1, "b" to 2, "c" to 3)

        val result = base.without("b")

        assertEquals(listOf("a", "c"), result.keys.toList())
        assertEquals(2L, base.long("b"))
        assertEquals(base, base.without("missing"))
    }

    @Test
    fun `jsonOf converts nested lists, maps and null`() {
        val actual = jsonOf(
            "list" to listOf(1, "x", null, mapOf("k" to true)),
            "nothing" to null,
        )

        val expected = Json.parseToJsonElement("""{"list":[1,"x",null,{"k":true}],"nothing":null}""")
        assertEquals(expected, actual)
    }

    @Test
    fun `jsonOf rejects unsupported types`() {
        assertThrows(IllegalArgumentException::class.java) { jsonOf("when" to Any()) }
    }
}
