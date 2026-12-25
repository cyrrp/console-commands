package org.lazywizard.console.overlay.v2.settings

import lunalib.lunaSettings.LunaSettings
import lunalib.backend.ui.components.base.LunaUIButton
import lunalib.backend.ui.settings.LunaSettingsData
import lunalib.backend.ui.settings.LunaSettingsLoader
import lunalib.backend.ui.settings.LunaSettingsUISettingsPanel
import org.lazywizard.console.overlay.v2.panels.EditorStorage
import org.lazywizard.console.overlay.v2.panels.StorageLimits
import org.lazywizard.console.Console
import org.lazywizard.console.ConsoleSettings
import org.lazywizard.console.ConsoleSettings.Keystroke
import org.lazywizard.console.ConsoleSettings.KeystrokePref
import org.lwjgl.input.Keyboard
import org.lazywizard.console.overlay.v2.panels.EditorKey
import java.awt.Color

object ConsoleV2Settings {

    var MOD_ID = "lw_console"

   /* var consoleKeybind = Keyboard.KEY_BACK
    var needsHoldCTRL = true
    var needsHoldShift = false
    var needsHoldAlt = false*/

    @JvmStatic
    var consoleKeybind = ConsoleSettings.Keystroke(Keyboard.KEY_BACK, true, false, false)

    var enableBackgroundBlur = true
    var backgroundDarkening = 0.875f
    var textInputColor =  Color(243, 245,  250)
    var textOutputColor =  Color(188, 190, 196)
    var matchColor = Color(170,222,255)

    var enableAutocomplete = true
    var intelliSense = true
    var draftRecovery = "Automatic"
    var learnCommands = true
    var fuzzyMatches = true
    var useContextSensitiveSuggestions = false
    var enableTabCycling = false
    var maxAutocompletionsCount = 20

    var textfieldResizeBehaviour = "Move Log"
    var showCommandInfo = false
    var showCompileErrors = true
    var useRuncodeHighlighting = true

    var showRAMandVRAMusage = true

    @JvmStatic
    fun isPrivateMode() = EditorStorage.shared.privateMode

    @JvmStatic
    fun storageUsage() = EditorStorage.shared.usage()

    // LunaLib has no public setters for live text or one-shot actions. Keep
    // these two adapters isolated so older versions still load the limits.
    private fun showUsage(text: String) {
        try {
            val rows = LunaSettingsLoader.SettingsData
            val i = rows.indexOfFirst { it.modID == MOD_ID && it.fieldID == "console_storageUsage" }
            if (i >= 0) rows[i] = rows[i].copy(defaultValue = text)
        } catch (_: LinkageError) {
            // The CSV fallback points to the history storage command.
        }
    }

    // Save All reuses both the current tab's buttons and pending edits on other tabs.
    // Reset both sources so a later save cannot replay a destructive action.
    internal fun resetPendingCleanup(ids: Set<String>) {
        for (change in LunaSettingsUISettingsPanel.changedSettings) {
            if (change.modID == MOD_ID && change.fieldID in ids) change.data = false
        }
        for (button in LunaSettingsUISettingsPanel.addedElements) {
            if (button !is LunaUIButton) continue
            val key = button.key as? LunaSettingsData ?: continue
            if (key.modID == MOD_ID && key.fieldID in ids) button.value = false
        }
    }

    private fun consumeCleanup(): Set<String> {
        val actions = mapOf("console_clearHistory" to EditorStorage.HISTORY,
            "console_clearPredictions" to EditorStorage.PREDICTIONS, "console_clearDrafts" to EditorStorage.DRAFTS)
        val requested = actions.filterKeys { LunaSettings.getBoolean(MOD_ID, it) == true }
        if (requested.isEmpty()) return emptySet()
        try {
            val config = checkNotNull(LunaSettingsLoader.Settings[MOD_ID])
            for (id in requested.keys) config.put(id, false)
            // Disarm before clearing so a failed settings write cannot repeat deletion.
            config.save()
            resetPendingCleanup(requested.keys)
            return requested.values.toSet()
        } catch (_: Exception) {
            Console.showMessage("Could not reset cleanup options. No cleanup was performed.")
        } catch (_: LinkageError) {
            Console.showMessage("This LunaLib version does not support one-time cleanup.")
        }
        return emptySet()
    }

    private fun updateStorage() {
        fun number(key: String, fallback: Int) = LunaSettings.getInt(MOD_ID, "console_$key") ?: fallback
        val limits = StorageLimits(number("historyLimit", 300), number("learnedLimit", 384),
            number("commandKiB", 48), number("draftKiB", 384), number("totalMiB", 6))
        val storage = EditorStorage.shared
        storage.updateUsage = ::showUsage
        storage.configure(limits, LunaSettings.getBoolean(MOD_ID, "console_privateMode") ?: false, consumeCleanup())
    }

    @JvmStatic
    fun update() {

        /*consoleKeybind = LunaSettings.getInt(MOD_ID, "console_openKeybind")!!
        needsHoldCTRL = LunaSettings.getBoolean(MOD_ID, "console_holdCTRL")!!
        needsHoldShift = LunaSettings.getBoolean(MOD_ID, "console_holdSHIFT")!!
        needsHoldAlt = LunaSettings.getBoolean(MOD_ID, "console_holdALT")!!*/

        consoleKeybind = Keystroke(LunaSettings.getInt(MOD_ID, "console_openKeybind")!!,
            LunaSettings.getBoolean(MOD_ID, "console_holdCTRL")!!,
            LunaSettings.getBoolean(MOD_ID, "console_holdALT")!!,
            LunaSettings.getBoolean(MOD_ID, "console_holdSHIFT")!!
        )

        enableBackgroundBlur = LunaSettings.getBoolean(MOD_ID, "console_enableBackgroundBlur")!!
        backgroundDarkening = LunaSettings.getFloat(MOD_ID, "console_backgroundDarkening2")!!
        textInputColor = LunaSettings.getColor(MOD_ID, "console_inputTextColor")!!
        textOutputColor = LunaSettings.getColor(MOD_ID, "console_outputTextColor")!!
        matchColor = LunaSettings.getColor(MOD_ID, "console_matchColor")!!

        enableAutocomplete = LunaSettings.getBoolean(MOD_ID, "console_enableAutocomplete")!!
        intelliSense = LunaSettings.getBoolean(MOD_ID, "console_intelliSense") ?: true
        draftRecovery = LunaSettings.getString(MOD_ID, "console_draftRecovery") ?: "Automatic"
        for (binding in EditorKey.values()) {
            val prefix = "console_editor" + binding.setting
            binding.key = LunaSettings.getInt(MOD_ID, prefix + "Key") ?: binding.defaultKey
            binding.modifier = LunaSettings.getString(MOD_ID, prefix + "Modifier") ?: binding.defaultModifier
        }
        learnCommands = LunaSettings.getBoolean(MOD_ID, "console_learnCommands") ?: true
        fuzzyMatches = LunaSettings.getBoolean(MOD_ID, "console_fuzzyMatches") ?: true
        useContextSensitiveSuggestions = LunaSettings.getBoolean(MOD_ID, "console_contextSensitiveSuggestions")!!
        enableTabCycling = LunaSettings.getBoolean(MOD_ID, "console_enableTabCycling")!!
        maxAutocompletionsCount = LunaSettings.getInt(MOD_ID, "console_autocompletionsCount")!!

        textfieldResizeBehaviour = LunaSettings.getString(MOD_ID, "console_textfieldResizeBehaviour")!!
        showCommandInfo = LunaSettings.getBoolean(MOD_ID, "console_showCommandInfo")!!
        showCompileErrors = LunaSettings.getBoolean(MOD_ID, "console_showCompileErrors")!!
        useRuncodeHighlighting = LunaSettings.getBoolean(MOD_ID, "console_syntaxHighlightRuncode")!!

        showRAMandVRAMusage = LunaSettings.getBoolean(MOD_ID, "console_showRAMAndVram")!!
        updateStorage()
    }

}
