package org.lazywizard.console.overlay.v2.panels

import com.fs.starfarer.api.input.InputEventAPI
import org.lwjgl.input.Keyboard
import java.lang.reflect.Proxy

/** Mirror Starsector's consumed-event guard, including a second consume(). */
private fun strictEvent(key: Int? = null, repeat: Boolean = false, down: Boolean = true,
                        mouse: String? = null): InputEventAPI {
    var consumed = false
    val api = InputEventAPI::class.java
    return Proxy.newProxyInstance(api.classLoader, arrayOf(api)) { _, method, _ ->
        if (method.name == "isConsumed") return@newProxyInstance consumed
        check(!consumed) { "Read ${method.name} on a consumed event" }
        when (method.name) {
            "consume" -> { consumed = true; null }
            "isRepeat" -> repeat
            "isKeyboardEvent" -> key != null
            "isKeyDownEvent" -> key != null && down
            "getEventValue" -> key
            "isMouseMoveEvent", "isMouseDownEvent", "isMouseScrollEvent" -> method.name == mouse
            else -> error("Unexpected input accessor ${method.name}")
        }
    } as InputEventAPI
}

fun checkInputEvents() {
    val press = strictEvent(Keyboard.KEY_RETURN)
    val repeat = strictEvent(Keyboard.KEY_RETURN, repeat = true)
    check(press.consumeEnterPress() && press.isConsumed)
    check(!repeat.consumeEnterPress() && repeat.isConsumed)

    val queued = listOf(press, repeat, strictEvent(Keyboard.KEY_RETURN, down = false),
        strictEvent(Keyboard.KEY_LSHIFT), strictEvent(Keyboard.KEY_A),
        strictEvent(mouse = "isMouseMoveEvent"), strictEvent(mouse = "isMouseDownEvent"),
        strictEvent(mouse = "isMouseScrollEvent"))
    check(!consumeRemainingInput(queued))
    check(queued.all { it.isConsumed })
    val escape = strictEvent(Keyboard.KEY_ESCAPE)
    check(consumeRemainingInput(queued + escape) && escape.isConsumed)
    check(!consumeRemainingInput(listOf(escape)))
    println("Strict consumed-event, Enter repeat, queued input and Escape tests passed")
}
