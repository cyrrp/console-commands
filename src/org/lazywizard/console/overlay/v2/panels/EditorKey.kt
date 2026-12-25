package org.lazywizard.console.overlay.v2.panels

import com.fs.starfarer.api.input.InputEventAPI
import org.lwjgl.input.Keyboard

/** Match exact chords. Defaults also work when LunaLib is absent. */
internal enum class EditorKey(val setting: String, val defaultKey: Int, val defaultModifier: String) {
    PICK("Picker", Keyboard.KEY_P, "Ctrl"),
    INSPECT("Inspector", Keyboard.KEY_I, "Ctrl"),
    SEARCH("Search", Keyboard.KEY_R, "Ctrl"),
    SUGGEST("Suggest", Keyboard.KEY_SPACE, "Ctrl"),
    COMPLETE("Complete", Keyboard.KEY_TAB, "None"),
    RESTORE("Restore", Keyboard.KEY_D, "Ctrl+Shift"),
    OLDER("Older", Keyboard.KEY_UP, "Alt"),
    NEWER("Newer", Keyboard.KEY_DOWN, "Alt"),
    ACCEPT("Accept", Keyboard.KEY_RIGHT, "None"),
    WORD("Word", Keyboard.KEY_RIGHT, "Ctrl");

    var key = defaultKey
    var modifier = defaultModifier
    fun matches(event: InputEventAPI) = key != 0 && key == event.eventValue &&
        event.isCtrlDown == modifier.contains("Ctrl") && event.isAltDown == modifier.contains("Alt") &&
        event.isShiftDown == modifier.contains("Shift")

    fun label(): String = if (key == 0) "Unbound" else
        (if (modifier == "None") "" else "$modifier+") + Keyboard.getKeyName(key)
}
