package com.droiddeck.launcher.core

import android.content.Context
import android.os.Build
import android.content.pm.ActivityInfo
import android.view.InputDevice
import com.droiddeck.launcher.R
import com.droiddeck.launcher.input.PadBridge

object AppUiPrefs {
    const val DEFAULT_SCALE = 100
    val scales = listOf(75, 85, 100, 115, 125, 150)

    val orientationOptions = listOf(
        ActivityInfo.SCREEN_ORIENTATION_USER to R.string.setup_launcher_orientation_auto,
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to R.string.setup_orientation_portrait,
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE to R.string.setup_orientation_auto,
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to R.string.setup_orientation_landscape,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE to R.string.setup_orientation_reverse,
    )

    fun orientation(context: Context): Int =
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE)
            .getInt("orientation", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
            .takeIf { value -> orientationOptions.any { it.first == value } }
            ?: ActivityInfo.SCREEN_ORIENTATION_USER

    fun setOrientation(context: Context, value: Int) {
        require(orientationOptions.any { it.first == value })
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit().putInt("orientation", value).apply()
    }

    const val HOME_PAGE_LIBRARY = "horizon-library"
    const val HOME_PAGE_STEAM = "steam"
    const val HOME_PAGE_APPS = "android-apps"

    val homePageOptions = listOf(
        com.droiddeck.launcher.ui.HORIZON_HOME to R.string.horizon_game_home,
        HOME_PAGE_LIBRARY to R.string.horizon_game_library,
        HOME_PAGE_STEAM to R.string.rail_steam,
        HOME_PAGE_APPS to R.string.content_android_apps,
    )

    fun homePage(context: Context): String =
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE)
            .getString("home-page", null)
            .let { if (it == "games") HOME_PAGE_LIBRARY else it }
            .takeIf { value -> homePageOptions.any { it.first == value } }
            ?: com.droiddeck.launcher.ui.HORIZON_HOME

    fun setHomePage(context: Context, value: String) {
        require(homePageOptions.any { it.first == value })
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit().putString("home-page", value).apply()
    }

    fun hideHomeFromRecents(context: Context): Boolean =
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).getBoolean("hide-home-from-recents", false)

    fun setHideHomeFromRecents(context: Context, hidden: Boolean) {
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit().putBoolean("hide-home-from-recents", hidden).apply()
    }

    fun pageSwipe(context: Context): Boolean =
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).getBoolean("page-swipe", true)

    fun setPageSwipe(context: Context, on: Boolean) {
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit().putBoolean("page-swipe", on).apply()
    }

    const val HANDHELD_AUTO = 0
    const val HANDHELD_SIX = 1
    const val HANDHELD_OFF = 2
    const val HANDHELD_SEVEN = 3
    const val HANDHELD_FIVE = 4
    const val HANDHELD_Y700 = 5

    fun handheldMode(context: Context): Int =
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).getInt("handheld-mode", HANDHELD_AUTO)

    fun setHandheldMode(context: Context, mode: Int) {
        require(mode in HANDHELD_AUTO..HANDHELD_Y700)
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit().putInt("handheld-mode", mode).apply()
    }

    internal fun isY700(
        manufacturer: String = Build.MANUFACTURER, brand: String = Build.BRAND,
        model: String = Build.MODEL, device: String = Build.DEVICE, product: String = Build.PRODUCT,
    ): Boolean {
        fun name(value: String) = value.lowercase().filter { it.isLetterOrDigit() }
        if (name(manufacturer) != "lenovo" && name(brand) != "lenovo") return false
        return listOf(model, device, product).any {
            name(it).removePrefix("lenovo") == "tb321fu"
        }
    }

    internal fun y700Profile(mode: Int) = mode == HANDHELD_Y700 || (mode == HANDHELD_AUTO && isY700())

    internal fun y700PerformanceSupported(soc: String = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else ""): Boolean {
        if (Build.VERSION.SDK_INT < 31 || !isY700()) return false
        val chip = soc.lowercase().filter { it.isLetterOrDigit() }
        return chip.isEmpty() || chip == "unknown" ||
            chip.matches(Regex("(qualcomm)?(sm8650(ab|ac)?|snapdragon8gen3)"))
    }

    internal fun y700Performance(context: Context) = y700PerformanceSupported() &&
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).getBoolean("y700-performance", true)

    internal fun setY700Performance(context: Context, enabled: Boolean) {
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit().putBoolean("y700-performance", enabled).apply()
    }

    internal fun y700Pad(device: InputDevice?) = device != null &&
        device.supportsSource(InputDevice.SOURCE_GAMEPAD) && PadBridge.isFromController(device)

    internal fun resolveHandheld(mode: Int, connected: Boolean): Int = when {
        mode != HANDHELD_AUTO || !isY700() -> mode
        connected -> HANDHELD_Y700
        else -> HANDHELD_OFF
    }

    fun handheldEnabled(mode: Int): Boolean = when (mode) {
        HANDHELD_FIVE, HANDHELD_SIX, HANDHELD_SEVEN, HANDHELD_Y700 -> true
        HANDHELD_OFF -> false
        else -> isOdin(Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.DEVICE, Build.PRODUCT) ||
            (isY700() && InputDevice.getDeviceIds().any { y700Pad(InputDevice.getDevice(it)) })
    }

    internal fun isOdin(manufacturer: String, brand: String, model: String, device: String, product: String): Boolean {
        fun name(value: String) = value.lowercase().filter { it.isLetterOrDigit() }
        val ayn = listOf(manufacturer, brand).any { name(it).startsWith("ayn") }
        val family = Regex("(ayn)?odin[123]?(lite|base|pro|max|mini|portal|ultra)*")
        // An unrelated phone can use "odin" as an internal device codename.
        return family.matches(name(model)) || (ayn && listOf(device, product).any { family.matches(name(it)) })
    }

    fun controllerSearchKeyboard(context: Context): Boolean =
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).getBoolean("controller-search-keyboard", handheldEnabled(handheldMode(context)))

    fun setControllerSearchKeyboard(context: Context, enabled: Boolean) {
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit()
            .putBoolean("controller-search-keyboard", enabled).apply()
    }

    // Use Android's actual window size in dp. Never shrink a dense display or override a saved percentage.
    internal fun handheldScale(mode: Int, widthDp: Int, heightDp: Int): Int {
        if (!handheldEnabled(mode) || widthDp <= heightDp) return DEFAULT_SCALE
        val size = when {
            mode != HANDHELD_AUTO -> mode
            isY700() -> HANDHELD_Y700
            else -> odinSize(Build.MODEL, Build.PRODUCT, Build.DEVICE)
        }
        val targetHeight = when (size) {
            HANDHELD_FIVE -> 370
            HANDHELD_SEVEN -> 490
            HANDHELD_Y700 -> 640
            else -> 420
        }
        val heightRatio = if (size == HANDHELD_Y700) 10f / 16f else 9f / 16f
        val desired = 100f * minOf(heightDp.toFloat(), widthDp * heightRatio) / targetHeight
        return scales.filter { it >= DEFAULT_SCALE }.minBy { kotlin.math.abs(it - desired) }
    }

    internal fun odinSize(vararg names: String): Int = when {
        names.any { it.contains("portal", ignoreCase = true) } -> HANDHELD_SEVEN
        names.any { it.contains("mini", ignoreCase = true) } -> HANDHELD_FIVE
        else -> HANDHELD_SIX
    }

    const val SCALE_AUTO = 0

    internal val externalMargins = listOf(0, 2, 3, 5)
    internal data class ExternalUi(val scale: Int = SCALE_AUTO, val margin: Int = 0)

    internal fun externalUi(context: Context): ExternalUi {
        val prefs = context.getSharedPreferences("app-ui", Context.MODE_PRIVATE)
        return ExternalUi(
            prefs.getInt("external-scale", SCALE_AUTO).takeIf { it in scales } ?: SCALE_AUTO,
            prefs.getInt("external-margin", 0).takeIf { it in externalMargins } ?: 0,
        )
    }

    internal fun setExternalUi(context: Context, options: ExternalUi) {
        require(options.scale == SCALE_AUTO || options.scale in scales)
        require(options.margin in externalMargins)
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit()
            .putInt("external-scale", options.scale).putInt("external-margin", options.margin).apply()
    }

    fun launcherScaleChoice(context: Context): Int =
        if (context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).contains("scale")) scale(context) else SCALE_AUTO

    internal fun normalizeScale(percent: Int): Int = percent.takeIf { it in scales } ?: DEFAULT_SCALE

    fun scale(context: Context): Int = normalizeScale(
        context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).getInt("scale", DEFAULT_SCALE),
    )

    fun setScale(context: Context, percent: Int) {
        val prefs = context.getSharedPreferences("app-ui", Context.MODE_PRIVATE).edit()
        if (percent == SCALE_AUTO) prefs.remove("scale") else prefs.putInt("scale", normalizeScale(percent))
        prefs.apply()
    }
}
