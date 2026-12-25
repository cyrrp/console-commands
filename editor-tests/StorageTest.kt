package org.lazywizard.console.overlay.v2.panels

import lunalib.backend.ui.settings.ChangedSetting
import lunalib.backend.ui.settings.LunaSettingsUISettingsPanel
import org.json.JSONArray
import org.json.JSONObject
import org.lazywizard.console.BaseCommand.CommandContext
import org.lazywizard.console.overlay.v2.settings.ConsoleV2Settings
import java.io.IOException

fun checkStorage() {
    val pending = LunaSettingsUISettingsPanel.changedSettings
    val edits = listOf(ChangedSetting("lw_console", "console_clearHistory", true),
        ChangedSetting("lw_console", "console_privateMode", true),
        ChangedSetting("other_mod", "console_clearHistory", true))
    pending.addAll(edits)
    try {
        ConsoleV2Settings.resetPendingCleanup(setOf("console_clearHistory"))
        check(edits.map { it.data } == listOf(false, true, true))
    } finally {
        pending.removeAll(edits)
    }

    val defaults = StorageLimits()
    check(defaults.history == 300 && defaults.learned == 384 && defaults.commandKiB == 48 &&
        defaults.draftKiB == 384 && defaults.totalMiB == 6)
    val max = StorageLimits(2000, 2000, 2000, 2000, 2000)
    check(max.history == 1500 && max.learned == 1500 && max.commandKiB == 192 &&
        max.draftKiB == 1536 && max.totalMiB == 24)
    val small = StorageLimits(3, 2, 1, 1, 1)
    check(small.fitsCommand("x".repeat(1024)) && !small.fitsCommand("x".repeat(1025)))
    check(small.fitsCommand("😀".repeat(256)) && !small.fitsCommand("😀".repeat(257)))
    check(!small.fitsDraft("\n".repeat(513)) && !small.fitsDraft("\"".repeat(513)))

    val campaign = CommandContext.CAMPAIGN_MAP
    val combat = CommandContext.COMBAT_MISSION
    val disk = mutableMapOf<String, String>()
    val notices = mutableListOf<String>()
    var fail = false
    val files = EditorFiles(disk::get, { path, data ->
        check(data.toByteArray().size <= 900000)
        if (fail && path.endsWith("_1.part")) throw IOException("simulated full disk")
        disk[path] = data
    }, { disk.remove(it) })
    val store = EditorStorage(files, notices::add)
    val history = EditorStorage.HISTORY
    val learning = EditorStorage.PREDICTIONS
    val drafts = EditorStorage.DRAFTS
    val old = JSONArray().put("newest").put("x".repeat(1025)).put("second").put("third").put("fourth")
    disk[history] = JSONObject().put(EditorStorage.KEY, old).toString(3)
    disk["config/lw_console_command_history_1_0.part"] = "stray part"
    store.configure(small, false)
    check(disk.keys.none { it.endsWith(".part") })
    check(store.history == listOf("newest", "second", "third"))
    check(!disk.getValue(history).contains("fourth"))
    repeat(5) { store.record(campaign, "test $it", "test $it") }
    store.record(combat, "test fight", "test fight")
    check(store.history == listOf("test fight", "test 4", "test 3"))
    check(store.memory(campaign).history == listOf("test 4", "test 3"))
    val editor = CommandEditor().apply { load("saved", 1) }
    store.saveDraft(campaign, editor)
    val before = disk.toMap()
    editor.load("字".repeat(400))
    store.saveDraft(campaign, editor)
    store.record(combat, editor.text, editor.text)
    check(notices.size == 2 && before == disk)
    store.configure(small, true)
    store.record(campaign, "secret", "secret")
    editor.load("secret")
    store.saveDraft(campaign, editor)
    store.saveDraft(campaign, null)
    check(!store.recover(campaign, editor, false) && store.history.isEmpty())
    check(store.memory(campaign).history.isEmpty() && before == disk)
    store.configure(small, false, setOf(learning))
    check(store.memory(campaign).history.isEmpty() && store.history.size == 3)
    check(store.recover(campaign, editor, false) && editor.text == "saved" && editor.cursor == 1)
    store.configure(small, true, setOf(history))
    check(disk.getValue(history) == "{}" && disk.getValue(drafts) == before.getValue(drafts))
    store.configure(max, false, setOf(drafts))

    // Stage enough data in each context for multi-file storage, then lower the budget.
    val body = "😀界".repeat(25000)
    repeat(14) {
        val line = "runcode $it $body"
        store.record(if (it % 2 == 0) campaign else combat, line, line)
    }
    val commands = store.history.toList()
    val learned = store.memory(campaign).history
    check(disk.keys.count { it.endsWith(".part") } >= 6)
    store.configure(max, false)
    check(store.history == commands && store.memory(campaign).history == learned)
    editor.load("界".repeat(500000), 80)
    store.saveDraft(campaign, editor)
    val snapshot = disk.toMap()
    fail = true
    store.saveDraft(campaign, CommandEditor().apply { load("x".repeat(1200000)) })
    fail = false
    check(disk == snapshot && notices.last().contains("Could not save"))
    store.configure(StorageLimits(commandKiB = 192, draftKiB = 1536, totalMiB = 1), false)
    val shared = disk.filterKeys { !it.contains("drafts") }.values.sumOf { it.toByteArray().size }
    check(shared in 800000..1048576 && store.history.first() == commands.first())
    check(store.memory(campaign).history.first() == learned.first())
    check(store.recover(campaign, editor, false) && editor.text == "界".repeat(500000) && editor.cursor == 80)
    store.configure(defaults, false, setOf(history, learning, drafts))
    check(disk.keys == setOf(history, learning, drafts) && disk.values.all { it == "{}" })
    check(store.usage().contains("Predictions 2 B"))
    println("Storage limits, Unicode, migration, privacy, cleanup and multi-file recovery passed")
}
