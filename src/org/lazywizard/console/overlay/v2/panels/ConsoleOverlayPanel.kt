package org.lazywizard.console.overlay.v2.panels

import com.fs.starfarer.api.GameState
import com.fs.starfarer.api.Global
import com.fs.starfarer.api.campaign.BaseCustomUIPanelPlugin
import com.fs.starfarer.api.input.InputEventAPI
import com.fs.starfarer.api.ui.CustomPanelAPI
import com.fs.starfarer.api.ui.TooltipMakerAPI
import com.fs.starfarer.api.ui.UIPanelAPI
import com.fs.starfarer.api.util.IntervalUtil
import com.fs.starfarer.api.util.Misc
import com.fs.state.AppDriver
import kotlinx.coroutines.*
import org.codehaus.commons.compiler.CompileException
import org.dark.shaders.util.ShaderLib
import org.json.JSONArray
import org.lazywizard.console.*
import org.lazywizard.console.BaseCommand.CommandContext
import org.lazywizard.console.CommandStore.StoredCommand
import org.lazywizard.console.commands.RunCode
import org.lazywizard.console.ext.GPUInfo
import org.lazywizard.console.ext.getGPUInfo
import org.lazywizard.console.overlay.v2.elements.BaseConsoleElement
import org.lazywizard.console.overlay.v2.elements.ConsoleTextElement
import org.lazywizard.console.overlay.v2.elements.ConsoleTextfield
import org.lazywizard.console.overlay.v2.font.ConsoleFont
import org.lazywizard.console.overlay.v2.misc.ReflectionUtils
import org.lazywizard.console.overlay.v2.misc.clearChildren
import org.lazywizard.console.overlay.v2.misc.getChildrenCopy
import org.lazywizard.console.overlay.v2.misc.getParent
import org.lazywizard.console.overlay.v2.settings.ConsoleV2Settings
import org.lazywizard.lazylib.JSONUtils
import org.lazywizard.lazylib.JSONUtils.CommonDataJSONObject
import org.lazywizard.lazylib.MathUtils
import org.lazywizard.console.compat.ClipboardRunCodeFix
import org.lwjgl.input.Keyboard
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL11.GL_ONE
import org.lwjgl.opengl.GL13
import org.lwjgl.opengl.GL20
import java.awt.Color
import java.lang.management.ManagementFactory
import java.lang.management.MemoryUsage
import java.text.DecimalFormat
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

class ConsoleOverlayPanel(private val context: CommandContext) : BaseCustomUIPanelPlugin() {

    var parent: CustomPanelAPI

    companion object {
        @JvmStatic
        var instance: ConsoleOverlayPanel? = null
        var shader = 0
        internal lateinit var fontSmall: ConsoleFont
        internal lateinit var fontLarge: ConsoleFont
        var graphicsLib = Global.getSettings().modManager.isModEnabled("shaderLib")

        @JvmStatic
        var output = ""

        var COMMAND_HISTORY_PATH = "config/lw_console_command_history.json"
        var COMMAND_HISTORY_KEY = "commandHistory"
        private var runCodeIndex: RunCodeIndex? = null
        private lateinit var lastCommandsJson: CommonDataJSONObject

        @JvmStatic
        var lastCommands = ArrayList<String>()

        @JvmStatic
        fun loadStaticVariables() {
            CompletionStore.load()
            EditorDrafts.load()
            try {
                runCodeIndex = RunCodeIndex(Global.getSettings().loadText("data/console/editor_api.tsv"))
            } catch (e: Exception) {
                Global.getLogger(ConsoleOverlayPanel::class.java).warn("RunCode suggestions unavailable", e)
            }
            lastCommandsJson = JSONUtils.loadCommonJSON(COMMAND_HISTORY_PATH)
            var lastCommandsArray = lastCommandsJson.optJSONArray(COMMAND_HISTORY_KEY) ?: JSONArray()

            for (i in 0 until lastCommandsArray.length()) {
                lastCommands.add(lastCommandsArray.getString(i))
            }

            fontSmall = ConsoleFont.loadFont("graphics/fonts/jetbrains_mono_16.fnt")
            fontLarge = ConsoleFont.loadFont("graphics/fonts/jetbrains_mono_32.fnt")

            if (shader == 0 && graphicsLib) {
                shader = ShaderLib.loadShader(
                    Global.getSettings().loadText("data/shaders/cc_baseVertex.shader"),
                    Global.getSettings().loadText("data/shaders/cc_blurFragment.shader"))
                if (shader != 0) {
                    GL20.glUseProgram(shader)

                    GL20.glUniform1i(GL20.glGetUniformLocation(shader, "tex"), 0)

                    GL20.glUseProgram(0)
                } else {
                    var test = ""
                }
            }
        }

    }

    private var editor = CommandEditor()
    // Keep the accessors used by History and third-party commands.
    var input: String
        get() = editor.text
        set(value) {
            editor.load(value)
            resetCompletion()
        }
    var lastInput = input
    var cursorIndex: Int
        get() = editor.cursor
        set(value) = editor.move(value)

    private var search: CompletionSearch? = null
    private var browser: EntityBrowser? = null
    private var catalog: List<EntityPage>? = null
    private val browsing get() = search != null || browser != null
    private val targets = if (context.isInCampaign) EntityInspector.capture() else null
    private var explicitSuggestions = false
    private var dismissedCodeMenu = false
    private var codeIndex = 0

    private fun codeMenu(): RunCodeIndex.Menu? {
        if (browsing || editor.selected || lastCommandIndex != 0 || dismissedCodeMenu ||
            !ConsoleV2Settings.intelliSense || !ConsoleV2Settings.enableAutocomplete ||
            !input.startsWith("runcode", true)) return null
        return runCodeIndex?.suggest(input, cursorIndex, explicitSuggestions, RunCode.macros.orEmpty(),
            ConsoleV2Settings.maxAutocompletionsCount)
    }

    private fun showCodeMenu(menu: RunCodeIndex.Menu, width: Float) {
        val cols = ((width - 10f) / fontSmall.calcWidth(" ", infoDraw.fontSize)).toInt().coerceAtLeast(30)
        val rows = menu.choices
        codeIndex = codeIndex.coerceIn(rows.indices)
        val first = (codeIndex - 2).coerceIn(0, (rows.size - 6).coerceAtLeast(0))
        infoDraw.maxWidth = Float.MAX_VALUE
        infoDraw.text = ""
        val help = "${menu.owner}    ${codeIndex + 1}/${rows.size}    Up/Down select    ${EditorKey.COMPLETE.label()} insert    Esc dismiss"
        infoDraw.append(help.take(cols), ConsoleV2Settings.matchColor)
        for (i in first until minOf(first + 6, rows.size)) {
            val label = rows[i].label.replace('\n', ' ')
            val shown = if (label.length > cols - 2) label.take(cols - 5) + "..." else label
            if (i == codeIndex) infoDraw.append("\n> $shown", Color.WHITE)
            else infoDraw.append("\n  $shown")
        }
    }

    private fun recoverDraft(manual: Boolean): Boolean {
        if (ConsoleV2Settings.draftRecovery == "Off" ||
            (!manual && ConsoleV2Settings.draftRecovery != "Automatic")) return false
        if (!EditorDrafts.recover(context, editor, manual)) return false
        resetCompletion()
        lastCommandIndex = 0
        draft = null
        return true
    }

    private fun saveDraft() {
        if (ConsoleV2Settings.draftRecovery == "Off") return
        val pending = draft ?: browser?.original ?: search?.original ?: editor
        if (pending.text.isNotEmpty() || ConsoleV2Settings.draftRecovery == "Automatic")
            EditorDrafts.save(context, pending)
    }

    private val learning get() = ConsoleV2Settings.learnCommands && ConsoleV2Settings.enableAutocomplete
    private val learned get() = CompletionStore.forContext(context)
    private fun prediction(): String {
        if (!learning || browsing || lastCommandIndex != 0 || editor.selected ||
            cursorIndex != input.length || input.isBlank()) return ""
        return learned.prediction(input)
    }

    private var inputWidth = Float.MAX_VALUE
    private fun layout(text: String = input) = CommandLayout(text, inputWidth,
        fontSmall.calcWidth(" ", inputDraw.fontSize), inputDraw.fontSize * 2f)

    public var inputColor = ConsoleV2Settings.textInputColor
    public var logColor = ConsoleV2Settings.textOutputColor
    public var compileErrorColor = Misc.getNegativeHighlightColor()
    //public var logColor = Color(178, 180, 186)
    public var grayColor = Color(188, 190, 196)

    private var inputDraw = fontSmall.createText("", inputColor, 16f)
    private var completionDraw = fontSmall.createText("", inputColor, 16f)
    private var infoDraw = fontSmall.createText("", grayColor, 14f)
    private var compileDraw = fontSmall.createText("", compileErrorColor, 12f)
    private var syntaxDraw = fontSmall.createText("", grayColor, 16f)
    private var cursorDraw = fontSmall.createText("|", Color.white, 16f)
    private var arrowDraw = fontLarge.createText(">", Misc.getBasePlayerColor(), 24f)
    private var ramDraw = fontSmall.createText("", logColor, 12f)

    private var cursorBlinkInterval = IntervalUtil(0.5f, 0.5f)
    private var cursorBlink = true

    var wasPaused = false

    var completionSelectorIndex = 0
    var lastMatchesDisplayed = ArrayList<String>()

    var previousScroller = -1f

    var logElement: TooltipMakerAPI? = null

    var maxSavedCommands = 30
    var lastCommand = "" //Remember current command and always display when going back to index 0
    var lastCommandIndex = 0


    var requiresRecreation = false

    var placeHolderDialog: UIPanelAPI? = null

    var compileScope = CoroutineScope(Dispatchers.Default)
    var compileJob: Job? = null
    var compileError = ""

    //For adding tab cycling support
    var useTabCycling = ConsoleV2Settings.enableTabCycling
    var suggestionsForTabCycle = ArrayList<String>()
    var befAtTabCycle = ""
    var fullAtTabCycle = ""
    var aftAtTabCycle = ""
    var usedArrowsDuringTabCycle = false

    private val memory = ManagementFactory.getMemoryMXBean()
    private val gpuInfo = getGPUInfo()
    private val byteFormat = DecimalFormat("#,##0.#")
    var memText = ""
    var gpuText = ""

    var listeners = CommandStore.getListeners()

    var lastTextFieldHeight: Float? = null

    init {

        instance = this

        if (Global.getCurrentState() == GameState.COMBAT) {
            wasPaused = Global.getCombatEngine().isPaused
            //Global.getCombatEngine().viewport.isExternalControl = true //Prevent moving screen with dragging
            Global.getCombatEngine().isPaused = true
        }

        if (Global.getCurrentState() == GameState.CAMPAIGN) {
            wasPaused = Global.getSector().isPaused
            Global.getSector().isPaused = true;
        }

        //Open a dialog to prevent input from most other mods
        if (context.isInCampaign) {
            if (!Global.getSector().campaignUI.isShowingDialog) {
                var ui = Global.getSector().campaignUI

                //Use message dialog instead of InteractionDialog, as it doesnt hide campaign UI and doesnt mess with pause behaviour
                ui.showMessageDialog("")
                val screenPanel = ReflectionUtils.get("screenPanel", ui) as UIPanelAPI?
                placeHolderDialog = screenPanel?.getChildrenCopy()?.find { ReflectionUtils.hasMethodOfName("getOptionMap", it)  } as? UIPanelAPI?
                if (placeHolderDialog != null) {
                    ReflectionUtils.invoke("setOpacity", placeHolderDialog!!, 0f)
                    ReflectionUtils.invoke("setBackgroundDimAmount", placeHolderDialog!!, 0f)
                    ReflectionUtils.invoke("setAbsorbOutsideEvents", placeHolderDialog!!, false)
                    ReflectionUtils.invoke("makeOptionInstant", placeHolderDialog!!, 0)
                }
            }
        }

        inputDraw.blendSrc = GL_ONE
        completionDraw.blendSrc = GL_ONE
        compileDraw.blendSrc = GL_ONE
        infoDraw.blendSrc = GL_ONE
        syntaxDraw.blendSrc = GL_ONE
        cursorDraw.blendSrc = GL_ONE
        arrowDraw.blendSrc = GL_ONE
        ramDraw.blendSrc = GL_ONE



        var state = AppDriver.getInstance().currentState
        var screenPanel = ReflectionUtils.invoke("getScreenPanel", state) as UIPanelAPI


        parent = Global.getSettings().createCustom(screenPanel.position.width, screenPanel.position.height, null)
        screenPanel.addComponent(parent)
        parent.position.inTL(0f, 0f)

        setRamVramText()
        if (recoverDraft(false)) {
            lastInput = input
            updateCompilePreview()
        }
        recreatePanel()
    }

    fun recreatePanel() {
        parent.clearChildren()

        var width = parent.position.width
        var height = parent.position.height
        var widthOffset = 50f

        ///Background & Input Panel
        var backgroundPanel = parent.createCustomPanel(width, height, this)
        parent.addComponent(backgroundPanel)
        backgroundPanel.position.inTL(0f, 0f)

        //Limit output size
        var outputLimit = 3000
        var count = output.count { it == '\n' }

        while (count >= outputLimit) {
            var index = output.indexOf("\n")+1
            count -= 1
            if (index == -1) break
            output = output.substring(index, output.length)
            var test = ""
        }


        ///Logging Panel

        var toDraw = fontSmall.createText(output, logColor, 16f)
        toDraw.blendSrc = GL_ONE
        toDraw.maxWidth = width-widthOffset

        var logMaxHeight = height
        if (ConsoleV2Settings.showRAMandVRAMusage) {
            logMaxHeight -= 40
        }


        //add the log panel before the text field, as its supposed to be below in the UI mode where the text field overlays it
        var logPanel = parent.createCustomPanel(0f, 0f, null)
        parent.addComponent(logPanel)




        ///Text Input Panel
        var inputPanel = parent.createCustomPanel(width, height, null)
        parent.addComponent(inputPanel)
        inputPanel.position.inTL(0f, 0f)

        var inputElement = inputPanel.createUIElement(width, height, false)
        inputPanel.addUIElement(inputElement)
        inputElement.position.inTL(0f, 0f)


        var extraTextfieldHeight = createTextfield(inputPanel, inputElement, widthOffset)
        if (ConsoleV2Settings.textfieldResizeBehaviour == "Move Log") {
            extraTextfieldHeight = MathUtils.clamp(extraTextfieldHeight, 0f, height/2)
        } else {
            extraTextfieldHeight = 0f
        }
        if (lastTextFieldHeight == null) {
            lastTextFieldHeight = extraTextfieldHeight
        }

        var textFieldHeightDiff = lastTextFieldHeight!!-extraTextfieldHeight
        lastTextFieldHeight = extraTextfieldHeight

        //Resize log panel, then create the element scroller

        var logOffsetY = 95f
        var totalLogHeight = toDraw.height
        var logHeight = Math.min(logMaxHeight-logOffsetY- extraTextfieldHeight, totalLogHeight)
        var isMax = logMaxHeight-logOffsetY-extraTextfieldHeight>=totalLogHeight

        logPanel.position.setSize(width-widthOffset, logHeight)
        logElement = logPanel.createUIElement(width-widthOffset, logHeight, true)

        var text = ConsoleTextElement(toDraw, logElement!!, toDraw.width, toDraw.height)

        logPanel.addUIElement(logElement)
        logPanel.position.inTL(widthOffset/2, height - logHeight - logOffsetY +10 - extraTextfieldHeight)

        logElement!!.position.inTL(0f, 0f)

        //Reset scroller to top, restore previous scroller if input didnt change
        if (previousScroller == -1f) {
            logElement!!.externalScroller.yOffset = totalLogHeight-logHeight
        } else {
            logElement!!.externalScroller.yOffset = previousScroller/*-textFieldHeightDiff*/
            if (!isMax) {
                logElement!!.externalScroller.yOffset -= textFieldHeightDiff
            }
            logElement!!.externalScroller.yOffset = MathUtils.clamp(logElement!!.externalScroller.yOffset, 0f, totalLogHeight-logHeight)
        }

    }

    private fun drawSelection(lines: CommandLayout, left: Float, top: Float, start: Int, end: Int) {
        if (start == end) return
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT or GL11.GL_COLOR_BUFFER_BIT or GL11.GL_CURRENT_BIT)
        GL11.glDisable(GL11.GL_TEXTURE_2D)
        GL11.glDisable(GL11.GL_CULL_FACE)
        GL11.glEnable(GL11.GL_BLEND)
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
        GL11.glColor4f(0.23f, 0.53f, 0.82f, 0.55f)
        for ((index, row) in lines.rows.withIndex()) {
            if (start > row.end || end <= row.start) continue
            val x1 = lines.x[maxOf(start, row.start)]
            val x2 = when {
                end < row.end -> lines.x[end]
                end > row.end -> row.width + 3f // make selected newlines visible
                else -> row.width
            }
            val y = top - index * inputDraw.fontSize
            GL11.glRectf(left + x1, y - inputDraw.fontSize, left + x2, y)
        }
        GL11.glPopAttrib()
    }

    //Returns the additional size of the textfield, ignoring the base size.
    fun createTextfield(panel: UIPanelAPI, element: TooltipMakerAPI, widthOffset: Float) : Float {

        var width = parent.position.width
        var height = parent.position.height

        var innerSizeReduction = 30f

        val code = codeMenu()
        val isRuncode = !browsing && input.trimStart().startsWith("runcode", true)
        if (!isRuncode) {
            compileError = ""
        }
        compileDraw.text = if (code == null) compileError else ""
        compileDraw.maxWidth = width-widthOffset-innerSizeReduction
        compileDraw.triggerRebuildIfNeeded()

        val currentCommand = if (!browsing) getCommand() else null
        val view = browser?.let { EntityView(it, width - widthOffset - innerSizeReduction - 15f) }
        infoDraw.maxWidth = width-widthOffset-innerSizeReduction
        if (code != null) {
            showCodeMenu(code, width - widthOffset - innerSizeReduction)
        } else if (view != null) {
            view.prepare(infoDraw)
        } else if (search != null) {
            infoDraw.text = search!!.label()
        } else if (currentCommand != null && currentCommand.commandClass != RunCode::class.java && ConsoleV2Settings.showCommandInfo) {
            infoDraw.text = currentCommand.help
        } else {
            infoDraw.text = ""
        }
        infoDraw.triggerRebuildIfNeeded()

        inputWidth = width - widthOffset - innerSizeReduction - 15f
        val lines = layout()
        val selectionStart = editor.start
        val selectionEnd = editor.end
        val caretX = lines.x[cursorIndex]
        val caretY = lines.rowAt(cursorIndex) * inputDraw.fontSize
        val widthUntilWordStart = lines.x[getWordBeforeIndex()]
        inputDraw.text = lines.display + " "
        inputDraw.baseColor = inputColor
        if (input.isEmpty()) {
            inputDraw.baseColor = Misc.getGrayColor()
            inputDraw.text = when {
                search != null -> "Search history..."
                browser?.inspecting == true -> "Filter fields or IDs..."
                browser != null -> "Search by name, ID or mod..."
                else -> CommonStrings.INPUT_QUERY
            }
        }
        if (isRuncode && ConsoleV2Settings.useRuncodeHighlighting) {
            addSyntaxHighlighting()
        }
        inputDraw.triggerRebuildIfNeeded()
        var textHeight = inputDraw.fontSize * lines.rows.size
        val showInput = input.isEmpty() || input.isNotBlank()

        cursorDraw.baseColor = Misc.getBasePlayerColor()
        //cursorDraw.maxWidth = inputDraw.maxWidth
        cursorDraw.triggerRebuildIfNeeded()

        val suffix = prediction()
        val syntax = if (suffix.isEmpty() && !browsing) getCurrentSyntax() else ""
        if (suffix.isNotEmpty()) {
            // Reserve exactly the same columns and tab stops as the typed text. Wrap the
            // preview independently so it never changes the editable offsets or history.
            val preview = layout(input + suffix).display.substring(lines.display.length)
            val rows = preview.split('\n', limit = 4)
            val shown = if (rows.size <= 3) preview else
                rows[0] + "\n" + rows[1] + "\n" + rows[2].dropLast(3) + "..."
            syntaxDraw.text = buildString {
                for (ch in lines.display) append(if (ch.isWhitespace()) ch else ' ')
                append(shown)
            }
            textHeight += inputDraw.fontSize * shown.count { it == '\n' }
            syntaxDraw.baseColor = Color(125, 145, 161)
        } else {
            syntaxDraw.text = syntax
            syntaxDraw.baseColor = Color(188, 190, 196)
        }
        syntaxDraw.triggerRebuildIfNeeded()

        var extraHeight = Math.max(compileDraw.height, infoDraw.height)

        var textfield = ConsoleTextfield(element, width-widthOffset, 30f+textHeight+extraHeight)
        textfield.position.inTL(width/2-textfield.width/2, height-textfield.height-30)

        textfield.render {
            arrowDraw.draw(textfield.x+10, textfield.y+textfield.height-10)
            val left = textfield.x + innerSizeReduction
            val top = textfield.y + textfield.height - 15f
            drawSelection(lines, left, top, selectionStart, selectionEnd)
            if (showInput) inputDraw.draw(left, top)

            if (cursorBlink) {
                val x = left + caretX - cursorDraw.fontSize / 4 + 1
                cursorDraw.draw(x, top - caretY + 2)
                cursorDraw.draw(x, top - caretY - 2)
            }

            val word = getWordsWithIndex().lastOrNull()
            if (suffix.isNotEmpty()) {
                syntaxDraw.draw(left, top)
            } else if (word != null && syntax.isNotBlank() && cursorIndex == input.length &&
                word.first + word.second.length == cursorIndex - 1) {
                syntaxDraw.draw(left + caretX, top - caretY)
            }

            if (view != null) {
                view.render(left, top - textHeight - 7f, infoDraw)
            } else if (compileDraw.text.isNotBlank()) {
                compileDraw.draw(textfield.x+innerSizeReduction, textfield.y+textfield.height-8-compileDraw.fontSize-textHeight)
            } else if (infoDraw.text.isNotBlank()) {
                infoDraw.draw(textfield.x+innerSizeReduction, textfield.y+textfield.height-8-infoDraw.fontSize-textHeight)
            }

            if (ConsoleV2Settings.showRAMandVRAMusage) {
                ramDraw.draw(widthOffset/2+5, height-ramDraw.height/2-5)
            }
        }

        /*var label2 = textContainer.innerElement.addPara(content, 0f)
        label2.position.inTL(0f, 0f)*/

        //println("Width: "+label2.computeTextWidth(label2.text))

        val matches = visibleSuggestions()
        lastMatchesDisplayed.clear()
        if (matches.isNotEmpty()) {
            addSuggestionWidget(matches, element, textfield.x+innerSizeReduction+widthUntilWordStart, height-textfield.height-30)
            lastMatchesDisplayed.addAll(matches)
        }

        return MathUtils.clamp(textHeight+extraHeight-inputDraw.fontSize, 0f, Float.MAX_VALUE)
        //println(getWords())
    }

    //Go through the entire text, replace with colored inputs for runcodes
    fun addSyntaxHighlighting() {
        var controlColor = Color(204, 133, 198) //new, while, for, break
        var keywordColor = Color(71, 162, 237) //import, class, int, char, float, double
        var stringColor = Color(205, 144, 105) //strings
        var commentColor = Color(106, 153, 85)

        var control = setOf("{", "}","(", ")","while", "if", "else", "for", "break", "case", "try", "catch", "finaly", "continue", "throw", "switch", "return", "default", "do")
        var keywords = setOf( "new", "import", "class", "interface", "final",
            "int", "float", "double", "long", "char", "boolean", "short",
            "void", "super",    "false", "true",   "null",   "instanceof", "extends", "implements", "enum", "assert", "package")

        var runcodeTextColor = inputDraw.baseColor
        var textColor = grayColor

        var text = inputDraw.text
        text = text.replace("\r", "") //breaks highlighting somehow
        inputDraw.text = ""
        //var recreation = ""

        var currentSection = ""
        var isInQuoteMode = false
        var isFirst = true
        var isStringMode = false
        var isCommentMode = false

        var index = 0
        for (char in text) {
            var prev = text.getOrNull(index-1) ?: ""
            var next = text.getOrNull(index+1) ?: ""
            var next2 = text.getOrNull(index+2) ?: ""
            index++
            currentSection += char

            var enteredStringMode = false
            if (!isStringMode && char == '"') {
                isStringMode = true
                enteredStringMode = true
            }

            if (char == '/' && next == '/') {
                isCommentMode = true
            }

            if (isCommentMode) {
                if (char == '\n' || char == '\r' || index == text.lastIndex) {
                    inputDraw.append(currentSection, commentColor)
                    currentSection = ""
                    isCommentMode = false
                }
            }
            else if (isStringMode) {
                if (!enteredStringMode && char == '"') {
                    inputDraw.append(currentSection, stringColor)
                    currentSection = ""
                    isStringMode = false
                }
            }
            else if (char == '\n' || char == '\t' || char == '\r'
                || char == ' ' || char.isWhitespace()
                || char == '(' || char == ')' || next == '(' || next == ')'
                || char == '{' || char == '}' || next == '{' || next == '}'
                || (next == '/' && next2 == '/') //Comments
                || next == '"' || next == ';' || index == text.lastIndex) {
                var color = grayColor
                var word = currentSection.trim()
                if (isFirst) color = inputDraw.baseColor
                //else if (word.toDoubleOrNull() != null) color = keywordColor
                else if (control.contains(word)) color = controlColor
                else if (keywords.contains(word)) color = keywordColor
                if (currentSection.isBlank()) {
                    inputDraw.append(currentSection)
                } else {
                    inputDraw.append(currentSection, color)
                }
                currentSection = ""
                isFirst = false
            }
        }

        if (currentSection.isNotEmpty()) {
            inputDraw.append(currentSection)
        }
    }


    fun canShowSuggestions() = visibleSuggestions().isNotEmpty()

    private fun visibleSuggestions(): List<String> {
        if (browsing || lastCommandIndex != 0 || editor.selected ||
            input.startsWith("runcode ", true)) return emptyList()
        if (!explicitSuggestions && getWordBeforeCursor().isBlank()) return emptyList()
        // Providers receive the final argument index. Never complete an earlier argument
        // using suggestions for a different one.
        if (getWordAfterIndex() < input.length - cursorIndex || '\n' in input) return emptyList()
        return filterForMatches()
    }

    var maxMatches = ConsoleV2Settings.maxAutocompletionsCount
    fun filterForMatches() : List<String> {

        if (!ConsoleV2Settings.enableAutocomplete) {
            return ArrayList()
        }

        if (suggestionsForTabCycle.isNotEmpty()) {
            return suggestionsForTabCycle
        }

        val word = getFullWordAtCursor()
        val words = getWordsWithIndex().map { it.second }
        val previous = if (word.isEmpty()) words else words.dropLast(1)
        val options = ArrayList<String>()
        if (previous.isEmpty()) {
            options.addAll(if (ConsoleV2Settings.useContextSensitiveSuggestions)
                CommandStore.getApplicableCommands(context) else CommandStore.getLoadedCommands())
        } else {
            val stored = getCommand() ?: return emptyList()
            val args = previous.drop(1)
            val command = stored.commandClass.getDeclaredConstructor().newInstance()
            if (command is BaseCommandWithSuggestion) {
                options.addAll(command.getSuggestions(args.size, args, context))
            }
            for (listener in listeners) {
                if (listener is CommandListenerWithSuggestion) {
                    listener.getSuggestions(stored.name, args.size, args, context)?.let { options.addAll(it) }
                }
            }
        }
        val boosts = if (learning) learned.boosts(previous) else emptyMap()
        return CompletionMemory.rank(options, word, boosts, ConsoleV2Settings.fuzzyMatches, maxMatches)
    }

    //List of words in entire input.
    fun getWordsWithIndex() : List<Pair<Int, String>> {
        var list = ArrayList<Pair<Int, String>>()
        var start = 0
        for (i in input.indices) {
            if (input[i].isWhitespace()) {
                if (start < i) list.add(start to input.substring(start, i))
                start = i + 1
            }
        }
        if (start < input.length) list.add(start to input.substring(start))

        return list
    }

    fun getCommand() : StoredCommand? {
        var command: StoredCommand? = null
        var words = getWordsWithIndex()
        if (words.isNotEmpty()) {
            var word = words.get(0)
            command = CommandStore.retrieveCommand(word.second)
        }

       return command
    }

    fun getCurrentSyntax() : String {
        var syntax = ""
        var stored = getCommand()

        //Do not syntax any commands with the "no arguments" syntax
        if (stored?.syntax?.contains("(no arguments)") == true) {
            return ""
        }

        var split = stored?.syntax?.split(" ") ?: ArrayList<String>()
        var words = getWordsWithIndex()

        if (split.isNotEmpty() && words.isNotEmpty()) {
            var pick = split.getOrNull(words.size) //Grab next word
            if (pick != null) {
                syntax = pick
            }
        }



        return syntax
    }

    fun addSuggestionWidget(matches: List<String>, element: TooltipMakerAPI, locationX: Float, locationY: Float) {
        var bWidth = 200f
        var sbHeightOffset = 2
        var sbHeight = completionDraw.fontSize + sbHeightOffset

        var background = BaseConsoleElement(element, bWidth, 160f).apply {
            enableTransparency = true
            renderBorder = false
            backgroundColor = Color(15, 15, 20)
            backgroundAlpha = 0.95f // 0.5
        }

        var sbackground = BaseConsoleElement(element, bWidth, sbHeight).apply {
            enableTransparency = true
            renderBorder = false
            backgroundColor = Color(40, 40, 45)
            backgroundAlpha = 0.5f
        }

        var textRender = BaseConsoleElement(element, bWidth, 160f).apply {
            enableTransparency = true
            renderBorder = false
            backgroundColor = Color(20, 20, 25)
            backgroundAlpha = 0.9f // 0.5
        }

        completionSelectorIndex = MathUtils.clamp(completionSelectorIndex, 0, matches.size-1)


        var ratio = completionDraw.fontSize / fontSmall.baseHeight

        var bef = getWordBeforeCursor()
        if (useTabCycling && befAtTabCycle.isNotBlank()) bef = befAtTabCycle
        var aft = getWordAfterCursor()
        if (useTabCycling && aftAtTabCycle.isNotBlank()) aft = aftAtTabCycle
        var word = getFullWordAtCursor()
        if (useTabCycling && fullAtTabCycle.isNotBlank()) word = fullAtTabCycle

        var matchColor = ConsoleV2Settings.matchColor

        var total = completionDraw.fontSize/2
        var textHeight = element.position.height - locationY - 1 + 5
        var maxParaWidth = 0f
        for (match in matches) {
            var toAdd = completionDraw.fontSize
            total += toAdd
            var hHeight = textHeight+toAdd
            textHeight = hHeight


            var pWidth = match.length * completionDraw.fontSize * ratio
            if (pWidth > maxParaWidth) {
                maxParaWidth = pWidth
            }

            textRender.render {
                completionDraw.text = " "
                completionDraw.triggerRebuildIfNeeded()

                if (match.lowercase().startsWith(bef.lowercase())) {
                    var leftPart = match.substring(0, bef.length)
                    var rightPart = match.substring(bef.length, match.length)
                    completionDraw.append(leftPart, matchColor).append(rightPart, inputDraw.baseColor)
                }
                else if (match.lowercase().contains(word.lowercase())) {
                    var startIndex = match.lowercase().indexOf(word.lowercase())
                    var endIndex = startIndex + word.length

                    var begin = match.substring(0, startIndex)
                    var highlight = match.substring(startIndex, endIndex)
                    var end = match.substring(endIndex, match.length)

                    completionDraw.append(begin, inputDraw.baseColor).append(highlight, matchColor).append(end, inputDraw.baseColor)
                } else {
                    var next = 0
                    for (ch in match) {
                        val hit = next < word.length && ch.equals(word[next], ignoreCase = true)
                        completionDraw.append(ch.toString(), if (hit) matchColor else inputDraw.baseColor)
                        if (hit) next++
                    }
                }

                //completionDraw.append(match, matchColor).append(" ", matchColor)

                completionDraw.draw(locationX-completionDraw.fontSize/2, hHeight)
            }

        }

        if (maxParaWidth > bWidth) {
            bWidth = maxParaWidth + 50;
        }

        background.position.setSize(bWidth, total)
        background.position.inTL(locationX - 10, locationY-background.height)

        sbackground.position.setSize(bWidth, sbHeight)
        sbackground.position.inTL(locationX - 10, locationY-background.height+inputDraw.fontSize*completionSelectorIndex+sbHeightOffset)

    }

  /*  fun findMatchStart(match: String) : Int {

    }*/

    fun getWordBeforeIndex() : Int {
        var before = getSubstringBeforeCursor()
        var emptyLeft = before.indexOfLast { it.isWhitespace() } + 1
        return emptyLeft
    }

    fun getWordBeforeCursor() : String {
        var before = getSubstringBeforeCursor()
        var emptyLeft = getWordBeforeIndex()
        var partLeft = before.substring(MathUtils.clamp(emptyLeft,0, cursorIndex), cursorIndex)

        return partLeft
    }

    fun getWordAfterIndex() : Int {
        var after = getSubstringAfterCursor()
        var emptyRight = after.indexOfFirst { it.isWhitespace() }
        if (emptyRight == -1) emptyRight = after.length
        return emptyRight
    }

    fun getWordAfterCursor() : String {
        var after = getSubstringAfterCursor()
        var emptyRight = getWordAfterIndex()
        var partRight = after.substring(0, MathUtils.clamp(emptyRight, 0, after.length))

        return partRight
    }

    fun getFullWordAtCursor() : String {
        var partLeft = getWordBeforeCursor()
        var partRight = getWordAfterCursor()
        return partLeft+partRight
    }

    fun setRamVramText() {
        var needsUpdate = false
        if (gpuText != getVRAMText()) {
            gpuText = getVRAMText()
            needsUpdate = true
        }
        if (memText != getRAMText()) {
            memText = getRAMText()
            needsUpdate = true
        }

        if (needsUpdate) {
            ramDraw.text = ""
            ramDraw.append("Memory used: ").append(memText, getRAMColor(memory.heapMemoryUsage)).append("\n", ramDraw.baseColor)
            ramDraw.append("Free VRAM: ").append(gpuText, getVRAMColor(gpuInfo))
        }
    }

    override fun advance(amount: Float) {
        super.advance(amount)

        //setRamVramText()

        previousScroller = logElement?.externalScroller?.yOffset ?: -1f

        cursorBlinkInterval.advance(amount)
        if (cursorBlinkInterval.intervalElapsed()) {
            cursorBlink =! cursorBlink
        }

        //Required to hide the hull/flux widget, as it exists outside of the normal UI tree
        var state = AppDriver.getInstance().currentState
        if (Global.getCurrentState() == GameState.COMBAT) {
            var reticle = ReflectionUtils.get("targetReticleRenderer", state)
            if (reticle != null) {
                var list = ReflectionUtils.get(null, reticle!!,  List::class.java) as MutableList<*>
                list.clear()
            }
        }

        if (requiresRecreation) {
            requiresRecreation = false
            recreatePanel()
        }

        if (context.isInCombat && Global.getCombatEngine().isCombatOver) {
            close()
        }
    }



    private fun resetCompletion() {
        codeIndex = 0
        dismissedCodeMenu = false
        explicitSuggestions = false
        completionSelectorIndex = 0
        suggestionsForTabCycle.clear()
        befAtTabCycle = ""
        aftAtTabCycle = ""
        fullAtTabCycle = ""
        usedArrowsDuringTabCycle = false
    }

    private fun complete(matches: List<String>) {
        explicitSuggestions = false
        if (matches.isEmpty()) return
        if (useTabCycling && !usedArrowsDuringTabCycle) {
            if (suggestionsForTabCycle.isEmpty()) {
                befAtTabCycle = getWordBeforeCursor()
                aftAtTabCycle = getWordAfterCursor()
                fullAtTabCycle = getFullWordAtCursor()
            } else {
                completionSelectorIndex = (completionSelectorIndex + 1) % matches.size
            }
        }
        usedArrowsDuringTabCycle = false
        completionSelectorIndex = completionSelectorIndex.coerceIn(matches.indices)
        val completion = matches[matches.lastIndex - completionSelectorIndex]
        val space = if (useTabCycling) "" else " "
        editor.replace(completion + space, getWordBeforeIndex(), cursorIndex + getWordAfterIndex())
        if (useTabCycling && suggestionsForTabCycle.isEmpty()) suggestionsForTabCycle.addAll(matches)
        Global.getSoundPlayer().playUISound("ui_button_mouseover", 1f, 0.9f)
    }

    private var draft: CommandEditor? = null
    private fun browseHistory(direction: Int) {
        val target = (lastCommandIndex + direction).coerceIn(0, lastCommands.size)
        if (target == lastCommandIndex) return
        if (lastCommandIndex == 0) {
            lastCommand = input
            draft = editor
            editor = CommandEditor()
        }
        lastCommandIndex = target
        if (target == 0) {
            editor = draft ?: CommandEditor().apply { load(lastCommand) }
            draft = null
        } else editor.load(lastCommands[target - 1])
        resetCompletion()
        Global.getSoundPlayer().playUISound("ui_button_mouseover", 1f, 0.9f)
    }

    private fun submit() {
        val command = ClipboardRunCodeFix.normalizeCommand(input)
        if (ConsoleV2Settings.draftRecovery != "Off") EditorDrafts.save(context, null)
        // The history command may set input and cursorIndex during parseInput.
        editor.load("")
        resetCompletion()
        lastCommandIndex = 0
        lastCommand = ""
        draft = null
        val line = if (command.startsWith("runcode ", true)) command else command.replace('\n', ' ')
        val observer = if (learning) listeners.filterIsInstance<CompletionListener>().firstOrNull() else null
        fun execute() = Console.parseInput(line, context)
        if (observer == null) {
            execute()
        } else {
            val submitted = line.trim()
            if (observer.observe(submitted, Console.getSettings().commandSeparator, ::execute)) {
                CompletionStore.remember(context, submitted)
            }
        }
        if (command.isNotBlank() && !command.startsWith("history", true) &&
            lastCommands.firstOrNull()?.trim() != command.trim()) {
            lastCommands.add(0, command)
            if (lastCommands.size > maxSavedCommands) lastCommands.removeLast()
            lastCommandsJson.put(COMMAND_HISTORY_KEY, lastCommands)
            lastCommandsJson.save()
        }
    }

    private fun edit(event: InputEventAPI): Boolean {
        return try {
            editor.handle(event.eventValue, event.isCtrlDown, event.isShiftDown, event.isAltDown,
                { layout() }, ClipboardRunCodeFix::readClipboard) {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(it), null)
            }
        } catch (e: Exception) {
            Console.showException("Could not edit console input", e)
            true
        }
    }

    private fun processSearch(event: InputEventAPI) {
        val find = search
        val key = event.eventValue
        if (find == null) {
            val history = if (learning) (lastCommands + learned.history).distinct() else lastCommands.toList()
            search = CompletionSearch(editor, history)
            editor = CommandEditor()
            resetCompletion()
        } else if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_RETURN || key == Keyboard.KEY_TAB) {
            if (event.isRepeat) return
            val match = find.current
            if (key != Keyboard.KEY_ESCAPE && match == null) return
            editor = find.original
            search = null
            if (key != Keyboard.KEY_ESCAPE && match != null) {
                editor.replace(match, 0, input.length)
                lastCommandIndex = 0
                draft = null
            }
        } else if (key == Keyboard.KEY_UP || EditorKey.SEARCH.matches(event)) {
            find.cycle(1)
        } else if (key == Keyboard.KEY_DOWN) {
            find.cycle(-1)
        } else {
            val before = input
            if (!edit(event) && (!event.isCtrlDown || event.isAltDown) && isValidChar(event.eventChar))
                editor.replace(event.eventChar.toString())
            if (before != input) find.filter(input)
        }
    }

    private fun openBrowser(inspect: Boolean) {
        val pages = try {
            if (inspect) EntityInspector.pages(context, targets)
            else catalog ?: EntityCatalog.pages(Global.getSettings()).also { catalog = it }
        } catch (e: RuntimeException) {
            Console.showException("Could not read console entity data", e)
            return
        }
        val picker = EntityBrowser(browser?.original ?: editor, inspect, pages)
        browser = picker
        editor = CommandEditor().apply { load(picker.initialQuery) }
        resetCompletion()
    }

    private fun processBrowser(event: InputEventAPI, binding: EditorKey?) {
        val key = event.eventValue
        if (binding == EditorKey.PICK || binding == EditorKey.INSPECT) {
            if (!event.isRepeat) openBrowser(binding == EditorKey.INSPECT)
            return
        }
        val picker = browser ?: return
        when {
            key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_RETURN -> {
                if (event.isRepeat) return
                if (key == Keyboard.KEY_RETURN) {
                    if (picker.current == null) return
                    picker.insert()
                    lastCommandIndex = 0
                    draft = null
                }
                editor = picker.original
                browser = null
            }
            key == Keyboard.KEY_TAB -> picker.cycle(if (event.isShiftDown) -1 else 1, input)
            key == Keyboard.KEY_UP -> picker.move(-1)
            key == Keyboard.KEY_DOWN -> picker.move(1)
            key == Keyboard.KEY_PRIOR -> picker.move(-EntityBrowser.PAGE_SIZE)
            key == Keyboard.KEY_NEXT -> picker.move(EntityBrowser.PAGE_SIZE)
            key == Keyboard.KEY_C && event.isCtrlDown -> {
                val id = picker.current?.id ?: return
                picker.message = try {
                    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(id), null)
                    "Copied  $id"
                } catch (_: Exception) {
                    "Clipboard unavailable. Enter inserts the ID into your draft."
                }
            }
            else -> {
                val before = input
                if (!edit(event) && (!event.isCtrlDown || event.isAltDown) && isValidChar(event.eventChar))
                    editor.replace(event.eventChar.toString())
                if (input != before) picker.filter(input)
            }
        }
    }

    override fun processInput(events: MutableList<InputEventAPI>) {
        val previousSelector = completionSelectorIndex
        val previousOutput = output
        var updatedCursor = false
        for (event in events) {
            if (event.isConsumed || !event.isKeyboardEvent || !(event.isKeyDownEvent || event.isRepeat)) continue
            val key = event.eventValue
            if (event.isModifierKey) continue
            val binding = if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_ESCAPE) null
                else EditorKey.values().firstOrNull { it.matches(event) }
            if (browser != null || (search == null && (binding == EditorKey.PICK || binding == EditorKey.INSPECT))) {
                processBrowser(event, binding)
                updatedCursor = true
                event.consume()
                if (browser == null) break
                continue
            }
            if (search != null || binding == EditorKey.SEARCH) {
                processSearch(event)
                updatedCursor = true
                event.consume()
                // An accepted result is a draft. Never pass the accepting Enter on to submit().
                if (search == null) break
                continue
            }
            val historyKey = key == Keyboard.KEY_UP || key == Keyboard.KEY_DOWN
            val code = if (key == Keyboard.KEY_ESCAPE || historyKey || binding == EditorKey.COMPLETE) codeMenu() else null
            if (key == Keyboard.KEY_ESCAPE) {
                if (code == null) break
                dismissedCodeMenu = true
                updatedCursor = true
                event.consume()
                continue
            }
            val before = input
            val beforeCursor = cursorIndex
            val beforeStart = editor.start
            val beforeEnd = editor.end
            when {
                binding == EditorKey.RESTORE -> {
                    if (!event.isRepeat && recoverDraft(true)) updatedCursor = true
                }
                binding == EditorKey.SUGGEST -> {
                    resetCompletion()
                    explicitSuggestions = true
                    updatedCursor = true
                }
                binding == EditorKey.COMPLETE -> {
                    if (code != null) {
                        code.accept(editor, codeIndex)
                        resetCompletion()
                        dismissedCodeMenu = true
                    } else complete(visibleSuggestions())
                    updatedCursor = true
                }
                (binding == EditorKey.ACCEPT || binding == EditorKey.WORD) &&
                    !editor.selected && cursorIndex == input.length -> {
                    if (!event.isRepeat) {
                        val suffix = prediction()
                        if (suffix.isNotEmpty()) {
                            editor.replace(if (binding == EditorKey.WORD) CompletionMemory.nextWord(suffix) else suffix)
                            resetCompletion()
                        }
                    }
                }
                binding == EditorKey.OLDER -> browseHistory(1)
                binding == EditorKey.NEWER -> browseHistory(-1)
                code != null && historyKey && !event.isShiftDown && !event.isCtrlDown && !event.isAltDown -> {
                    val count = code.choices.size
                    codeIndex = (codeIndex + (if (key == Keyboard.KEY_UP) -1 else 1) + count) % count
                    updatedCursor = true
                }
                edit(event) -> {
                    if (input != before || cursorIndex != beforeCursor ||
                        editor.start != beforeStart || editor.end != beforeEnd) resetCompletion()
                }
                historyKey -> {
                    val matches = visibleSuggestions()
                    val direction = if (key == Keyboard.KEY_UP) -1 else 1
                    if (matches.isEmpty()) browseHistory(-direction)
                    else {
                        usedArrowsDuringTabCycle = suggestionsForTabCycle.isNotEmpty()
                        completionSelectorIndex = (completionSelectorIndex + direction + matches.size) % matches.size
                    }
                }
                key == Keyboard.KEY_RETURN && event.isShiftDown -> {
                    editor.replace("\n")
                    resetCompletion()
                }
                key == Keyboard.KEY_RETURN -> {
                    event.consume()
                    if (!event.isRepeat) submit()
                    updatedCursor = true
                    break
                }
                (!event.isCtrlDown || event.isAltDown) && isValidChar(event.eventChar) -> {
                    editor.replace(event.eventChar.toString())
                    resetCompletion()
                }
            }
            if (!historyKey && binding != EditorKey.OLDER && binding != EditorKey.NEWER && input != before) {
                lastCommandIndex = 0
                draft = null
            }
            if (cursorIndex != beforeCursor || editor.start != beforeStart || editor.end != beforeEnd)
                updatedCursor = true
            event.consume()
        }

        if (output != previousOutput) {
            previousScroller = -1f
        }

        if (completionSelectorIndex != previousSelector) {
            Global.getSoundPlayer().playUISound("ui_button_mouseover", 1f, 0.9f)
        }

        if (input != lastInput || updatedCursor || completionSelectorIndex != previousSelector || output != previousOutput) {

            if (browsing) {
                compileJob?.cancel()
                compileError = ""
            } else if (input != lastInput) updateCompilePreview()
            cursorBlink = true
            cursorBlinkInterval.elapsed = 0f
            lastInput = input
            recreatePanel()
        }

        //Consume unconsumed keys to prevent interacting with other elements
        for (event in events)
        {
            if (event.isConsumed) continue
            if (event.isKeyDownEvent && event.eventValue == Keyboard.KEY_ESCAPE)
            {
                event.consume()
                close()
                break
            }
            if (event.isKeyboardEvent)
            {
                event.consume()
            }
            if (event.isMouseMoveEvent || event.isMouseDownEvent || event.isMouseScrollEvent)
            {
                event.consume()
            }
        }
    }

    private fun getSubstringBeforeCursor() = input.substring(0, cursorIndex)

    private fun getSubstringAfterCursor() = input.substring(cursorIndex)

    private fun updateCompilePreview() {
        //cancel previous compile job as it will no longer provide the correct message
        if (compileJob != null) {
            if (compileJob?.isCancelled == false) {
                compileJob?.cancel()
            }
        }

        var isRuncode = input.lowercase().trimStart().startsWith("runcode")
        if (isRuncode && ConsoleV2Settings.showCompileErrors) {
            //remove the "runcode" part

            var runcodeIndex = input.lowercase().indexOf("runcode") + "runcode".length

            if (runcodeIndex != -1) {
                var toCompile = input.substring(runcodeIndex, input.length).trim()
                if (!toCompile.endsWith(";")) {
                    toCompile += ";"
                }

                // Macro support
                if (toCompile.contains("$")) {
                    //System.out.println("Replacing macros");
                    for ((key, value) in RunCode.macros) {
                        //System.out.println(tmp.getKey() + ": " + tmp.getValue());
                        toCompile = toCompile.replace(key, value)
                    }
                }

                if (toCompile.isNotBlank()) {

                    //Run compilation on another coroutine to prevent lag
                    compileJob = compileScope.launch {
                        delay(100) //Short delay to cancel in case other input arrived and to make the error display less flashing
                        if (isActive) {
                            try {
                                ClipboardRunCodeFix.preview(RunCode.eval, toCompile)
                                compileError = ""
                            } catch (e: CompileException) {
                                compileError = e.message ?: ""
                            } catch (e: Exception) {

                            }
                            requiresRecreation = true
                        }
                    }
                }
            }
        }
    }

    private fun isValidChar(char: Char?) : Boolean
    {
        if (char == null || char.isISOControl())
        {
            return false
        }

        return char == '?' || fontSmall.getChar(char) != fontSmall.fallbackChar
    }

    override fun render(alphaMult: Float) {
        super.render(alphaMult)

    }

    override fun renderBelow(alphaMult: Float) {

        //Screen texture can be unloaded if graphicslib shaders are disabled, causing a blackscreen
        if (graphicsLib && ShaderLib.getScreenTexture() != 0) {
            //Shader

            ShaderLib.beginDraw(shader);

            GL20.glUniform2f(GL20.glGetUniformLocation(shader, "resolution"), ShaderLib.getInternalWidth().toFloat(), ShaderLib.getInternalHeight().toFloat())

            var blurInt = 1
            if (!ConsoleV2Settings.enableBackgroundBlur) blurInt = 0
            GL20.glUniform1i(GL20.glGetUniformLocation(shader, "displayBlur"), blurInt)

            GL13.glActiveTexture(GL13.GL_TEXTURE0 + 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, ShaderLib.getScreenTexture());

            //Might Fix Incompatibilities with odd drivers
            GL20.glValidateProgram(shader)
            if (GL20.glGetProgrami(shader, GL20.GL_VALIDATE_STATUS) == GL11.GL_FALSE) {
                ShaderLib.exitDraw()
                return
            }

            GL11.glDisable(GL11.GL_BLEND);
            var verticalPassLoc = GL20.glGetUniformLocation(shader, "verticalPass");
            GL20.glUniform1i(verticalPassLoc, 0);
            GL20.glUniform1f(GL20.glGetUniformLocation(shader, "darkening"), 1f)
            ShaderLib.screenDraw(ShaderLib.getScreenTexture(), GL13.GL_TEXTURE0);
            GL20.glUniform1i(verticalPassLoc, 1);
            GL20.glUniform1f(GL20.glGetUniformLocation(shader, "darkening"), 1f-ConsoleV2Settings.backgroundDarkening)
            ShaderLib.screenDraw(ShaderLib.getScreenTexture(), GL13.GL_TEXTURE0);
            ShaderLib.exitDraw();
        }
        //No GraphicsLib or Disabled Shaders
        else {
            var color = Color.black
            var alpha = ConsoleV2Settings.backgroundDarkening

            GL11.glPushMatrix()
            GL11.glDisable(GL11.GL_TEXTURE_2D)
            GL11.glDisable(GL11.GL_CULL_FACE)


            GL11.glEnable(GL11.GL_BLEND)
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)

            GL11.glColor4f(color.red / 255f,
                color.green / 255f,
                color.blue / 255f,
                color.alpha / 255f * (alphaMult * alpha))

            GL11.glRectf(0f, 0f , Global.getSettings().screenWidth, Global.getSettings().screenHeight)

            GL11.glPopMatrix()
        }
    }

    public fun close() {
        saveDraft()
        compileScope.cancel()

       /* placeHolderDialog?.dismiss()
        placeHolderDialog = null*/

        if (placeHolderDialog != null) {
            ReflectionUtils.invoke("dismiss", placeHolderDialog!!, 0)
            placeHolderDialog = null
        }

        if (Global.getCurrentState() == GameState.COMBAT) {
            if (!wasPaused) Global.getCombatEngine().isPaused = false
            //Global.getCombatEngine().viewport.isExternalControl = false
            //ReflectionUtils.set("hideHud", state, false)
        }

        if (Global.getCurrentState() == GameState.CAMPAIGN) {
            Global.getSector().isPaused = wasPaused;
        }

        instance = null
        parent.getParent()?.removeComponent(parent)
    }


    private fun getRAMText(): String =
        "${asString(memory.heapMemoryUsage)}"
    //"  |  Non-heap: ${asString(memory.nonHeapMemoryUsage)}"

    private fun getRAMColor(usage: MemoryUsage): Color = with(usage) {
        val total = Math.max(max, committed)
        val portion = used / total
        val remaining = total - used
        return when {
            (remaining < (1024 * 1024 * 200) || portion > 0.9) -> Color.RED
            (remaining < (1024 * 1024 * 400) || portion > 0.8) -> Color.YELLOW
            else -> Color.GREEN
        }
    }

    private fun getVRAMText(): String = "${asString(gpuInfo.getFreeVRAM())}"

    private fun getVRAMColor(usage: GPUInfo): Color = with(usage)
    {
        val remaining = getFreeVRAM()
        return when {
            remaining <= 0 -> Color.RED
            remaining < 1024 * 1024 * 50 -> Color.ORANGE
            remaining < 1024 * 1024 * 100 -> Color.YELLOW
            else -> Color.GREEN
        }
    }

    private fun asString(size: Long): String {
        if (size <= 0) return "0 B"
        val units = arrayOf("B", "kB", "MB", "GB", "TB")
        val digitGroups = (Math.log10(size.toDouble()) / Math.log10(1024.0)).toInt()
        val digits = size / Math.pow(1024.0, digitGroups.toDouble())
        return "${byteFormat.format(digits)} ${units[digitGroups]}"
    }

    // Creates readable memory usage string; ex: "8% (248.6 MB/2.9 GB)"
    private fun asString(usage: MemoryUsage): String = with(usage) {
        val percent = DecimalFormat.getPercentInstance().format(used / Math.max(max, committed).toDouble())
        "$percent (${asString(used)}/${asString(Math.max(max, committed))})"
    }
}