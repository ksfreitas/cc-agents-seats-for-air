package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.bridge.claude.ClaudeCommand
import br.com.ksfreitas.ccagentsseatsforair.bridge.i18n.BridgeMessages
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The settings of one session: the permission [mode] and the claude options [model], [effort],
 * [autocompact], [fallbackModel], [chrome], [safeMode] and [maxBudget]. "default" means the account default.
 * For [autocompact], "auto" means claude's own automatic compaction, and any other value is a token count.
 * [account] is the id of the account the chat uses now, or the one a scheduled switch will move it to.
 */
data class SessionSettings(
    val mode: String = "default",
    val model: String = "default",
    val effort: String = "default",
    val autocompact: String = "auto",
    val fallbackModel: String = "none",
    val chrome: String = "default",
    val safeMode: String = "off",
    val maxBudget: String = "none",
    val account: String = Profile.DEFAULT_ID,
)

/** One value of the "account" config option: the profile [id] and its display [name]. */
data class AccountChoice(val id: String, val name: String)

/**
 * Permission modes and claude options as the ACP client sees them: the "modes" object and the
 * "configOptions" array of session responses. Names and descriptions come from the bridge messages.
 */
object ModeOptions {
    /** Permission mode ids advertised to the client, in display order. */
    val MODE_IDS: List<String> = listOf("default", "acceptEdits", "auto", "dontAsk", "plan", "bypassPermissions")

    /** Id of the config option that carries the permission mode. */
    const val CONFIG_ID = "mode"

    /** Id of the config option that carries the Claude model. */
    const val MODEL_CONFIG_ID = "model"

    /** Id of the config option that carries the effort level. */
    const val EFFORT_CONFIG_ID = "effort"

    /**
     * Id of the config option that carries the account of the chat. Its values come from profiles.json, so
     * [isValid] does not check them: the SessionManager checks the value against profiles.json.
     */
    const val ACCOUNT_CONFIG_ID = "account"

    /** Id of the config option that carries the auto-compact setting. */
    const val AUTOCOMPACT_CONFIG_ID = "autocompact"

    /** Id of the config option that carries the fallback model. */
    const val FALLBACK_MODEL_CONFIG_ID = "fallbackModel"

    /** Id of the config option that carries the Claude in Chrome setting. */
    const val CHROME_CONFIG_ID = "chrome"

    /** Id of the config option that carries the safe-mode setting. */
    const val SAFE_MODE_CONFIG_ID = "safeMode"

    /** Id of the config option that carries the spending limit. */
    const val MAX_BUDGET_CONFIG_ID = "maxBudget"

    /** Model ids advertised to the client, in display order. "default" is the account default. */
    val MODEL_IDS: List<String> = listOf("default", "fable", "opus", "sonnet", "haiku")

    /** Effort ids advertised to the client, in display order. */
    val EFFORT_IDS: List<String> = listOf("default", "low", "medium", "high", "xhigh", "max")

    /** Auto-compact ids advertised to the client: "auto", or a token count. */
    val AUTOCOMPACT_IDS: List<String> = listOf("auto", "100000", "200000", "500000", "1000000")

    /** Fallback model ids advertised to the client, in display order. "none" means no fallback model. */
    val FALLBACK_MODEL_IDS: List<String> = listOf("none", "opus", "sonnet", "haiku")

    /** Chrome ids advertised to the client, in display order. "default" adds no flag. */
    val CHROME_IDS: List<String> = listOf("default", "on", "off")

    /** Safe-mode ids advertised to the client, in display order. */
    val SAFE_MODE_IDS: List<String> = listOf("off", "on")

    /** Spending limit ids advertised to the client, in US dollars. "none" means no limit. */
    val MAX_BUDGET_IDS: List<String> = listOf("none", "1", "5", "10", "25", "50")

    /** True when [configId] is one of the config options of a session. */
    fun isKnown(configId: String): Boolean = configId in setOf(
        CONFIG_ID,
        MODEL_CONFIG_ID,
        EFFORT_CONFIG_ID,
        ACCOUNT_CONFIG_ID,
        AUTOCOMPACT_CONFIG_ID,
        FALLBACK_MODEL_CONFIG_ID,
        CHROME_CONFIG_ID,
        SAFE_MODE_CONFIG_ID,
        MAX_BUDGET_CONFIG_ID,
    )

    /**
     * True when [value] is one of the values advertised for the config option [configId]. Unknown config ids are never
     * valid. [ACCOUNT_CONFIG_ID] is always false here: its values come from profiles.json, and the SessionManager checks
     * them against that file before it calls this function. The model also accepts a custom model id, a value read from
     * Claude Code's settings (see [ClaudeCommand.isCustomModelId]).
     */
    fun isValid(configId: String, value: String): Boolean = when (configId) {
        CONFIG_ID -> value in MODE_IDS
        MODEL_CONFIG_ID -> value in MODEL_IDS || ClaudeCommand.isCustomModelId(value)
        EFFORT_CONFIG_ID -> value in EFFORT_IDS
        ACCOUNT_CONFIG_ID -> false
        AUTOCOMPACT_CONFIG_ID -> value in AUTOCOMPACT_IDS
        FALLBACK_MODEL_CONFIG_ID -> value in FALLBACK_MODEL_IDS
        CHROME_CONFIG_ID -> value in CHROME_IDS
        SAFE_MODE_CONFIG_ID -> value in SAFE_MODE_IDS
        MAX_BUDGET_CONFIG_ID -> value in MAX_BUDGET_IDS
        else -> false
    }

    /**
     * The "modes" object of a session response: [currentModeId] and every mode with its name and
     * description.
     */
    fun modeState(currentModeId: String, messages: BridgeMessages): JsonObject = buildJsonObject {
        put("currentModeId", currentModeId)
        putJsonArray("availableModes") {
            MODE_IDS.forEach { id -> add(modeEntry(id, messages)) }
        }
    }

    /**
     * The "configOptions" array of a session response, in this order: the permission mode (id "mode",
     * category "mode"), the model (id "model", category "model"), the effort (id "effort", category
     * "thought_level"), the account (id "account", no category, one value per entry of [accounts]), the
     * auto-compact setting (id "autocompact", no category), the fallback model (id "fallbackModel"), Claude in
     * Chrome (id "chrome"), safe mode (id "safeMode") and the spending limit (id "maxBudget"). The options without
     * a category are the account and the last four. The current value of each option is taken from [settings].
     * When the model of [settings] is not one of [MODEL_IDS], the model option also lists it, right after "default".
     */
    fun configOptions(settings: SessionSettings, accounts: List<AccountChoice>, messages: BridgeMessages): JsonArray = buildJsonArray {
        add(
            selectOption(
                id = CONFIG_ID,
                category = "mode",
                name = messages.get("mode.option.name"),
                description = messages.get("mode.option.desc"),
                currentValue = settings.mode,
                values = MODE_IDS.map { id -> optionValue(id, messages) },
            ),
        )
        add(
            selectOption(
                id = MODEL_CONFIG_ID,
                category = "model",
                name = messages.get("config.model.name"),
                description = messages.get("config.model.desc"),
                currentValue = settings.model,
                values = MODEL_IDS.flatMap { id ->
                    val value = namedValue(id, "config.model.$id", messages)
                    // A custom model id from Claude Code's settings is listed right after the "default" entry.
                    if (id == "default" && settings.model !in MODEL_IDS) {
                        listOf(value, rawValue(settings.model))
                    } else {
                        listOf(value)
                    }
                },
            ),
        )
        add(
            selectOption(
                id = EFFORT_CONFIG_ID,
                category = "thought_level",
                name = messages.get("config.effort.name"),
                description = messages.get("config.effort.desc"),
                currentValue = settings.effort,
                values = EFFORT_IDS.map { id -> namedValue(id, "config.effort.$id", messages) },
            ),
        )
        add(
            selectOption(
                id = ACCOUNT_CONFIG_ID,
                category = null,
                name = messages.get("config.account.name"),
                description = messages.get("config.account.desc"),
                currentValue = settings.account,
                values = accounts.map { choice ->
                    buildJsonObject {
                        put("value", choice.id)
                        put("name", choice.name)
                    }
                },
            ),
        )
        add(
            selectOption(
                id = AUTOCOMPACT_CONFIG_ID,
                category = null,
                name = messages.get("config.autocompact.name"),
                description = messages.get("config.autocompact.desc"),
                currentValue = settings.autocompact,
                values = AUTOCOMPACT_IDS.map { id -> namedValue(id, "config.autocompact.$id", messages) },
            ),
        )
        add(
            selectOption(
                id = FALLBACK_MODEL_CONFIG_ID,
                category = null,
                name = messages.get("config.fallbackModel.name"),
                description = messages.get("config.fallbackModel.desc"),
                currentValue = settings.fallbackModel,
                values = FALLBACK_MODEL_IDS.map { id -> namedValue(id, "config.fallbackModel.$id", messages) },
            ),
        )
        add(
            selectOption(
                id = CHROME_CONFIG_ID,
                category = null,
                name = messages.get("config.chrome.name"),
                description = messages.get("config.chrome.desc"),
                currentValue = settings.chrome,
                values = CHROME_IDS.map { id -> namedValue(id, "config.chrome.$id", messages) },
            ),
        )
        add(
            selectOption(
                id = SAFE_MODE_CONFIG_ID,
                category = null,
                name = messages.get("config.safeMode.name"),
                description = messages.get("config.safeMode.desc"),
                currentValue = settings.safeMode,
                values = SAFE_MODE_IDS.map { id -> namedValue(id, "config.safeMode.$id", messages) },
            ),
        )
        add(
            selectOption(
                id = MAX_BUDGET_CONFIG_ID,
                category = null,
                name = messages.get("config.maxBudget.name"),
                description = messages.get("config.maxBudget.desc"),
                currentValue = settings.maxBudget,
                values = MAX_BUDGET_IDS.map { id -> namedValue(id, "config.maxBudget.$id", messages) },
            ),
        )
    }

    /**
     * One select config option. The "category" entry is left out when [category] is null. [values] are
     * the choices that the client can pick from.
     */
    private fun selectOption(
        id: String,
        category: String?,
        name: String,
        description: String,
        currentValue: String,
        values: List<JsonObject>,
    ): JsonObject = buildJsonObject {
        put("type", "select")
        put("id", id)
        put("name", name)
        put("description", description)
        if (category != null) put("category", category)
        put("currentValue", currentValue)
        putJsonArray("options") {
            values.forEach { value -> add(value) }
        }
    }

    /** One entry of availableModes: the id, name and description of the mode [id]. */
    private fun modeEntry(id: String, messages: BridgeMessages): JsonObject = buildJsonObject {
        put("id", id)
        put("name", messages.get("mode.$id"))
        put("description", messages.get("mode.$id.desc"))
    }

    /** One value of the mode option: the value, name and description of the mode [id]. */
    private fun optionValue(id: String, messages: BridgeMessages): JsonObject = buildJsonObject {
        put("value", id)
        put("name", messages.get("mode.$id"))
        put("description", messages.get("mode.$id.desc"))
    }

    /** One value with only a value and a name, whose name is the message [nameKey]. */
    private fun namedValue(id: String, nameKey: String, messages: BridgeMessages): JsonObject = buildJsonObject {
        put("value", id)
        put("name", messages.get(nameKey))
    }

    /** A value whose name is the id itself, for a custom model id that has no bundle key. */
    private fun rawValue(id: String): JsonObject = buildJsonObject {
        put("value", id)
        put("name", id)
    }
}
