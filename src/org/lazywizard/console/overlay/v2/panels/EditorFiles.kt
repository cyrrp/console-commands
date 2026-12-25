package org.lazywizard.console.overlay.v2.panels

import com.fs.starfarer.api.Global
import org.json.JSONObject
import java.io.IOException

/** Starsector limits writeTextFileToCommon to 1 MB. Keep small files in the
 * 4.1 format. For larger payloads commit a short manifest after all parts.
 * Alternating banks keep the previous data readable if a part write fails. */
internal class EditorFiles(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
    private val delete: (String) -> Unit
) {
    companion object {
        const val PART_BYTES = 900_000
        private const val MAX_PARTS = 32
        fun game() = EditorFiles(
            { path -> Global.getSettings().let { if (it.fileExistsInCommon(path)) it.readTextFileFromCommon(path) else null } },
            { path, text -> Global.getSettings().writeTextFileToCommon(path, text) },
            { path -> Global.getSettings().let { if (it.fileExistsInCommon(path)) it.deleteTextFileFromCommon(path) } }
        )
    }

    private data class Parts(val bank: Int, val count: Int) {
        fun path(base: String, index: Int) = "${base.removeSuffix(".json")}_${bank}_$index.part"
        fun manifest() = "{\"parts\":$count,\"bank\":$bank}"
    }

    private fun parts(text: String?): Parts? {
        if (text == null || !text.startsWith("{\"parts\":")) return null
        val json = JSONObject(text)
        val result = Parts(json.getInt("bank"), json.getInt("parts"))
        require(result.count in 1..MAX_PARTS && result.bank in 0..1)
        return result
    }

    private val headers = mutableMapOf<String, Int>()
    fun overhead(path: String) = headers[path] ?: 0

    // A hard stop during a write may leave an inactive bank. Only touch
    // names reserved for this file, and never sweep during private use.
    fun cleanup(path: String) {
        val active = parts(read(path))
        for (bank in 0..1) {
            val first = if (active?.bank == bank) active.count else 0
            val bankFiles = Parts(bank, MAX_PARTS)
            for (i in first until MAX_PARTS) delete(bankFiles.path(path, i))
        }
    }

    fun load(path: String): String {
        val content = read(path).orEmpty()
        val parts = parts(content)
        headers[path] = if (parts == null) 0 else content.toByteArray().size
        if (parts == null) return content
        return buildString {
            repeat(parts.count) { i ->
                val part = read(parts.path(path, i)) ?: throw IOException("Missing editor data part")
                append(part.trimEnd('\n', '\r'))
            }
        }
    }

    private fun remove(path: String, parts: Parts) {
        repeat(parts.count) { delete(parts.path(path, it)) }
    }

    fun save(path: String, text: String) {
        val previous = if (text == "{}") null else parts(read(path))
        val bytes = text.toByteArray()
        if (bytes.size <= PART_BYTES) {
            write(path, text)
            headers[path] = 0
        } else {
            var start = 0
            var count = 0
            val bank = 1 - (previous?.bank ?: 1)
            try {
                while (start < bytes.size) {
                    var end = minOf(start + PART_BYTES, bytes.size)
                    // UTF-8 continuation bytes cannot start a part.
                    while (end < bytes.size && bytes[end].toInt() and 0xc0 == 0x80) end--
                    require(count < MAX_PARTS)
                    val target = Parts(bank, count).path(path, count++)
                    write(target, String(bytes, start, end - start, Charsets.UTF_8))
                    start = end
                }
                val header = Parts(bank, count).manifest()
                write(path, header)
                headers[path] = header.length
            } catch (e: Exception) {
                remove(path, Parts(bank, count))
                throw e
            }
        }
        if (text == "{}") cleanup(path) else if (previous != null) remove(path, previous)
    }
}
