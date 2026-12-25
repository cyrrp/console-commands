# Console Commands (Editor Fork)

These defaults apply to the modern overlay. See the [installation and build instructions](README.md) to get started.

## LunaLib settings

Console Commands already supports LunaLib for appearance and the opening shortcut. This fork adds RunCode IntelliSense, learning, fuzzy matching, draft recovery and a **Hotkeys** tab. Defaults work without LunaLib. The legacy overlay has its own settings.

Each editor shortcut has a key and an exact modifier combination. Choose None, Ctrl, Alt, Shift or a pair of modifiers. Use distinct combinations and avoid bare letters you need for typing. Enter and Esc are reserved. Standard editing shortcuts and navigation inside the picker keep their usual keys.

| Action | Default |
| --- | --- |
| Entity picker / Inspector | Ctrl+P / Ctrl+I |
| History search / Show suggestions | Ctrl+R / Ctrl+Space |
| Accept suggestion / Restore draft | Tab / Ctrl+Shift+D |
| Older / Newer history | Alt+Up / Alt+Down |
| Accept prediction / Accept predicted word | Right / Ctrl+Right |

Suggestions, help and compile errors appear above the input. Only typing or accepting more lines expands the input box.

## RunCode IntelliSense

Type `runcode Global.getSector().getPlayerFl` and press **Tab** to insert `getPlayerFleet()`. Type another dot to see members of `CampaignFleetAPI`. **Ctrl+Space** asks for suggestions at the caret, **Up/Down** selects a signature and **Esc** dismisses the menu. For methods that take arguments, Tab puts the caret inside the parentheses.

The bundled index contains public API names, field types, method parameters and return types. Try `runcode $sector.getPlayerFl`, `runcode Factions.HEG` or `runcode ShipAPI ship = null; ship.getHullSp`. The last example is for editing only.

Suggestions use the bundled imports, recognized macros, simple local declarations and call chains. Overloads are matched by argument count. Complex generics, casts, new imports and mod-specific APIs may yield incomplete or ambiguous results. Looking up signatures never runs the draft. The separate compilation preview can still report Java errors.

## Draft recovery

**Automatic** saves unfinished text and the caret when you close the console and restores both the next time it opens. **Manual** starts with a blank editor. Press **Ctrl+Shift+D** to recover the saved draft and **Ctrl+Z** to undo that replacement. Submitting clears the saved draft when recovery is enabled. Closing with empty input clears it in Automatic mode. This is a close-time save, so a crash can lose your latest edits.

Campaign, combat and menu contexts each have one slot shared across saves. **Off** stops saving and restoring. Use the Storage tab to remove existing drafts.

## Picker and inspector

**Ctrl+P** opens the ID picker. Search by display name, internal ID, type or source mod. You can combine words, such as a weapon name and part of the mod name. The catalog comes from loaded ship hulls, weapons, commodities, special items and hullmods. The right side previews a sprite when one is available and the field is wide enough. A missing source is labeled “Base game / unknown”.

For example, type `addship par 5`, put the caret after `par` and press Ctrl+P. The picker starts on Ships with `par` in the search box. Choose Paragon and press Enter to get `addship paragon 5` ready for editing. For variant IDs, use the normal AddShip suggestions with Ctrl+Space.

**Ctrl+I** opens the inspector. Use Tab to switch between the available targets.

- In campaign, hover over a map object **before opening the console**. The inspector also checks the open market, interaction target, plotted destination and player fleet. It shows available entity, market, faction, location, planet type and flagship IDs.
- In combat, target a ship before opening the console. The inspector shows the target and your ship, with hull, variant, fleet member and combat IDs where available, plus hull and flux percentages.

| Keys in either view | Action |
| --- | --- |
| Type or paste | Filter results immediately |
| Tab / Shift+Tab | Next / previous category or target |
| Up / Down, Page Up / Page Down | Move by row or six rows |
| Ctrl+C | Copy the highlighted ID to the system clipboard |
| Enter | Insert the ID into your draft and leave the browser |
| Esc | Cancel and return to the original draft |

Insertion replaces the selection or inserts at the caret. For recognized commands such as `AddShip` and `AddWeapon`, it can also complete the first ID under the caret or add a separating space after the command name. Ctrl+Z undoes insertion. Enter in the picker or inspector never submits the command.

## Smart completion

After you successfully run `addship paragon 5`, typing `adds` in the same context can show `hip paragon 5` in gray. Press Right to accept it or Ctrl+Right to finish just the current word. Continue typing to ignore it. Only the text you have entered or accepted runs when you press Enter. Long previews stop at the edge of the current line with an ellipsis. Right inserts the whole continuation. Ctrl+Z undoes the insertion.

- **Ctrl+Space** opens available choices, even from empty input or after a space. For example, type `addship ` and press Ctrl+Space to browse hull and variant IDs. Providers determine which arguments have choices.
- **Tab** completes a dropdown choice. Try `adsh` for `AddShip`. The list prefers exact matches, then prefixes, substrings and finally letters in order. Within each group it favors frequent and recent successes, including IDs used with the same command and argument position.
- **Ctrl+R** opens incremental history search. Type any substring. Ctrl+R or Up cycles older matches and Down cycles back. Enter or Tab loads a match for editing. Esc cancels and restores your draft. Search includes ordinary history (including failed attempts) and additional learned entries for the current context.
- **RunCode inline prediction** reuses successful commands and can finish a previously used statement after three matching characters, even after a different earlier statement. It matches case in Java expressions. It does not inspect live Java objects or execute suggestions.

### Local data and settings

Learning starts with new successful submissions. Existing history has no result or context information. Campaign, combat and main menu have separate lists, shared across saves on this installation. Each remembers successful commands with use counts and recency order. The learner skips history lookups, multi-command chains and submissions without a matching success notification. Commands and RunCode text are stored locally in plain text. No external service is involved.

Under Console Commands in LunaLib, **Learn successful commands** toggles learning, learned ranking and inline previews. **Fuzzy matching** toggles subsequence matching. Both default to on. Disabling **Enable autocomplete & suggestions** also disables learning. The normal history still works. To reset learning separately, use **Clear learned predictions** on the Storage tab.

## Storage and private mode

Open **LunaLib → Console Commands (Editor Fork) → Storage** to see sizes and adjust limits. Type `history storage` in the console for the same usage information, even without LunaLib.

| Limit | Default | Maximum |
| --- | ---: | ---: |
| Shared command history | 300 entries | 1,500 entries |
| Learned commands per context | 384 entries | 1,500 entries |
| Saved command | 48 KiB | 192 KiB |
| Saved draft per context | 384 KiB | 1,536 KiB |
| History and predictions combined | 6 MiB | 24 MiB |

Campaign, combat and menu each have one draft and one learned list. The three draft slots add up to 1.125 MiB by default or 4.5 MiB at maximum, plus a small amount of JSON metadata. These limits apply across all saves on the installation. The bundled IntelliSense index, aliases, settings and game logs are separate.

Sizes count UTF-8 bytes including JSON escaping. Commands that exceed the saved command limit still run in full. The console skips storing them and displays a notice. Closing with an oversized draft preserves the previous saved draft. Lowering limits can remove existing oversized entries and drafts. When the shared budget fills, the console drops the oldest entry from the largest list until the data fits. It never saves partial code.

**Private mode** hides history, disables learned suggestions and draft recovery, and stops new entries from being saved. It suppresses the console's normal command echo. Previously saved data becomes available again when you turn private mode off. The game, command output, errors and other mods can still log information.

**Cleanup** affects all saves. Select any combination of **Clear command history**, **Clear learned predictions** and **Clear saved drafts**, then save settings. The checkboxes reset after use. Clear both history and predictions to remove commands from both sources of Ctrl+R results. Cleanup works even in private mode.

The editor reads version 4.1.0 data automatically and applies the current limits. Files live under `saves/common/config/` with the prefixes `lw_console_command_history`, `lw_console_predictions` and `lw_console_drafts`. Large files use numbered parts because Starsector limits individual writes. If you back up or remove data manually, close the game and include every file with the corresponding prefix. A write can briefly use extra space while the previous parts are retained for recovery.

## Keys

| Keys | Action |
| --- | --- |
| Ctrl+Backspace with the console closed | Open the console using the default binding |
| Left / Right | Move one character |
| Ctrl+Left / Right | Move to the beginning of the previous word or the end of the next word |
| Home / End | Go to the start or end of the logical line, including any wrapped portions |
| Ctrl+Home / End | Go to the start or end of the entire command |
| Up / Down | Move by screen row in multiline or wrapped input. For one line, browse suggestions or command history |
| Alt+Up / Down | Browse history even when suggestions are visible or input spans several lines |
| Shift with movement keys | Extend the selection |
| Backspace / Delete | Delete the selection or one character to the left or right |
| Ctrl+Backspace / Ctrl+Delete | Delete the selection or one word to the left or right |
| Ctrl+A / C / X / V | Select all, copy selection, cut selection, paste |
| Ctrl+Z / Ctrl+Y or Ctrl+Shift+Z | Undo / redo, up to 100 edits in the current draft |
| Tab | Complete the current suggestion. Repeated Tab cycles if enabled in LunaLib |
| Shift+Enter / Enter | Insert a line break / submit |
| Esc | Close the console |

For example, pressing Ctrl+Backspace after `wolf` in `addship wolf 20` keeps `addship ` and ` 20`. Underscores belong to words, so an ID such as `heavy_machinery` is one word. Punctuation forms separate groups in code. Shift+Backspace acts like Backspace. Use Ctrl+A then Backspace to deliberately clear the command.

History recall preserves exact text. Return to your draft with Alt+Down before editing a recalled entry to recover your caret, selection and undo history. Editing a recalled entry makes it the current draft. Ordinary command suggestions apply to the last token of a single logical line. RunCode IntelliSense follows the caret. Undo affects input only and cannot reverse an executed command.
