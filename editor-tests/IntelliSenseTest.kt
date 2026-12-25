package org.lazywizard.console.overlay.v2.panels

import java.io.File
import org.codehaus.janino.ScriptEvaluator
import org.lazywizard.console.compat.ClipboardRunCodeFix as Fix
import org.lazywizard.console.BaseCommand.CommandContext

fun checkIntelliSense() {
    // Older coroutines provide Job.cancel(CancellationException) but no static default helper.
    val panel = ConsoleOverlayPanel::class.java.getResourceAsStream("ConsoleOverlayPanel.class")!!
        .use { it.readBytes().toString(Charsets.ISO_8859_1) }
    check("cancel\$default" !in panel)
    for (input in listOf("runcode", "runcode ", "  RunCode \n ", "runcodeExtra 42", "help runcode")) {
        check(runCodePreviewBody(input, emptyMap()) == null)
    }
    check(runCodePreviewBody("runcode i", emptyMap()) == "i;")
    check(runCodePreviewBody("RunCode int x = \$answer", mapOf("\$answer" to "42")) == "int x = 42;")
    check(runCodePreviewBody("runcode int x = 1;\nx++;", emptyMap()) == "int x = 1;\nx++;")
    check(Fix.normalizeClipboard("a\r\nb\rc") == "a\nb\nc")
    check(Fix.normalizeCommand("\uFEFFRunCode\u00A0```java\r\nint x=1;\r\n```") == "runcode int x=1;\n")
    check(Fix.normalizeCommand("  int x = 1;") == "  int x = 1;")
    check(Fix.normalizeCommand("RunCodeExtra x") == "RunCodeExtra x")
    val evaluator = ScriptEvaluator()
    Fix.setParent(evaluator, Fix::class.java.classLoader)
    Fix.setImports(evaluator, arrayOf("java.util.*"))
    repeat(2) {
        Fix.preview(evaluator, "throw new Exception();")
        Fix.freshEvaluator().apply {
            cook("List list = new ArrayList();")
            evaluate(null)
        }
    }
    val index = RunCodeIndex(File(System.getProperty("editor.api")).readText())
    val macros = mapOf("\$sector" to "Global.getSector()", "\$playerFleet" to "Global.getSector().getPlayerFleet()")
    fun menu(s: String) = index.suggest("runcode $s", s.length + 8, false, macros, 40)
    fun first(s: String) = checkNotNull(menu(s)) { s }.choices.first()
    check(first("Glob").name == "Global")
    check(first("Global.getSec").label == "getSector()  ->  SectorAPI")
    check(first("Global.getSector().getPlayerFl").name == "getPlayerFleet")
    check(first("Global.getSector().getFaction(\"a,b\").getId").result == "String")
    check(first("Global.getSector().getPlayerFleet().getLocation().x").result == "float")
    check(first("Global.getCombatEngine().getShips().get(0).getHullSp").result == "ShipHullSpecAPI")
    check(first("ShipAPI.HullSize.CRU").name == "CRUISER")
    check(first("Factions.HEG").name == "HEGEMONY")
    check(first("\$sector.getPlayerFl").name == "getPlayerFleet")
    check(first("\$playerFleet.getCar").name == "getCargo")
    check(first("ShipAPI ship = null;\nship.getHullSp").name == "getHullSpec")
    check(first("Global.getSector().getFaction(Global.getSector().getPlayerFaction().getId()).getId").name == "getId")
    check(menu("Global.getSector().")!!.owner == "SectorAPI")
    check(menu("unknown.") == null)
    check(menu("// Global.") == null && menu("/* Global.") == null && menu("\"hello Global.") == null)
    check(menu("Global.getSec")!!.choices.none { it.name == "getClass" })
    val e = CommandEditor()
    e.load("runcode Global.getSector().getFac;")
    e.move(e.cursor - 1)
    val hit = index.suggest(e.text, e.cursor, true, macros, 40)!!
    hit.accept(e, hit.choices.indexOfFirst { it.name == "getFaction" })
    check(e.text == "runcode Global.getSector().getFaction();" && e.cursor == e.text.length - 2)
    e.load("runcode Global.getSector();", "runcode Global.getSec".length)
    index.suggest(e.text, e.cursor, true, macros, 40)!!.accept(e, 0)
    check(e.text == "runcode Global.getSector();")
    val campaign = CommandContext.CAMPAIGN_MAP
    val combat = CommandContext.COMBAT_SIMULATION
    val storage = EditorStorage(EditorFiles({null}, { _, _ -> }, {})) {error(it)}
    storage.saveDraft(campaign, e)
    val other = CommandEditor()
    check(!storage.recover(combat, other, false))
    check(storage.recover(campaign, other, false))
    check(other.text == e.text && other.cursor == e.cursor)
    storage.saveDraft(campaign, null)
    check(!storage.recover(campaign, other, true))
    println("RunCode completion, selection, insertion and draft tests passed")
}
