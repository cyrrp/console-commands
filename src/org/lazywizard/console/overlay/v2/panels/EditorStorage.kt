package org.lazywizard.console.overlay.v2.panels

import org.json.JSONArray
import org.json.JSONObject
import org.lazywizard.console.BaseCommand.CommandContext
import org.lazywizard.console.Console

internal class StorageLimits(history: Int = 300, learned: Int = 384, commandKiB: Int = 48,
                            draftKiB: Int = 384, totalMiB: Int = 6) {
    val history = history.coerceIn(1, 1500)
    val learned = learned.coerceIn(1, 1500)
    val commandKiB = commandKiB.coerceIn(1, 192)
    val draftKiB = draftKiB.coerceIn(1, 1536)
    val totalMiB = totalMiB.coerceIn(1, 24)

    fun fitsCommand(text: String) = fits(text, commandKiB)
    fun fitsDraft(text: String) = fits(text, draftKiB)

    // Count the stored UTF-8 payload, including JSON escapes but excluding the quotes.
    private fun fits(text: String, kib: Int) = text.length <= kib * 1024 &&
        JSONObject.quote(text).toByteArray().size <= kib * 1024 + 2
}

/** The three files are shared across saves. Only this class writes editor data. */
internal class EditorStorage(
    private val files: EditorFiles,
    private val notify: (String) -> Unit
) {
    companion object {
        const val HISTORY = "config/lw_console_command_history.json"
        const val PREDICTIONS = "config/lw_console_predictions.json"
        const val DRAFTS = "config/lw_console_drafts.json"
        const val KEY = "commandHistory"
        private val contexts = listOf("campaign", "combat", "menu")
        val shared = EditorStorage(EditorFiles.game()) { Console.showMessage(it) }
    }

    private fun group(context: CommandContext) = when {
        context.isInCombat -> "combat"
        context.isInCampaign -> "campaign"
        else -> "menu"
    }

    var limits = StorageLimits()
        private set
    var privateMode = false
        private set
    var initialized = false
        private set
    var updateUsage: (String) -> Unit = {}
    var history = ArrayList<String>()
    private var groups = contexts.associateWith { CompletionMemory(limits) }
    private var drafts = JSONObject()
    private val cleaned = mutableSetOf<String>()
    private val sizes = mutableMapOf<String, Int>()
    private val unreadable = mutableSetOf<String>()
    fun memory(context: CommandContext) = groups.getValue(group(context))

    fun usage(): String {
        fun size(path: String) = if (path in unreadable) "unavailable" else "${sizes[path] ?: 0} B"
        return "History ${size(HISTORY)}   Predictions ${size(PREDICTIONS)}   Drafts ${size(DRAFTS)}" +
            "\nHistory and predictions share ${limits.totalMiB} MiB. Drafts have separate limits." +
            if (privateMode) " Private mode is on." else ""
    }

    private fun load(path: String): JSONObject {
        try {
            val text = files.load(path)
            if (!privateMode && path !in cleaned) {
                files.cleanup(path)
                cleaned.add(path)
            }
            sizes[path] = text.toByteArray().size + files.overhead(path)
            return if (privateMode || text.isBlank()) JSONObject() else JSONObject(text)
        } catch (_: Exception) {
            unreadable.add(path)
            notify("Unable to read $path. Leaving the original file alone.")
            return JSONObject()
        }
    }

    fun configure(options: StorageLimits, privateMode: Boolean, clear: Set<String> = emptySet()) {
        limits = options
        this.privateMode = privateMode
        initialized = true
        history.clear()
        groups = contexts.associateWith { CompletionMemory(limits) }
        drafts = JSONObject()
        unreadable.clear()
        for (path in clear) {
            require(path == HISTORY || path == PREDICTIONS || path == DRAFTS)
            if (save(path, "{}")) notify("Cleared $path.")
        }
        val commands = load(HISTORY).optJSONArray(KEY) ?: JSONArray()
        val learned = load(PREDICTIONS)
        val saved = load(DRAFTS)
        if (!privateMode) {
            for (i in 0 until commands.length()) {
                val line = commands.opt(i) as? String ?: continue
                if (line.isNotBlank() && limits.fitsCommand(line)) history.add(line)
                if (history.size >= limits.history) break
            }
            var prune = commands.length() != history.size
            for ((key, memory) in groups) {
                val rows = learned.optJSONArray(key)
                memory.load(rows)
                if ((rows?.length() ?: 0) != memory.history.size) prune = true
                val entry = saved.optJSONObject(key) ?: continue
                val text = entry.opt("text") as? String ?: continue
                if (limits.fitsDraft(text)) putDraft(key, text, entry.optInt("cursor", text.length))
            }
            if (prune || sharedBytes() > budget) persistCommands()
            if (drafts.length() != saved.length() && DRAFTS !in unreadable) {
                notify("Skipped invalid or oversized drafts. Remaining drafts were kept whole.")
                save(DRAFTS, drafts.toString())
            }
        }
        updateUsage(usage())
    }

    private fun putDraft(key: String, text: String, cursor: Int) {
        drafts.put(key, JSONObject().put("text", text).put("cursor", cursor.coerceIn(0, text.length)))
    }

    fun saveDraft(context: CommandContext, editor: CommandEditor?) {
        if (privateMode || DRAFTS in unreadable) return
        val key = group(context)
        if (editor == null || editor.text.isEmpty()) {
            if (drafts.remove(key) == null) return
        } else {
            if (!limits.fitsDraft(editor.text)) {
                notify("Draft exceeds ${limits.draftKiB} KiB. Skipped saving it and kept any previous draft.")
                return
            }
            putDraft(key, editor.text, editor.cursor)
        }
        save(DRAFTS, drafts.toString())
        updateUsage(usage())
    }

    fun recover(context: CommandContext, editor: CommandEditor, manual: Boolean): Boolean {
        if (privateMode) return false
        val saved = drafts.optJSONObject(group(context)) ?: return false
        val text = saved.getString("text")
        val cursor = saved.getInt("cursor")
        if (manual) {
            editor.replace(text, 0, editor.text.length)
            editor.move(cursor)
        } else editor.load(text, cursor)
        return true
    }

    fun record(context: CommandContext, command: String, successful: String?, maxHistory: Int = limits.history) {
        if (privateMode || command.isBlank() || command.startsWith("history", true)) return
        if (!limits.fitsCommand(command)) {
            notify("Command exceeds ${limits.commandKiB} KiB. Skipped history and learning.")
            return
        }
        if (history.firstOrNull()?.trim() != command.trim()) {
            history.add(0, command)
            while (history.size > maxHistory.coerceIn(1, limits.history)) history.removeLast()
        } else if (successful == null) return
        if (successful != null) memory(context).remember(successful)
        persistCommands()
        updateUsage(usage())
    }

    private val budget get() = limits.totalMiB * 1024 * 1024
    private fun sharedBytes() = (sizes[HISTORY] ?: 0).toLong() + (sizes[PREDICTIONS] ?: 0)

    // Each list is newest first. Drop the oldest item in the largest list until
    // both complete JSON documents fit, counting commas, escapes and metadata.
    private class Bucket(val rows: List<String>) {
        var count = rows.size
        var bytes = rows.sumOf { it.toByteArray().size + 1 }
        fun evict() { bytes -= rows[--count].toByteArray().size + 1 }
        fun json() = rows.subList(0, count).joinToString(",", "[", "]")
    }

    private fun persistCommands() {
        if (HISTORY in unreadable || PREDICTIONS in unreadable) return
        val commands = Bucket(history.map { JSONObject.quote(it) })
        val learned = groups.mapValues { (_, memory) -> Bucket(memory.encodedRows()) }
        val buckets = learned.values + commands
        fun historyJson() = "{\"$KEY\":${commands.json()}}"
        fun predictionJson() = learned.entries.joinToString(",", "{", "}") { (key, bucket) ->
            "\"$key\":${bucket.json()}"
        }
        // Document framing and both file manifests fit in 128 ASCII bytes. Each nonempty
        // bucket also reserves one extra comma, so trimming is conservative.
        while (buckets.sumOf { it.bytes } + 128 > budget) buckets.maxBy { it.bytes }.evict()
        history.subList(commands.count, history.size).clear()
        for ((key, bucket) in learned) groups.getValue(key).keepNewest(bucket.count)
        val h = historyJson()
        val p = predictionJson()
        check(h.toByteArray().size + p.toByteArray().size <= budget)
        // Write the shrinking file first. If it fails, do not grow the other file.
        if (h.toByteArray().size <= (sizes[HISTORY] ?: 0)) {
            if (save(HISTORY, h)) save(PREDICTIONS, p)
        } else if (save(PREDICTIONS, p)) save(HISTORY, h)
    }

    private fun save(path: String, text: String): Boolean {
        return try {
            files.save(path, text)
            sizes[path] = text.toByteArray().size + files.overhead(path)
            true
        } catch (_: Exception) {
            notify("Could not save $path. Check available disk space and permissions.")
            false
        }
    }
}
