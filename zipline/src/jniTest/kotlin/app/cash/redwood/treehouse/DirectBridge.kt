/*
 * Test-only fixture that mirrors the static methods the JNI direct-bridge channel resolves on
 * `app.cash.redwood.treehouse.DirectBridge`. Zipline does not depend on Redwood, so the channel's
 * optional classpath lookup needs a stand-in present to install the channel at all.
 */
package app.cash.redwood.treehouse

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

object DirectBridge {
  @JvmStatic fun jsonPrimitiveString(value: String): JsonPrimitive = JsonPrimitive(value)

  @JvmStatic fun jsonPrimitiveInt(value: Int): JsonPrimitive = JsonPrimitive(value)

  @JvmStatic fun jsonPrimitiveLong(value: Long): JsonPrimitive = JsonPrimitive(value)

  @JvmStatic fun jsonPrimitiveDouble(value: Double): JsonPrimitive = JsonPrimitive(value)

  @JvmStatic fun jsonPrimitiveBoolean(value: Boolean): JsonPrimitive = JsonPrimitive(value)

  @JvmStatic fun jsonNull(): JsonNull = JsonNull

  @JvmStatic fun createJsonArray(elements: List<JsonElement>): JsonArray = buildJsonArray { elements.forEach { add(it) } }

  @JvmStatic fun createJsonObject(keys: List<String>, values: List<JsonElement>): JsonObject = buildJsonObject { keys.zip(values).forEach { (k, v) -> put(k, v) } }
}
