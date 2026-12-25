package org.lazywizard.console.overlay.v2.panels

import com.fs.starfarer.api.Global
import com.fs.starfarer.api.graphics.SpriteAPI
import org.lazywizard.console.overlay.v2.font.ConsoleFont
import org.lwjgl.opengl.GL11
import java.awt.Color
import kotlin.math.min

/** A fixed-height result list, with space reserved on the right for the current sprite. */
internal class EntityView(private val browser: EntityBrowser, private val width: Float) {
    private val accent = Color(148, 216, 249)
    private val selected = Color(242, 250, 255)
    private val previewSize = if (width >= 680f) 104f else 0f
    private val sprite: SpriteAPI? = browser.spritePath?.takeIf { previewSize > 0 && it.isNotBlank() }?.let {
        try {
            Global.getSettings().getSprite(it)
        } catch (_: RuntimeException) {
            null // Some mods use custom rendering or unloaded textures.
        }
    }

    private fun String.fit(columns: Int): String {
        val plain = replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        return if (plain.length > columns) plain.take(columns - 3) + "..." else plain.padEnd(columns)
    }

    fun prepare(draw: ConsoleFont.DrawableString) {
        val cell = draw.font.calcWidth(" ", draw.fontSize)
        val columns = ((width - previewSize - 16f) / cell).toInt().coerceAtLeast(36)
        val full = ((width - 10f) / cell).toInt().coerceAtLeast(columns)
        val name = min(32, columns * 3 / 10)
        val id = min(50, columns * 4 / 10)
        val source = columns - name - id - 6
        fun row(marker: String, a: String, b: String, c: String) =
            marker + a.fit(name) + "  " + b.fit(id) + "  " + c.fit(source) + "\n"

        draw.maxWidth = Float.MAX_VALUE
        draw.text = ""
        draw.append(browser.title.fit(columns) + "\n", accent)
        val field = if (browser.inspecting) "FIELD" else "NAME"
        val meta = if (browser.inspecting) "DETAIL" else "SOURCE MOD"
        draw.append(row("  ", field, "ID", meta), Color(149, 166, 180))
        for (i in browser.firstVisible until browser.firstVisible + EntityBrowser.PAGE_SIZE) {
            val item = browser.matches.getOrNull(i)
            when {
                item == null -> draw.append(if (i == 0) "  No matches. Try another filter or Tab.\n" else "\n")
                i == browser.index -> draw.append(row("> ", item.name, item.id, item.source), selected)
                else -> draw.append(row("  ", item.name, item.id, item.source))
            }
        }
        val pick = browser.current
        val details = if (browser.inspecting) browser.page.description else
            listOfNotNull(pick?.kind, pick?.detail, pick?.source).filter { it.isNotBlank() }.joinToString(" / ")
        draw.append(details.fit(columns) + "\n")
        draw.append((browser.message.ifEmpty { pick?.id.orEmpty() }).fit(full) + "\n", accent)
        val page = if (browser.inspecting) "target" else "category"
        draw.append("Tab $page    Up/Down select    Enter insert    Ctrl+C copy ID    Esc back".fit(full))
    }

    fun render(left: Float, top: Float, draw: ConsoleFont.DrawableString) {
        val y = top - (2 + browser.index - browser.firstVisible) * draw.fontSize
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT or GL11.GL_COLOR_BUFFER_BIT or GL11.GL_CURRENT_BIT or GL11.GL_TEXTURE_BIT)
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D)
            GL11.glDisable(GL11.GL_CULL_FACE)
            GL11.glEnable(GL11.GL_BLEND)
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA)
            if (browser.current != null) {
                GL11.glColor4f(0.14f, 0.39f, 0.58f, 0.65f)
                GL11.glRectf(left - 2f, y - draw.fontSize, left + width - previewSize - 10f, y)
            }
            if (sprite != null && sprite.width > 0f && sprite.height > 0f) {
                GL11.glEnable(GL11.GL_TEXTURE_2D)
                val scale = previewSize / maxOf(sprite.width, sprite.height)
                val x0 = left + width - previewSize / 2 - 6f
                val y0 = top - 4.5f * draw.fontSize
                val dx = sprite.width * scale / 2
                val dy = sprite.height * scale / 2
                // Do not resize or recolor the game's shared sprite.
                sprite.renderWithCorners(x0-dx, y0-dy, x0-dx, y0+dy, x0+dx, y0+dy, x0+dx, y0-dy)
            }
        } finally {
            GL11.glPopAttrib()
        }
        draw.draw(left, top)
    }
}
