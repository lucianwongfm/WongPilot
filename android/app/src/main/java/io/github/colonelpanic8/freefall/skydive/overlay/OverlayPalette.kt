package io.github.colonelpanic8.freefall.skydive.overlay

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.provider.Settings

internal fun overlayPermissionGranted(context: Context): Boolean = Build.VERSION.SDK_INT >= 26 && Settings.canDrawOverlays(context)

/** Fixed night palette for overlays floating over arbitrary apps. */
internal object OverlayPalette {
    const val SURFACE = 0xFF111214.toInt()
    const val LIGHT_CARD = 0xFFFFFAF2.toInt()
    const val BORDER = 0xFF4C463E.toInt()
    const val LIGHT_BORDER = 0xFF645644.toInt()
    const val RAISED = 0xFF282622.toInt()

    const val TEXT = 0xFFFFF8EC.toInt()
    const val DARK_TEXT = 0xFF241E17.toInt()
    const val MUTED = 0xFFC7BDAF.toInt()
    const val REPLY = 0xFFF6E9D6.toInt()

    const val BLUE = 0xFF73B4FF.toInt()
    const val ACCENT = 0xFFFFBC55.toInt()
    const val ORANGE = 0xFFFF873E.toInt()
    const val AMBER = 0xFFF2A33A.toInt()
    const val STOP = 0xFFD63A3A.toInt()
    const val ERROR_BORDER = 0xFFFF8C8C.toInt()

    const val TOGGLE_ON_FILL = 0xFF47321B.toInt()
    const val TOGGLE_ON_BORDER = 0xFFA17B45.toInt()
    const val TOGGLE_ON_TEXT = 0xFFFFDA96.toInt()

    const val FEEDBACK_RING = 0xFF4D9BFF.toInt()
    const val FEEDBACK_HALO = 0xB3FFFFFF.toInt()
    const val FEEDBACK_DOT = 0xFFFF702D.toInt()

    val INK_PALETTE =
        mapOf(
            "primary" to BLUE,
            "cyan" to Color.CYAN,
            "blue" to 0xFF4094FF.toInt(),
            "green" to 0xFF33D973.toInt(),
            "red" to 0xFFFF4040.toInt(),
            "yellow" to 0xFFFFD926.toInt(),
            "orange" to ORANGE,
            "purple" to 0xFFB859FF.toInt(),
            "pink" to 0xFFFF6BB8.toInt(),
            "magenta" to Color.MAGENTA,
            "white" to Color.WHITE,
            "black" to Color.BLACK,
            "gray" to Color.GRAY,
        )
}

/** Same vector as the app header, also when the controls collapse to a bead. */
internal class FreefallMarkView(
    context: Context,
) : android.widget.ImageView(context) {
    init {
        setImageResource(io.github.colonelpanic8.freefall.R.drawable.app_mark)
        scaleType = ScaleType.FIT_CENTER
    }
}
