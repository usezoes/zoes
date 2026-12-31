package app.zoes.wire

import kotlinx.serialization.json.Json

/** The coder every frame goes through: a key a newer pocketd adds is ignored, and an unset optional is left out, never null. */
val WireJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    classDiscriminator = "type"
}
