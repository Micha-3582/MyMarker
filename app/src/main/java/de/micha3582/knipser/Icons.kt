package de.micha3582.knipser

import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.View
import androidx.core.graphics.PathParser

/** Schlichte Linien-Symbole im 24×24-Raster (gleiche Strichstärke, gleiche Größe). */
object Ic {
    const val OPEN = "M3,7 H10 L12,9 H21 V19 H3 Z"
    const val UNDO = "M5,10 H14 A5,5 0 0 1 14,20 H9 M5,10 L9,6 M5,10 L9,14"
    const val REDO = "M19,10 H10 A5,5 0 0 0 10,20 H15 M19,10 L15,6 M19,10 L15,14"
    const val TRASH = "M5,7 H19 M10,7 V4 H14 V7 M7,7 L8,20 H16 L17,7 M10,11 V16 M14,11 V16"
    const val FIT = "M4,9 V4 H9 M15,4 H20 V9 M20,15 V20 H15 M9,20 H4 V15"
    const val ZOOM = "M10,4 A6,6 0 1 0 10,16 A6,6 0 1 0 10,4 Z M15,15 L20,20 M7.5,10 H12.5 M10,7.5 V12.5"
    const val SHARE = "M18,5 A2,2 0 1 0 18,9 A2,2 0 1 0 18,5 M6,10 A2,2 0 1 0 6,14 A2,2 0 1 0 6,10 M18,15 A2,2 0 1 0 18,19 A2,2 0 1 0 18,15 M8,11 L16,8 M8,13 L16,16"
    const val SAVE = "M5,4 H17 L20,7 V20 H5 Z M8,4 V9 H15 V4 M8,20 V14 H17 V20"
    const val MORE = "M12,5 A1,1 0 1 0 12,5.01 M12,12 A1,1 0 1 0 12,12.01 M12,19 A1,1 0 1 0 12,19.01"
    const val POINTER = "M6,3 L6,19 L10,15 L13,21 L15.5,20 L12.5,14 L18,14 Z"
    const val LOCK = "M6,11 H18 V20 H6 Z M8,11 V8 A4,4 0 0 1 16,8 V11"
    const val UNLOCK = "M6,11 H18 V20 H6 Z M8,11 V8 A4,4 0 0 1 15.5,6.5"
    const val ARROW = "M20,4 L11.5,6.9 L15.7,8.3 L17.1,12.5 Z M3.68,19.68 L4.32,20.32 L16.02,8.62 L15.38,7.98 Z"   // Pfeil „Modern“, gefüllt
    const val RECT = "M5,6 H19 V18 H5 Z"
    const val ELLIPSE = "M3,12 A9,6 0 1 0 21,12 A9,6 0 1 0 3,12"
    const val LINE = "M4,20 L20,4"
    const val PEN = "M3,17 C6,5 9,5 12,12 S18,19 21,7"
    const val MARKER = "M14,4 L20,10 L11,19 L5,19 L5,13 Z M5,21 H19"
    const val TEXT = "M5,6 V4 H19 V6 M12,4 V20 M9,20 H15"
    const val NUMBER = "M12,3 A9,9 0 1 0 12,21 A9,9 0 1 0 12,3 M10,10 L12.5,8 V16"
    const val PIXEL = "M4,4 h6 v6 h-6 z M14,4 h6 v6 h-6 z M9,9 h6 v6 h-6 z M4,14 h6 v6 h-6 z M14,14 h6 v6 h-6 z"
    const val SOFTEN = "M12,3 C16,8 19,11 19,14.5 A7,7 0 0 1 5,14.5 C5,11 8,8 12,3 Z"
    const val DIM = "M5,5 V19 M19,5 V19 M5,15 H19 M5,15 L9,13 M5,15 L9,17 M19,15 L15,13 M19,15 L15,17"
    const val FRONT = "M8,8 H20 V20 H8 Z M4,16 V4 H16 V8"
    const val BACK = "M4,4 H16 V16 H4 Z M8,20 H20 V8 H16"
    const val IMAGE = "M4,5 H20 V19 H4 Z M4,16 L9,11 L13,15 L16,12 L20,16 M15,9 A1,1 0 1 0 15,9.01"
    const val CROP = "M7,3 V17 H21 M3,7 H17 V21"
    const val FILL = "M5,12 L12,5 L18,11 L11,18 Z M18,13 C19.5,15 20,16 19,17 C18,18 17,17 17,16 C17,15 17.5,14 18,13 Z"
    const val PIPETTE = "M15,4 L20,9 M13,6 L18,11 L9,20 H4 V15 Z"
    const val CHECK = "M5,12 L10,17 L19,7"
}

/** Quadratischer Symbol-Knopf, optional mit kleiner Beschriftung darunter. */
class IconButton(ctx: Context, path: String, private val label: String? = null, private val hint: String? = label) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val p = PathParser.createPathFromPathData(path)
    private val ip = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 10f * d }
    private val bgp = Paint(Paint.ANTI_ALIAS_FLAG)
    var active = false; set(v) { field = v; invalidate() }
    var iconDp = 24f
    var locked = false; set(v) { field = v; invalidate() }
    var fillIcon = false
    var iconColor: Int? = null
    private val m = Matrix()

    init {
        isClickable = true; isFocusable = true
        contentDescription = hint
        if (Build.VERSION.SDK_INT >= 26 && hint != null) tooltipText = hint
        minimumWidth = (44 * d).toInt()
    }
    override fun setEnabled(e: Boolean) { super.setEnabled(e); alpha = if (e) 1f else 0.35f }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val pad = 3 * d
        if (active) { bgp.color = Color.parseColor("#1E88E5"); c.drawRoundRect(pad, pad, w - pad, h - pad, 8 * d, 8 * d, bgp) }
        else if (isPressed) { bgp.color = Color.parseColor("#3C3C3C"); c.drawRoundRect(pad, pad, w - pad, h - pad, 8 * d, 8 * d, bgp) }
        val isz = iconDp * d
        val top = if (label != null) (h - isz - 12 * d) / 2 + 1 * d else (h - isz) / 2
        m.reset(); m.setScale(isz / 24f, isz / 24f); m.postTranslate((w - isz) / 2, top)
        val q = Path(p); q.transform(m)
        ip.color = iconColor ?: Color.WHITE
        ip.style = if (fillIcon) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        ip.strokeWidth = 1.9f * d * (if (fillIcon) .5f else 1f)
        c.drawPath(q, ip)
        if (locked) { bgp.color = Color.parseColor("#FDD835"); c.drawCircle(w - 10 * d, 10 * d, 4 * d, bgp) }
        if (label != null) { tp.color = if (active) Color.WHITE else Color.parseColor("#BBBBBB"); c.drawText(label, w / 2, h - 7 * d, tp) }
    }
    override fun setPressed(pr: Boolean) { super.setPressed(pr); invalidate() }
}
