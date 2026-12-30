package ai.opencode.feature.settings

import ai.opencode.core.strings.localized
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** Shared validation and config payload for custom providers edited from Connections and Server Details. */
internal fun customProviderValidationError(
    id: String,
    name: String,
    baseURL: String,
    modelIDs: List<String>,
): String? = when {
    id.isEmpty() -> localized(R.string.settings_custom_provider_id_required)
    !Regex("[a-zA-Z0-9_.-]+").matches(id) -> localized(R.string.settings_custom_provider_id_invalid)
    name.isEmpty() -> localized(R.string.settings_custom_provider_name_required)
    baseURL.isEmpty() -> localized(R.string.settings_custom_provider_url_required)
    !baseURL.startsWith("http://") && !baseURL.startsWith("https://") -> localized(R.string.settings_custom_provider_url_invalid)
    modelIDs.isEmpty() -> localized(R.string.settings_custom_provider_models_required)
    else -> null
}

/** Preserves the server's raw provider definition, updating only the editable fields. */
internal fun customProviderRaw(
    existing: JsonObject?,
    name: String,
    baseURL: String,
    key: String,
    modelIDs: List<String>,
): JsonObject {
    val base = existing ?: JsonObject(emptyMap())
    val existingSettings = base["settings"] as? JsonObject ?: JsonObject(emptyMap())
    val existingModels = base["models"] as? JsonObject ?: JsonObject(emptyMap())
    val settings = buildJsonObject {
        existingSettings.forEach { put(it.key, it.value) }
        put("baseURL", JsonPrimitive(baseURL))
        if (key.isNotBlank()) put("apiKey", JsonPrimitive(key.trim()))
    }
    val models = buildJsonObject {
        modelIDs.forEach { modelID ->
            put(modelID, existingModels[modelID] ?: buildJsonObject { put("name", JsonPrimitive(modelID)) })
        }
    }
    return buildJsonObject {
        base.forEach { put(it.key, it.value) }
        put("name", JsonPrimitive(name))
        put("package", base["package"] ?: JsonPrimitive("aisdk:@ai-sdk/openai-compatible"))
        put("settings", settings)
        put("models", models)
    }
}
