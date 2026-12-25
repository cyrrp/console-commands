# Console Commands (Editor Fork)

[Download the latest ZIP](https://github.com/cyrrp/console-commands/releases/latest/download/ConsoleCommands-Editor.zip) · [Editor guide](EDITOR.md) · [Changelog](changelog.txt)

An unofficial Starsector console with editable multiline input, searchable history, local predictions, an ID picker, a target inspector and RunCode IntelliSense. This fork builds on [Console Commands 4.0.9](https://github.com/LazyWizard/console-commands) by LazyWizard and Lukas04.

## Install

1. Close Starsector. Install LazyLib. LunaLib is optional and enables the settings UI. GraphicsLib is optional for background blur.
2. Move any existing Console Commands folder outside `mods`. This fork keeps the original `lw_console` ID so other mods can register commands. Keep only one copy installed.
3. Extract the release ZIP into `mods`, enable the fork and LazyLib in the launcher, and start the game. This build targets Starsector 0.98.5a with Java 17 or newer.

## Try it

Press **Ctrl+Backspace** to open the console. Once inside, the same shortcut deletes one word. Use **Home**, **End** and the arrow keys to move, **Shift** to select and **Ctrl+Z** to undo an edit. Type `help` to list installed commands.

| To try | Default shortcut |
| --- | --- |
| Find a ship by name or mod after typing `addship ` | Ctrl+P |
| Inspect a hovered campaign object or targeted combat ship | Ctrl+I |
| Search your history as you type | Ctrl+R |
| List suggestions at the caret, including after `runcode Global.getSector().` | Ctrl+Space |
| Insert a suggestion | Tab |
| Accept a learned continuation or its next word | Right or Ctrl+Right |
| Recover your last unfinished command manually | Ctrl+Shift+D |

Use **LunaLib → Console Commands (Editor Fork) → Hotkeys** to rebind ten editor shortcuts. The main settings include the console opening key, draft recovery, learning and RunCode IntelliSense. Editor features require the modern overlay.

Use **LunaLib → Console Commands (Editor Fork) → Storage** to adjust limits, clear saved data or enable private mode. Type `history storage` to see current usage. History and predictions share 6 MiB by default, plus up to 384 KiB per draft in three contexts.

Drafts and submitted commands are stored locally in plain text and shared between saves on the same installation. See the [editor guide](EDITOR.md) for storage paths, controls and limits. Review code before submitting it. RunCode executes Java on your computer.

## Build and test

Place this folder under `mods` next to LazyLib, LunaLib and GraphicsLib. Building requires all three libraries, the game's `starsector-core` directory, Bash, zip, a JDK (tested with 21) and kotlinc (tested with 2.4.0). Run `./build-editor.sh` from this folder.

The script indexes public API signatures from the installed game, compiles the changed Java and Kotlin classes for Java 17 and runs [the tests](editor-tests). It updates the bundled JAR and API index when the tests pass. Unchanged classes and Kotlin module metadata come from the base JAR. Set `CONSOLE_BASE_JAR` to an unmodified Console Commands 4.0.9 JAR to rebuild the fork from upstream. Set `STARSECTOR_CORE` to override the game library path or `KOTLIN_COMPILER_CP` to run a standalone Kotlin compiler classpath.

See the [original forum thread](https://fractalsoftworks.com/forum/index.php?topic=4106.0), [command API documentation](https://lazywizard.github.io/console-commands/) and [license and font notices](license.txt). Please report fork-specific issues to cyrrp.
