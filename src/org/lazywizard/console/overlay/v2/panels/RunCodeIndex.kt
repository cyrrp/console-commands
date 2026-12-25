package org.lazywizard.console.overlay.v2.panels

/** Static completion only. No draft text is passed to a class loader or evaluator. */
internal class RunCodeIndex(data: String) {
    data class Member(val name: String, val result: String, val params: String, val static: Boolean) {
        val method get() = params.startsWith("(")
        val label get() = name + (if (method) params else "") + "  ->  " + result
    }
    data class Menu(val start: Int, val end: Int, val owner: String, val choices: List<Member>) {
        fun accept(editor: CommandEditor, index: Int) {
            val pick = choices.getOrNull(index) ?: return
            val parens = pick.method && editor.text.getOrNull(end) != '('
            editor.replace(pick.name + if (parens) "()" else "", start, end)
            if (parens && pick.params != "()") editor.move(editor.cursor - 1)
        }
    }

    private val roots = mutableSetOf<String>()
    private val members = mutableMapOf<String, MutableList<Member>>()
    private val identifier = Regex("""[a-zA-Z_$][a-zA-Z0-9_$]*""")
    private val tokens = Regex("""[a-zA-Z_$][a-zA-Z0-9_$]*|[^\s]""")

    init {
        for (line in data.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size == 2 && parts[0] == "@") roots.add(parts[1])
            if (parts.size == 5) members.getOrPut(parts[0]) { mutableListOf() }
                .add(Member(parts[2], parts[3], parts[4], parts[1] == "S"))
        }
        require("Global" in roots && members.isNotEmpty())
    }

    // Leave one placeholder per literal to retain argument counts. Reject incomplete
    // strings and comments so typing a URL or explanatory text never opens the menu.
    private fun mask(code: String): String? {
        val out = StringBuilder()
        var i = 0
        while (i < code.length) {
            val c = code[i++]
            when {
                c == '"' || c == '\'' -> {
                    while (i < code.length && code[i] != c) {
                        if (code[i] == '\\') i++
                        i++
                    }
                    if (i >= code.length) return null
                    i++
                    out.append(" 0 ")
                }
                c == '/' && code.getOrNull(i) == '/' -> {
                    i = code.indexOf('\n', i)
                    if (i < 0) return null
                }
                c == '/' && code.getOrNull(i) == '*' -> {
                    i = code.indexOf("*/", i + 1)
                    if (i < 0) return null
                    i += 2
                    out.append(' ')
                }
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private data class Receiver(val type: String, val static: Boolean)
    private data class Step(val name: String, val argc: Int?)

    private fun receiver(code: String, macros: Map<String, String>): Receiver? {
        val parts = tokens.findAll(code).map { it.value }.toList()
        val path = mutableListOf<Step>()
        var i = parts.lastIndex
        while (i >= 0) {
            var argc: Int? = null
            if (parts[i] == ")") {
                val close = i--
                var depth = 1
                var commas = 0
                while (i >= 0 && depth > 0) {
                    when (parts[i]) {
                        ")", "]", "}" -> depth++
                        "(", "[", "{" -> depth--
                        "," -> if (depth == 1) commas++
                    }
                    i--
                }
                if (depth != 0 || i < 0) return null
                argc = if (close == i + 2) 0 else commas + 1
            }
            if (!identifier.matches(parts[i])) return null
            path.add(Step(parts[i--], argc))
            if (parts.getOrNull(i) != ".") break
            i--
        }
        val root = path.removeLastOrNull() ?: return null
        val name = root.name
        var state = when {
            name in roots -> Receiver(name, root.argc == null)
            name.startsWith('$') && name in macros -> {
                val expanded = macros.getValue(name)
                if (name == "\$playerLoc") Receiver("Vector2f", false)
                else receiver(mask(expanded) ?: return null, emptyMap()) ?: return null
            }
            else -> {
                // A simple earlier declaration, e.g. CampaignFleetAPI fleet = ...
                val decl = (i downTo 1).firstOrNull { parts[it] == name &&
                    parts[it - 1] in members && parts.getOrNull(it + 1) in listOf("=", ";", ",", ")", ":") }
                    ?: return null
                Receiver(parts[decl - 1], false)
            }
        }
        for (step in path.asReversed()) {
            val candidates = members[state.type.substringBefore('<')] ?: return null
            val member = candidates.firstOrNull {
                it.static == state.static && it.name == step.name && when {
                    step.argc == null -> !it.method
                    !it.method -> false
                    step.argc == 0 -> it.params == "()"
                    else -> it.params != "()" && it.params.count { c -> c == ',' } + 1 == step.argc
                }
            } ?: return null
            val result = when (member.result) {
                "E" -> state.type.substringAfter('<', "").substringBeforeLast('>')
                "V" -> state.type.substringAfter(", ", "").substringBeforeLast('>')
                else -> member.result
            }
            state = Receiver(result, member.params == "+")
        }
        return state
    }

    fun suggest(text: String, cursor: Int, explicit: Boolean, macros: Map<String, String>, limit: Int): Menu? {
        if (!text.startsWith("runcode", true) || text.getOrNull(7)?.isWhitespace() != true ||
            cursor !in 8..text.length || cursor > 32768 || limit <= 0) return null
        var start = cursor
        var end = cursor
        while (start > 8 && text[start - 1].isJavaIdentifierPart()) start--
        while (end < text.length && text[end].isJavaIdentifierPart()) end++
        val prefix = text.substring(start, cursor)
        val code = mask(text.substring(8, start))?.trimEnd() ?: return null
        val owner: String
        val options: List<Member>
        if (code.endsWith('.')) {
            val target = receiver(code.dropLast(1), macros) ?: return null
            owner = target.type
            options = members[owner.substringBefore('<')]?.filter { it.static == target.static } ?: return null
        } else {
            if (!explicit && !prefix.startsWith('$') && (prefix.length < 2 || !prefix.first().isUpperCase())) return null
            owner = "RunCode"
            options = roots.map { Member(it, "type", "+", true) } +
                macros.map { Member(it.key, it.value, "-", true) }
        }
        val choices = options.filter { it.name.startsWith(prefix, true) }
            .sortedWith(compareByDescending<Member> { it.name.equals(prefix, true) }
                .thenBy { it.name.length }.thenBy { it.name }.thenBy { it.params.length })
            .take(limit)
        if (choices.isEmpty() || (!explicit && choices.size == 1 && choices[0].name == prefix && choices[0].params == "+")) return null
        return Menu(start, end, owner, choices)
    }
}
