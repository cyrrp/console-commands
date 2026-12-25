package org.lazywizard.console.overlay.v2.panels

import org.json.JSONArray
import org.lazywizard.console.BaseCommand.CommandContext
import org.lazywizard.console.BaseCommand.CommandResult

fun checkCompletion() {
    // The test JVM permits Constructor, but Starsector's script loader rejects it.
    val bytecode = ConsoleOverlayPanel::class.java.getResourceAsStream("ConsoleOverlayPanel.class")!!
        .use { it.readBytes().toString(Charsets.ISO_8859_1) }
    check("java/lang/reflect/Constructor" !in bytecode)
    val warnings = mutableListOf<String>()
    val providers = CompletionProviders { name, _ -> warnings.add(name) }
    val choices = mutableListOf<String>()
    repeat(2) { providers.collect(choices, "blocked") { throw SecurityException("blocked") } }
    providers.collect(choices, "optional") { throw NoClassDefFoundError("missing dependency") }
    providers.collect(choices, "empty") { null }
    providers.collect(choices, "healthy") { listOf("storage") }
    check(warnings == listOf("blocked", "optional") && choices == listOf("storage"))
    val context = CommandContext.CAMPAIGN_MAP
    val observer = CompletionListener()
    fun observed(line: String, result: CommandResult) = observer.observe(line, ";") {
        observer.onPostExecute(line.substringBefore(' '), "", result, context, null)
    }
    check(!observer.onPreExecute("addship", "wolf", context, false))
    check(observed("addship wolf", CommandResult.SUCCESS))
    check(!observer.observe("missing", ";") {})
    for (result in CommandResult.values().filterNot { it == CommandResult.SUCCESS })
        check(!observed("addship nope", result))
    check(!observed("addship wolf; missing", CommandResult.SUCCESS))
    check(!observed("history 1", CommandResult.SUCCESS))
    check(observed("runcode int a = 1;", CommandResult.SUCCESS))

    val memory = CompletionMemory()
    memory.remember("AddShip paragon 5")
    memory.remember("addship wolf 2")
    check(memory.prediction("adds") == "hip wolf 2")
    repeat(3) { memory.remember("AddShip paragon 5") }
    memory.remember("addship wolf 2")
    check(memory.prediction("adds") == "hip paragon 5")
    check(memory.prediction("addship w") == "olf 2")
    check(memory.prediction("addship paragon 5") == "")
    check(memory.prediction("") == "")
    check(CompletionMemory.nextWord("hip paragon 5") == "hip")
    check(CompletionMemory.nextWord(" paragon 5") == " paragon")
    val options = listOf("AddSkill", "AddShip", "AddShip", "AddShield")
    check(CompletionMemory.rank(options, "adsh", emptyMap(), false, 20).isEmpty())
    check(CompletionMemory.rank(options, "adsh", memory.boosts(emptyList()), true, 20) ==
        listOf("AddShield", "AddShip"))
    check(CompletionMemory.rank(options, "adds", memory.boosts(emptyList()), true, 1) == listOf("AddShip"))
    check(CompletionMemory.rank(listOf("paragon", "par", "para"), "par", memory.boosts(listOf("addship")),
        true, 3) == listOf("para", "paragon", "par"))
    check(memory.boosts(listOf("additem")).isEmpty())
    check(memory.boosts(listOf("AddShip", "wolf")).getValue("2") >
        memory.boosts(listOf("AddShip", "wolf")).getValue("5"))

    memory.remember("runcode int x = 1;\nGlobal.getSector().getPlayerFleet();")
    check(memory.prediction("runcode int x") == " = 1;\nGlobal.getSector().getPlayerFleet();")
    check(memory.prediction("runcode int y = 2; Glo") == "bal.getSector().getPlayerFleet()")
    check(memory.prediction("runcode glo").isEmpty())
    val ids = List(20000) { "item_$it" } + "item_19999"
    val ranked = CompletionMemory.rank(ids, "", mapOf("item_19999" to 4.0), true, 20)
    check(ranked.size == 20 && ranked.distinct() == ranked && ranked.last() == "item_19999")
    val reloaded = CompletionMemory()
    reloaded.load(JSONArray(memory.save().toString()))
    check(reloaded.history == memory.history)
    check(reloaded.prediction("adds") == "hip paragon 5")
    val store = EditorStorage.shared
    check(store.memory(context) === store.memory(CommandContext.CAMPAIGN_MARKET))
    check(store.memory(context) !== store.memory(CommandContext.COMBAT_CAMPAIGN))
    val original = CommandEditor().apply { load("draft", 2) }
    val search = CompletionSearch(original, reloaded.history)
    search.filter("SHIP")
    check(search.current == "addship wolf 2")
    search.cycle(1)
    check(search.current == "AddShip paragon 5")
    search.cycle(-1)
    check(search.current == "addship wolf 2")
    search.filter("nothing")
    search.cycle(1)
    check(search.current == null && search.original.cursor == 2)
    repeat(406) { memory.remember("command $it") }
    check(memory.history.size == 384 && memory.history.last() == "command 22")
    println("Learning, persistence, search and completion tests passed")
}
