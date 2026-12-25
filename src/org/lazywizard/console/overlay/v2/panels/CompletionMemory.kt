package org.lazywizard.console.overlay.v2.panels

import com.fs.starfarer.api.Global
import org.json.JSONArray
import org.lazywizard.console.BaseCommand.CommandContext
import org.lazywizard.console.BaseCommand.CommandResult
import org.lazywizard.console.CommandListener
import org.lazywizard.lazylib.JSONUtils
import java.util.TreeSet
import kotlin.math.ln

/** Observes the result of a direct panel submission without intercepting it. */
class CompletionListener : CommandListener {
    private var result: String? = null

    override fun onPreExecute(command: String, args: String, context: CommandContext, alreadyIntercepted: Boolean) = false
    override fun execute(command: String, args: String, context: CommandContext) = CommandResult.ERROR
    override fun onPostExecute(command: String, args: String, result: CommandResult, context: CommandContext,
                               interceptedBy: CommandListener?) {
        this.result = if (result == CommandResult.SUCCESS) command else null
    }

    internal fun observe(line: String, separator: String, submit: () -> Unit): Boolean {
        result = null
        submit()
        val name = line.substringBefore(' ')
        return name.equals(result, ignoreCase = true) && !name.equals("history", true) &&
            (name.equals("runcode", true) || separator !in line)
    }
}

internal class CompletionMemory {
    private class Entry(val line: String, val count: Int) {
        val name = line.substringBefore(' ')
        val code = name.equals("runcode", true)
        val tokens = if (code) listOf(name) else line.split(Regex("\\s+"))
        // Index lines and common Java expressions once, never call a compiler for predictions.
        val snippets = if (code) line.substringAfter(' ').split('\n', ';').map { it.trim() }
            .filter { it.length >= 3 } else emptyList()
    }

    private val entries = mutableListOf<Entry>()
    val history get() = entries.map { it.line }

    fun remember(line: String) {
        if (line.isBlank() || line.length > 4096) return
        val old = entries.find { it.line == line }
        if (old != null) entries.remove(old)
        entries.add(0, Entry(line, ((old?.count ?: 0) + 1).coerceAtMost(10000)))
        if (entries.size > 128) entries.removeLast()
    }

    fun save(): JSONArray = JSONArray().also { rows ->
        for (entry in entries) rows.put(JSONArray().put(entry.line).put(entry.count))
    }

    fun load(rows: JSONArray?) {
        entries.clear()
        if (rows == null) return
        for (i in 0 until minOf(128, rows.length())) {
            val row = rows.optJSONArray(i) ?: continue
            val line = row.opt(0) as? String ?: continue
            if (line.isNotBlank() && line.length <= 4096)
                entries.add(Entry(line, row.optInt(1, 1).coerceIn(1, 10000)))
        }
    }

    // Recency is measured in distinct commands, so long breaks between sessions have no cost.
    private fun weight(index: Int, entry: Entry) = ln(1.0 + entry.count) + 1.0 / (1 + index * 0.25)

    fun prediction(prefix: String): String {
        if (prefix.isBlank() || prefix.length > 4096) return ""
        val commandLength = prefix.substringBefore(' ').length
        var best = ""
        var score = 0.0
        val fragment = if (prefix.startsWith("runcode ", true))
            prefix.substringAfter(' ').substringAfterLast('\n').substringAfterLast(';').trimStart() else ""
        for ((i, entry) in entries.withIndex()) {
            val line = entry.line
            if (line.length > prefix.length && entry.name.regionMatches(0, prefix, 0, commandLength, true) &&
                line.regionMatches(commandLength, prefix, commandLength, prefix.length - commandLength)) {
                val rank = weight(i, entry)
                if (rank > score) {
                    score = rank
                    best = line.substring(prefix.length)
                }
            }
        }
        if (best.isNotEmpty() || fragment.length < 3) return best
        // Reuse a statement even if the earlier statements in this RunCode draft differ.
        for ((i, entry) in entries.withIndex()) {
            val match = entry.snippets.find { it.length > fragment.length && it.startsWith(fragment) } ?: continue
            val rank = weight(i, entry)
            if (rank > score) {
                score = rank
                best = match.substring(fragment.length)
            }
        }
        return best
    }

    /** Score only candidates provided by the game for this command and argument position. */
    fun boosts(previous: List<String>): Map<String, Double> {
        val scores = mutableMapOf<String, Double>()
        for ((i, entry) in entries.withIndex()) {
            val tokens = entry.tokens
            if (tokens.size <= previous.size) continue
            if (previous.isNotEmpty() && !tokens.first().equals(previous.first(), true)) continue
            val exactContext = previous.indices.all { tokens[it].equals(previous[it], true) }
            val key = tokens[previous.size].lowercase()
            val boost = weight(i, entry) * if (exactContext) 1.0 else 0.25
            scores[key] = (scores[key] ?: 0.0) + boost
        }
        return scores
    }

    companion object {
        private data class Match(val value: String, val kind: Int, val boost: Double, val cost: Int)
        // The panel renders bottom-up and selects the last item first.
        fun rank(options: List<String>, word: String, boosts: Map<String, Double>,
                 fuzzy: Boolean, limit: Int): List<String> {
            if (limit <= 0) return emptyList()
            val query = word.lowercase()
            // Keep only the best visible rows even when a mod supplies thousands of IDs.
            val order = compareByDescending<Match> { it.kind }.thenByDescending { it.boost }
                .thenBy { it.cost }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.value }.thenBy { it.value }
            val matches = TreeSet(order)
            for (value in options) {
                val key = value.lowercase()
                val at = key.indexOf(query)
                var cost = 0
                val kind = when {
                    key == query -> 3
                    at == 0 -> 2
                    at > 0 -> { cost = at; 1 }
                    fuzzy && query.length >= 2 -> {
                        var next = 0
                        for (char in query) {
                            next = key.indexOf(char, next) + 1
                            if (next == 0) break
                        }
                        if (next == 0) continue
                        cost = next - query.length
                        0
                    }
                    else -> continue
                }
                val candidate = Match(value, kind, boosts[key] ?: 0.0, cost)
                if (matches.size < limit || order.compare(candidate, matches.last()) < 0) {
                    matches.add(candidate)
                    if (matches.size > limit) matches.pollLast()
                }
            }
            return matches.descendingSet().map { it.value }
        }

        fun nextWord(suffix: String): String {
            val first = suffix.indexOfFirst { !it.isWhitespace() }
            if (first < 0) return suffix
            val space = suffix.indexOfAny(charArrayOf(' ', '\n', '\t'), first)
            return if (space < 0) suffix else suffix.substring(0, space)
        }
    }
}

internal object CompletionStore {
    private const val PATH = "config/lw_console_predictions.json"
    private val groups = listOf("campaign", "combat", "menu").associateWith { CompletionMemory() }
    private var file: JSONUtils.CommonDataJSONObject? = null

    fun forContext(context: CommandContext) = groups.getValue(when {
        context.isInCombat -> "combat"
        context.isInCampaign -> "campaign"
        else -> "menu"
    })

    fun load() {
        try {
            val data = JSONUtils.loadCommonJSON(PATH)
            for ((key, memory) in groups) memory.load(data.optJSONArray(key))
            file = data
        } catch (e: Exception) {
            Global.getLogger(CompletionStore::class.java).warn("Console learning will be session-only", e)
        }
    }

    fun remember(context: CommandContext, line: String) {
        forContext(context).remember(line)
        val data = file ?: return
        try {
            for ((key, memory) in groups) data.put(key, memory.save())
            data.save()
        } catch (e: Exception) {
            file = null
            Global.getLogger(CompletionStore::class.java).warn("Could not save console predictions", e)
        }
    }
}

/** Search keeps the original editor intact, including selection and undo state. */
internal class CompletionSearch(val original: CommandEditor, private val history: List<String>) {
    private var results = history
    private var index = 0
    val current get() = results.getOrNull(index)

    fun filter(query: String) {
        results = history.filter { it.contains(query, ignoreCase = true) }
        index = 0
    }

    fun cycle(step: Int) {
        if (results.isNotEmpty()) index = (index + step + results.size) % results.size
    }

    fun label(): String {
        val match = current?.replace('\n', ' ')?.let { if (it.length > 200) it.take(197) + "..." else it }
        val preview = if (match == null) "No matches" else "${index + 1}/${results.size}  $match"
        return "History search    ${EditorKey.SEARCH.label()} older    Down newer    Enter edit    Esc cancel\n$preview"
    }
}
