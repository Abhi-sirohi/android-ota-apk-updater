package io.selfupdate.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardResponseParserTest {
    private val parser = StandardResponseParser()

    private val full = linkedMapOf(
        "schemaVersion" to "1",
        "appId" to "\"com.example.myapp\"",
        "versionCode" to "15",
        "versionName" to "\"1.5.0\"",
        "downloadUrl" to "\"https://example.com/app.apk\"",
        "sha256" to "\"${"Ab".repeat(32)}\"",
        "fileSize" to "25400000",
        "releaseNotes" to "\"Bug fixes\"",
        "mandatory" to "true",
        "minSupportedVersion" to "10",
        "publishedAt" to "\"2026-12-23T10:00:00Z\"",
    )

    private fun json(vararg changes: Pair<String, String?>): String {
        val fields = LinkedHashMap(full)
        for ((key, value) in changes) if (value == null) fields.remove(key) else fields[key] = value
        return fields.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }
    }

    private fun failure(body: String): UpdateParseException =
        assertThrows(UpdateParseException::class.java) { parser.parse(body) }

    @Test fun `parses every field`() {
        val info = parser.parse(json())
        assertEquals("com.example.myapp", info.appId)
        assertEquals(15L, info.versionCode)
        assertEquals("1.5.0", info.versionName)
        assertEquals("https://example.com/app.apk", info.downloadUrl)
        assertEquals("ab".repeat(32), info.sha256)
        assertEquals(25400000L, info.fileSize)
        assertEquals("Bug fixes", info.releaseNotes)
        assertTrue(info.isMandatory)
        assertEquals(10L, info.minSupportedVersion)
        assertEquals("2026-12-23T10:00:00Z", info.publishedAt)
    }

    @Test fun `applies defaults for absent and null optional fields`() {
        val optional = listOf("sha256", "fileSize", "releaseNotes", "mandatory", "minSupportedVersion", "publishedAt")
        for (replacement in listOf(null, "null")) {
            val info = parser.parse(json(*optional.map { it to replacement }.toTypedArray()))
            assertNull(info.sha256)
            assertNull(info.fileSize)
            assertEquals("", info.releaseNotes)
            assertFalse(info.isMandatory)
            assertNull(info.minSupportedVersion)
            assertNull(info.publishedAt)
        }
    }

    @Test fun `ignores unknown fields`() {
        assertEquals(15L, parser.parse(json("future" to "{\"a\":[1]}")).versionCode)
    }

    @Test fun `supports version codes above the int range`() {
        assertEquals(1L shl 40, parser.parse(json("versionCode" to "${1L shl 40}")).versionCode)
    }

    @Test fun `reports each missing required field by name`() {
        for (name in listOf("schemaVersion", "appId", "versionCode", "versionName", "downloadUrl")) {
            for (value in listOf(null, "null")) {
                val error = failure(json(name to value))
                assertEquals(UpdateErrorCode.INVALID_RESPONSE, error.code)
                assertTrue(error.message, error.message!!.contains(name))
            }
        }
    }

    @Test fun `rejects malformed values`() {
        val bad = listOf(
            "versionCode" to "0", "versionCode" to "-1", "versionCode" to "1.5", "versionCode" to "\"15\"",
            "versionCode" to "99999999999999999999", "versionCode" to "[]",
            "versionName" to "\" \"", "versionName" to "15",
            "appId" to "\"\"", "downloadUrl" to "\"\"",
            "sha256" to "\"abc\"", "sha256" to "\"${"zz".repeat(32)}\"",
            "fileSize" to "0", "fileSize" to "-5",
            "mandatory" to "\"true\"", "mandatory" to "1",
            "minSupportedVersion" to "-1",
        )
        for (change in bad) {
            assertEquals("$change", UpdateErrorCode.INVALID_RESPONSE, failure(json(change)).code)
        }
    }

    @Test fun `rejects text that is not a JSON object`() {
        for (body in listOf("", "<html></html>", "{", "[]", "null", "42")) {
            assertEquals(body, UpdateErrorCode.INVALID_RESPONSE, failure(body).code)
        }
    }

    @Test fun `rejects other schema versions before looking at other fields`() {
        assertEquals(UpdateErrorCode.UNSUPPORTED_SCHEMA, failure("{\"schemaVersion\":2}").code)
    }

    @Test fun `encoding round-trips`() {
        val info = parser.parse(json())
        assertEquals(info, parser.parse(StandardResponseParser.encode(info)))
        val minimal = parser.parse(json("sha256" to null, "fileSize" to null))
        assertEquals(minimal, parser.parse(StandardResponseParser.encode(minimal)))
    }
}
