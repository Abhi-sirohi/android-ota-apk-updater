package io.selfupdate.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Parser for the standard JSON contract described in `UPDATE_API_SPEC.md`. Used by default.
 *
 * Unknown fields are ignored so that servers can add fields without breaking installed apps.
 */
public class StandardResponseParser : UpdateResponseParser {

    override fun parse(responseBody: String): UpdateInfo {
        val json = try {
            Json.parseToJsonElement(responseBody)
        } catch (e: SerializationException) {
            throw UpdateParseException("Response is not valid JSON", e)
        } as? JsonObject ?: throw UpdateParseException("Response must be a JSON object")

        val schema = json.long("schemaVersion") ?: missing("schemaVersion")
        if (schema != SCHEMA_VERSION.toLong()) {
            throw UpdateParseException(
                "Unsupported schemaVersion $schema; this SDK supports $SCHEMA_VERSION",
                code = UpdateErrorCode.UNSUPPORTED_SCHEMA,
            )
        }
        val builder = UpdateInfo.Builder()
            .setAppId(json.string("appId") ?: missing("appId"))
            .setVersionCode(json.long("versionCode") ?: missing("versionCode"))
            .setVersionName(json.string("versionName") ?: missing("versionName"))
            .setDownloadUrl(json.string("downloadUrl") ?: missing("downloadUrl"))
            .setSha256(json.string("sha256"))
            .setFileSize(json.long("fileSize"))
            .setReleaseNotes(json.string("releaseNotes"))
            .setMandatory(json.boolean("mandatory") ?: false)
            .setMinSupportedVersion(json.long("minSupportedVersion"))
            .setPublishedAt(json.string("publishedAt"))
        return try {
            builder.build()
        } catch (e: IllegalArgumentException) {
            throw UpdateParseException("Invalid response: ${e.message}", e)
        }
    }

    private fun JsonObject.primitive(name: String): JsonPrimitive? = when (val value = this[name]) {
        null, JsonNull -> null
        is JsonPrimitive -> value
        else -> wrongType(name)
    }

    private fun JsonObject.string(name: String): String? =
        primitive(name)?.let { if (it.isString) it.content else wrongType(name) }

    private fun JsonObject.long(name: String): Long? =
        primitive(name)?.let { if (it.isString) wrongType(name) else it.longOrNull ?: wrongType(name) }

    private fun JsonObject.boolean(name: String): Boolean? =
        primitive(name)?.let { if (it.isString) wrongType(name) else it.booleanOrNull ?: wrongType(name) }

    private fun missing(name: String): Nothing =
        throw UpdateParseException("Required field '$name' is missing")

    private fun wrongType(name: String): Nothing =
        throw UpdateParseException("Field '$name' has the wrong type")

    public companion object {
        /** The contract version this SDK understands. */
        public const val SCHEMA_VERSION: Int = 1

        /** Encodes [info] in the standard contract, for persistence. */
        @InternalSelfUpdateApi
        public fun encode(info: UpdateInfo): String = buildJsonObject {
            put("schemaVersion", SCHEMA_VERSION)
            put("appId", info.appId)
            put("versionCode", info.versionCode)
            put("versionName", info.versionName)
            put("downloadUrl", info.downloadUrl)
            put("sha256", info.sha256)
            put("fileSize", info.fileSize)
            put("releaseNotes", info.releaseNotes)
            put("mandatory", info.isMandatory)
            put("minSupportedVersion", info.minSupportedVersion)
            put("publishedAt", info.publishedAt)
        }.toString()
    }
}
