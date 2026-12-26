package com.handmotion.ai.util

import kotlinx.serialization.json.Json

/**
 * Central JSON helper. Used both for Room type conversion and for
 * gesture export/import, so the on-disk and exported formats are identical.
 */
object JsonUtil {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        prettyPrint = true
    }

    inline fun <reified T> encode(value: T): String = json.encodeToString(value)
    inline fun <reified T> decode(text: String): T = json.decodeFromString(text)
}
