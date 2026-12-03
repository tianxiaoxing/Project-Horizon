package com.droiddeck.launcher.input

import android.content.Context
import com.droiddeck.launcher.session.NoSteamLaunch

/** Per-game keyboard controls for PC titles that do not respond to the emulated gamepad. */
object PcScreenPad {
    private val keys = mapOf(
        InputControl.UP to InputAction.Keys(listOf(103)),
        InputControl.RIGHT to InputAction.Keys(listOf(106)),
        InputControl.DOWN to InputAction.Keys(listOf(108)),
        InputControl.LEFT to InputAction.Keys(listOf(105)),
        InputControl.A to InputAction.Keys(listOf(28)),
        InputControl.B to InputAction.Keys(listOf(1)),
        InputControl.X to InputAction.Keys(listOf(57)),
        InputControl.Y to InputAction.Keys(listOf(29)),
        InputControl.LB to InputAction.Keys(listOf(56)),
        InputControl.RB to InputAction.Keys(listOf(42)),
        InputControl.START to InputAction.Keys(listOf(1)),
        InputControl.LS to InputAction.Directions(103, 106, 108, 105),
    )

    fun enabled(context: Context, id: Long, exe: String): Boolean =
        context.getSharedPreferences("horizon_pc_screen_pad", Context.MODE_PRIVATE)
            .getBoolean(id.toString(), exe.substringAfterLast('/').equals("opentyrian.exe", ignoreCase = true))

    fun setEnabled(context: Context, id: Long, value: Boolean) {
        context.getSharedPreferences("horizon_pc_screen_pad", Context.MODE_PRIVATE).edit()
            .putBoolean(id.toString(), value).apply()
    }

    fun forSession(
        context: Context, profile: InputProfile, program: String?, args: List<String>, layout: SavedInputLayout?,
    ): InputProfile {
        if (program != NoSteamLaunch.PROTON_RUN) return profile
        val id = NoSteamLaunch.scopeOf(program, args)?.toLongOrNull() ?: return profile
        val exe = args.indexOf("--").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }.orEmpty()
        if (!enabled(context, id, exe)) return profile
        return mapKeyboard(profile, layout?.elements.orEmpty())
    }

    internal fun mapKeyboard(profile: InputProfile, elements: List<InputSurfaceElement>): InputProfile {
        val role = InputRole.PRIMARY
        val byControl = keys.mapNotNull { (control, key) ->
            val native = profile.action(role, control) as? InputAction.Native ?: return@mapNotNull null
            (if (native.target == null) key else keys[native.target])?.takeIf { it.validFor(control) }
                ?.let { control to it }
        }.toMap()
        val mapped = elements.mapNotNull { element ->
            val native = profile.elementAction(role, element.id, element.control) as? InputAction.Native
                ?: return@mapNotNull null
            val replacement = keys[native.target ?: element.control]
            replacement?.takeIf { it.validFor(element.control) }?.let { element.id to it }
        }.toMap()
        return profile.copy(
            bindings = profile.bindings + (role to (profile.bindings[role].orEmpty() + byControl)),
            elements = profile.elements + (role to (profile.elements[role].orEmpty() + mapped)),
        )
    }
}
