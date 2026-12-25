package org.lazywizard.console.overlay.v2.panels

import com.fs.starfarer.api.Global
import org.json.JSONObject
import org.lazywizard.console.BaseCommand.CommandContext
import org.lazywizard.lazylib.JSONUtils

/** Each context has one recoverable draft. Only the text and caret leave the editor. */
internal object EditorDrafts {
    private const val PATH = "config/lw_console_drafts.json"
    private var data: JSONObject = JSONObject()

    private fun group(context: CommandContext) = when {
        context.isInCombat -> "combat"
        context.isInCampaign -> "campaign"
        else -> "menu"
    }

    fun load() {
        try {
            data = JSONUtils.loadCommonJSON(PATH)
        } catch (e: Exception) {
            Global.getLogger(EditorDrafts::class.java).warn("Drafts will be session-only", e)
        }
    }

    fun save(context: CommandContext, editor: CommandEditor?) {
        val key = group(context)
        try {
            if (editor == null || editor.text.isEmpty()) {
                if (!data.has(key)) return
                data.remove(key)
            } else {
                data.put(key, JSONObject().put("text", editor.text).put("cursor", editor.cursor))
            }
            (data as? JSONUtils.CommonDataJSONObject)?.save()
        } catch (e: Exception) {
            Global.getLogger(EditorDrafts::class.java).warn("Could not save console draft", e)
        }
    }

    fun recover(context: CommandContext, editor: CommandEditor, manual: Boolean): Boolean {
        val saved = data.optJSONObject(group(context)) ?: return false
        val text = saved.opt("text") as? String ?: return false
        val cursor = saved.optInt("cursor", text.length)
        if (manual) {
            editor.replace(text, 0, editor.text.length)
            editor.move(cursor)
        } else editor.load(text, cursor)
        return true
    }
}
