package de.micha3582.knipser

import android.graphics.*
import androidx.core.graphics.PathParser
import kotlin.math.*

val ARROW_NAMES = arrayOf("Klassisch", "Spitz", "Offen", "Modern", "Punkt")
val FORM_NAMES = arrayOf("Rechteck", "Abgerundetes Rechteck", "Dreieck", "Raute", "Sechseck", "Stern", "Sprechblase", "Ellipse")
val DASH_NAMES = arrayOf("Durchgezogen", "Gestrichelt", "Gepunktet")

/** Umrisse der Formen im Einheitsquadrat 0..100 (wie im Windows-Knipser). */
private val FORM_GEOS = arrayOf(
    "M0,0 H100 V100 H0 Z",
    "",  // abgerundet: wird per addRoundRect gebaut
    "M50,0 L100,100 L0,100 Z",
    "M50,0 L100,50 L50,100 L0,50 Z",
    "M25,0 L75,0 L100,50 L75,100 L25,100 L0,50 Z",
    "M50,0 L61.2,34.5 L97.6,34.5 L68.2,55.9 L79.4,90.5 L50,69.1 L20.6,90.5 L31.8,55.9 L2.4,34.5 L38.8,34.5 Z",
    "M10,0 H90 Q100,0 100,10 V70 Q100,80 90,80 H40 L22,100 L28,80 H10 Q0,80 0,70 V10 Q0,0 10,0 Z",
    "")
/** Symbole für die Auswahl (24er Raster). */
val FORM_ICONS = arrayOf(
    "M5,6 H19 V18 H5 Z",
    "M8,6 H16 A3,3 0 0 1 19,9 V15 A3,3 0 0 1 16,18 H8 A3,3 0 0 1 5,15 V9 A3,3 0 0 1 8,6 Z",
    "M12,5 L20,19 H4 Z", "M12,4 L20,12 L12,20 L4,12 Z", "M8,5 H16 L21,12 L16,19 H8 L3,12 Z",
    "M12,3 L14.6,9.2 L21.3,9.7 L16.2,14 L17.8,20.5 L12,17 L6.2,20.5 L7.8,14 L2.7,9.7 L9.4,9.2 Z",
    "M6,5 H18 Q20,5 20,7 V13 Q20,15 18,15 H11 L7,19 V15 H6 Q4,15 4,13 V7 Q4,5 6,5 Z",
    "M3,12 A9,6 0 1 0 21,12 A9,6 0 1 0 3,12")

fun formPath(form: Int, r: RectF): Path {
    val p = when (form) {
        1 -> Path().apply { val rad = min(r.width(), r.height()) * 0.2f; addRoundRect(r, rad, rad, Path.Direction.CW) }
        7 -> Path().apply { addOval(r, Path.Direction.CW) }
        else -> {
            val q = PathParser.createPathFromPathData(FORM_GEOS[form])
            val m = Matrix(); m.setScale(r.width() / 100f, r.height() / 100f); m.postTranslate(r.left, r.top); q.transform(m); q
        }
    }
    return p
}

fun dashEffect(dash: Int, w: Float): PathEffect? = when (dash) {
    1 -> DashPathEffect(floatArrayOf(w * 3.2f, w * 2.2f), 0f)
    2 -> DashPathEffect(floatArrayOf(w * 0.1f, w * 2.2f), 0f)
    else -> null
}

class DrawCtx {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
}

/** Alle Elemente liegen in Bildkoordinaten und sind unveränderlich (Undo = alte Liste behalten). */
sealed class Element {
    abstract fun draw(c: Canvas, ctx: DrawCtx)
    abstract fun bounds(): RectF                 // Rahmen vor einer Drehung
    open val rot: Float get() = 0f
    abstract fun moved(dx: Float, dy: Float): Element
    /** Nur das ändern, was übergeben wird (null = unverändert), damit eine gezogene Größe erhalten bleibt. */
    open fun styled(newColor: Int?, newThick: Float?, unit: Float): Element = this
    open fun resized(r: RectF): Element = this   // neuer (ungedrehter) Rahmen
    open fun rotatedBy(deg: Float): Element = this
    open val color: Int? get() = null
    open fun thick(unit: Float): Float? = null
    open val canResize get() = true
    fun center() = bounds().let { PointF(it.centerX(), it.centerY()) }

    /** Punkt in das ungedrehte Bezugssystem des Elements. */
    fun unrot(x: Float, y: Float): PointF {
        if (rot == 0f) return PointF(x, y)
        val c = center(); val a = Math.toRadians(-rot.toDouble())
        val dx = x - c.x; val dy = y - c.y
        return PointF(c.x + (dx * cos(a) - dy * sin(a)).toFloat(), c.y + (dx * sin(a) + dy * cos(a)).toFloat())
    }
    open fun hit(x: Float, y: Float, tol: Float): Boolean {
        val q = unrot(x, y)
        return RectF(bounds()).apply { inset(-tol, -tol) }.contains(q.x, q.y)
    }
    protected inline fun rotated(c: Canvas, block: () -> Unit) {
        if (rot == 0f) block() else { val m = center(); c.save(); c.rotate(rot, m.x, m.y); block(); c.restore() }
    }
}

data class LineEl(val a: PointF, val b: PointF, override val color: Int, val width: Float,
                  val arrow: Boolean, val style: Int, val both: Boolean, val dash: Int = 0) : Element() {
    override fun draw(c: Canvas, ctx: DrawCtx) {
        val p = ctx.paint
        p.reset(); p.isAntiAlias = true; p.color = color; p.style = Paint.Style.STROKE
        p.strokeWidth = width; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        if (!arrow) { p.pathEffect = dashEffect(dash, width); c.drawLine(a.x, a.y, b.x, b.y, p); return }
        val u = width / thickUnit
        val len = hypot(b.x - a.x, b.y - a.y)
        // Linie endet am Ansatz der Spitze (bei Punkt in der Mitte), damit sie nicht über die Spitze hinausragt
        var sx = a.x; var sy = a.y; var ex = b.x; var ey = b.y
        if (len > 1f && style != 2) {
            val ux = (b.x - a.x) / len; val uy = (b.y - a.y) / len
            val cut = headLen(u) * (if (style == 4) 0.2f else 0.5f)
            ex -= ux * cut; ey -= uy * cut
            if (both) { sx += ux * cut; sy += uy * cut }
        }
        p.pathEffect = dashEffect(dash, width)
        c.drawLine(sx, sy, ex, ey, p)
        p.pathEffect = null
        head(c, p, b, a); if (both) head(c, p, a, b)
    }
    private val thickUnit get() = 1f
    private fun headLen(t: Float): Float = when (style) { 1 -> 18 + t * 4; 2 -> 12 + t * 3.5f; 3 -> 14 + t * 3.5f; 4 -> 0f; else -> 12 + t * 3 }
    private fun head(c: Canvas, p: Paint, tip: PointF, from: PointF) {
        var vx = from.x - tip.x; var vy = from.y - tip.y
        val l = hypot(vx, vy); if (l < 1f) return
        vx /= l; vy /= l
        p.strokeWidth = max(1f, width * 0.35f)
        if (style == 4) {
            p.style = Paint.Style.FILL; c.drawCircle(tip.x, tip.y, max(2.5f, 3f + width * 1.6f * 0.5f) * 1.2f, p); return
        }
        val half = Math.toRadians(when (style) { 1 -> 17.0; 3 -> 26.0; else -> 28.0 })
        val ln = headLen(width)
        fun rot(a: Double) = PointF((tip.x + (vx * cos(a) - vy * sin(a)) * ln).toFloat(), (tip.y + (vx * sin(a) + vy * cos(a)) * ln).toFloat())
        val p1 = rot(half); val p2 = rot(-half)
        val path = Path()
        if (style == 2) {
            p.style = Paint.Style.STROKE; p.strokeWidth = width
            path.moveTo(p1.x, p1.y); path.lineTo(tip.x, tip.y); path.lineTo(p2.x, p2.y)
        } else {
            p.style = Paint.Style.FILL_AND_STROKE
            path.moveTo(tip.x, tip.y); path.lineTo(p1.x, p1.y)
            if (style == 3) path.lineTo(tip.x + vx * ln * 0.68f, tip.y + vy * ln * 0.68f)
            path.lineTo(p2.x, p2.y); path.close()
        }
        c.drawPath(path, p)
    }
    override fun bounds() = RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    override fun moved(dx: Float, dy: Float) = copy(a = PointF(a.x + dx, a.y + dy), b = PointF(b.x + dx, b.y + dy))
    override fun styled(newColor: Int?, newThick: Float?, unit: Float) = copy(color = newColor ?: color, width = newThick?.let { it * unit } ?: width)
    override fun thick(unit: Float) = width / unit
    fun withEnd(i: Int, p: PointF) = if (i == 0) copy(a = p) else copy(b = p)
    override fun rotatedBy(deg: Float): LineEl {
        val c = center(); val r = Math.toRadians(deg.toDouble())
        fun f(q: PointF) = PointF((c.x + (q.x - c.x) * cos(r) - (q.y - c.y) * sin(r)).toFloat(), (c.y + (q.x - c.x) * sin(r) + (q.y - c.y) * cos(r)).toFloat())
        return copy(a = f(a), b = f(b))
    }
    override fun hit(x: Float, y: Float, tol: Float) = distToSeg(x, y, a, b) <= tol + width / 2 + (if (arrow) headLen(width) * 0.3f else 0f)
}

data class FormEl(val form: Int, val r: RectF, override val rot: Float, override val color: Int, val width: Float, val dash: Int = 0) : Element() {
    override fun draw(c: Canvas, ctx: DrawCtx) {
        val p = ctx.paint
        p.reset(); p.isAntiAlias = true; p.color = color; p.style = Paint.Style.STROKE
        p.strokeWidth = width; p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND; p.pathEffect = dashEffect(dash, width)
        rotated(c) { c.drawPath(formPath(form, r), p) }
    }
    override fun bounds() = RectF(r)
    override fun moved(dx: Float, dy: Float) = copy(r = RectF(r).apply { offset(dx, dy) })
    override fun styled(newColor: Int?, newThick: Float?, unit: Float) = copy(color = newColor ?: color, width = newThick?.let { it * unit } ?: width)
    override fun thick(unit: Float) = width / unit
    override fun resized(r: RectF) = copy(r = r)
    override fun rotatedBy(deg: Float) = copy(rot = (rot + deg) % 360f)
    override fun hit(x: Float, y: Float, tol: Float): Boolean {
        val q = unrot(x, y)
        val pm = PathMeasure(formPath(form, r), true)
        val pos = FloatArray(2); val t = tol + width / 2
        var d = 0f; val step = max(2f, t / 2)
        val len = pm.length
        while (d <= len) { pm.getPosTan(d, pos, null); if (hypot(q.x - pos[0], q.y - pos[1]) <= t) return true; d += step }
        return false
    }
}

data class PenEl(val pts: List<PointF>, override val color: Int, val width: Float, val marker: Boolean) : Element() {
    override fun draw(c: Canvas, ctx: DrawCtx) {
        val p = ctx.paint
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE
        p.strokeJoin = Paint.Join.ROUND
        if (marker) { p.color = color; p.alpha = 100; p.strokeWidth = width * 3.5f; p.strokeCap = Paint.Cap.SQUARE }
        else { p.color = color; p.strokeWidth = width; p.strokeCap = Paint.Cap.ROUND }
        if (pts.size == 1) { c.drawPoint(pts[0].x, pts[0].y, p); return }
        val path = Path(); path.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) {
            val q = pts[i - 1]; val n = pts[i]
            path.quadTo(q.x, q.y, (q.x + n.x) / 2, (q.y + n.y) / 2)
        }
        path.lineTo(pts.last().x, pts.last().y)
        c.drawPath(path, p)
    }
    private fun w() = if (marker) width * 3.5f else width
    private fun raw(): RectF { val r = RectF(pts[0].x, pts[0].y, pts[0].x, pts[0].y); pts.forEach { r.union(it.x, it.y) }; return r }
    override fun bounds(): RectF { val r = raw(); r.inset(-w() / 2, -w() / 2); return r }
    override fun moved(dx: Float, dy: Float) = copy(pts = pts.map { PointF(it.x + dx, it.y + dy) })
    override fun styled(newColor: Int?, newThick: Float?, unit: Float) = copy(color = newColor ?: color, width = newThick?.let { it * unit } ?: width)
    override fun thick(unit: Float) = width / unit
    override fun resized(r: RectF): PenEl {
        val o = bounds(); val ow = max(1f, o.width()); val oh = max(1f, o.height())
        return copy(pts = pts.map { PointF(r.left + (it.x - o.left) / ow * r.width(), r.top + (it.y - o.top) / oh * r.height()) })
    }
    override fun rotatedBy(deg: Float): PenEl {
        val c = center(); val r = Math.toRadians(deg.toDouble())
        return copy(pts = pts.map { PointF((c.x + (it.x - c.x) * cos(r) - (it.y - c.y) * sin(r)).toFloat(), (c.y + (it.x - c.x) * sin(r) + (it.y - c.y) * cos(r)).toFloat()) })
    }
    override fun hit(x: Float, y: Float, tol: Float): Boolean {
        val t = tol + w() / 2
        if (pts.size == 1) return hypot(x - pts[0].x, y - pts[0].y) <= t
        for (i in 1 until pts.size) if (distToSeg(x, y, pts[i - 1], pts[i]) <= t) return true
        return false
    }
}

val FONT_NAMES = arrayOf("Standard", "Serif", "Schreibmaschine", "Schmal", "Fein", "Extra fett", "Handschrift", "Casual", "Serif-Schreibmaschine")
private val FONT_FAMILIES = arrayOf("sans-serif", "serif", "monospace", "sans-serif-condensed", "sans-serif-light", "sans-serif-black", "cursive", "casual", "serif-monospace")
fun fontFace(font: Int, bold: Boolean, italic: Boolean): Typeface =
    Typeface.create(FONT_FAMILIES[font.coerceIn(0, FONT_FAMILIES.size - 1)], (if (bold) 1 else 0) or (if (italic) 2 else 0))

data class TextEl(
    val text: String, val pos: PointF, override val color: Int, val size: Float, override val rot: Float = 0f,
    val font: Int = 0, val bold: Boolean = true, val italic: Boolean = false,
    val shadow: Boolean = false, val shDist: Int = 8, val shAngle: Int = 45, val shBlur: Int = 6, val shAlpha: Int = 60
) : Element() {
    private fun paint() = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@TextEl.color; textSize = size; typeface = fontFace(font, bold, italic) }
    override fun draw(c: Canvas, ctx: DrawCtx) {
        val p = paint(); val fm = p.fontMetrics
        rotated(c) {
            if (shadow) {
                val q = paint(); q.color = Color.argb(shAlpha * 255 / 100, 0, 0, 0)
                if (shBlur > 0) q.maskFilter = BlurMaskFilter(size * shBlur / 100f, BlurMaskFilter.Blur.NORMAL)
                val dx = (size * shDist / 100f * cos(Math.toRadians(shAngle.toDouble()))).toFloat()
                val dy = (size * shDist / 100f * sin(Math.toRadians(shAngle.toDouble()))).toFloat()
                text.split('\n').forEachIndexed { i, l -> c.drawText(l, pos.x + dx, pos.y - fm.ascent + dy + i * (fm.descent - fm.ascent), q) }
            }
            text.split('\n').forEachIndexed { i, l -> c.drawText(l, pos.x, pos.y - fm.ascent + i * (fm.descent - fm.ascent), p) }
        }
    }
    override fun bounds(): RectF {
        val p = paint(); val fm = p.fontMetrics; val ls = text.split('\n')
        return RectF(pos.x, pos.y, pos.x + max(4f, ls.maxOfOrNull { p.measureText(it) } ?: 0f), pos.y + ls.size * (fm.descent - fm.ascent))
    }
    override fun moved(dx: Float, dy: Float) = copy(pos = PointF(pos.x + dx, pos.y + dy))
    override fun styled(newColor: Int?, newThick: Float?, unit: Float) = copy(color = newColor ?: color, size = newThick?.let { (8 + it * 2.2f) * unit } ?: size)
    override fun thick(unit: Float) = (size / unit - 8) / 2.2f
    override fun resized(r: RectF): TextEl {
        val o = bounds(); val f = if (o.height() > 0) r.height() / o.height() else 1f
        return copy(pos = PointF(r.left, r.top), size = max(6f, size * f))
    }
    override fun rotatedBy(deg: Float) = copy(rot = (rot + deg) % 360f)
}

data class NumberEl(val n: Int, val c: PointF, override val color: Int, val r: Float) : Element() {
    override fun draw(c: Canvas, ctx: DrawCtx) {
        val p = ctx.paint
        p.reset(); p.isAntiAlias = true; p.color = color; p.style = Paint.Style.FILL
        c.drawCircle(this.c.x, this.c.y, r, p)
        val lum = (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
        p.color = if (lum > 160) Color.BLACK else Color.WHITE
        p.textSize = r * 1.15f; p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
        val fm = p.fontMetrics
        c.drawText(n.toString(), this.c.x, this.c.y - (fm.ascent + fm.descent) / 2, p)
    }
    override fun bounds() = RectF(c.x - r, c.y - r, c.x + r, c.y + r)
    override fun moved(dx: Float, dy: Float) = copy(c = PointF(c.x + dx, c.y + dy))
    override fun styled(newColor: Int?, newThick: Float?, unit: Float) = copy(color = newColor ?: color, r = newThick?.let { (it * 2.5f + 6) * unit } ?: r)
    override fun thick(unit: Float) = (r / unit - 6) / 2.5f
    override fun resized(r: RectF) = copy(c = PointF(r.centerX(), r.centerY()), r = max(6f, max(r.width(), r.height()) / 2))
}

/** Eingebettetes Bild: eingefügtes Bild, Verpixeln- oder Weichzeichner-Bereich (Pixel sind schon eingerechnet). */
data class ImageEl(val bmp: Bitmap, val r: RectF, override val rot: Float = 0f) : Element() {
    override fun draw(c: Canvas, ctx: DrawCtx) {
        val p = ctx.paint; p.reset(); p.isFilterBitmap = true; p.isAntiAlias = true
        rotated(c) { c.drawBitmap(bmp, null, r, p) }
    }
    override fun bounds() = RectF(r)
    override fun moved(dx: Float, dy: Float) = copy(r = RectF(r).apply { offset(dx, dy) })
    override fun resized(r: RectF) = copy(r = r)
    override fun rotatedBy(deg: Float) = copy(rot = (rot + deg) % 360f)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = System.identityHashCode(this)
}


/** Bemaßung wie im CAD: zwei Maßhilfslinien, Maßlinie mit Pfeilen an beiden Enden, Text mittig daneben (zur Linie gedreht). */
data class DimEl(val a: PointF, val b: PointF, val off: Float, val text: String, override val color: Int, val width: Float,
                 val head: Float, val size: Float, val mh: Float = 1f, val ms: Float = 1f) : Element() {
    private fun nrm(): PointF { val dx = b.x - a.x; val dy = b.y - a.y; val l = max(1e-3f, hypot(dx, dy)); return PointF(-dy / l, dx / l) }
    private fun a2(): PointF { val n = nrm(); return PointF(a.x + n.x * off, a.y + n.y * off) }
    private fun b2(): PointF { val n = nrm(); return PointF(b.x + n.x * off, b.y + n.y * off) }
    private fun tp() = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@DimEl.color; textSize = size; textAlign = Paint.Align.CENTER }
    private fun mid(): PointF { val p = a2(); val q = b2(); return PointF((p.x + q.x) / 2, (p.y + q.y) / 2) }

    override fun draw(c: Canvas, ctx: DrawCtx) {
        val p = ctx.paint; val n = nrm(); val sg = if (off >= 0) 1f else -1f
        p.reset(); p.isAntiAlias = true; p.color = color; p.style = Paint.Style.STROKE; p.strokeWidth = width; p.strokeCap = Paint.Cap.BUTT
        val a2 = a2(); val b2 = b2(); val gap = head * 0.3f; val over = head * 0.5f
        if (abs(off) > gap) {
            c.drawLine(a.x + n.x * sg * gap, a.y + n.y * sg * gap, a2.x + n.x * sg * over, a2.y + n.y * sg * over, p)
            c.drawLine(b.x + n.x * sg * gap, b.y + n.y * sg * gap, b2.x + n.x * sg * over, b2.y + n.y * sg * over, p)
        }
        c.drawLine(a2.x, a2.y, b2.x, b2.y, p)
        val l = hypot(b2.x - a2.x, b2.y - a2.y)
        if (l > 1f) {
            val ux = (b2.x - a2.x) / l; val uy = (b2.y - a2.y) / l
            p.style = Paint.Style.FILL
            fun arrow(tip: PointF, dx: Float, dy: Float) {   // (dx,dy): Richtung von der Spitze zur Linie hin
                val bx = tip.x + dx * head; val by = tip.y + dy * head; val hw = head * 0.28f
                val path = Path(); path.moveTo(tip.x, tip.y); path.lineTo(bx - dy * hw, by + dx * hw); path.lineTo(bx + dy * hw, by - dx * hw); path.close(); c.drawPath(path, p)
            }
            arrow(a2, ux, uy); arrow(b2, -ux, -uy)
        }
        if (text.isNotEmpty()) {
            val t = tp(); val m = mid()
            var ang = Math.toDegrees(atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()
            if (ang > 90f || ang <= -90f) ang += 180f
            val r = Math.toRadians(ang.toDouble()); val yx = (-sin(r)).toFloat(); val yy = cos(r).toFloat()
            val dot = (-sg * n.x) * yx + (-sg * n.y) * yy      // zur Objektseite hin
            val fm = t.fontMetrics; val g2 = width * 1.5f + size * 0.15f
            val base = if (dot > 0) g2 - fm.ascent else -g2 - fm.descent
            c.save(); c.translate(m.x, m.y); c.rotate(ang); c.drawText(text, 0f, base, t); c.restore()
        }
    }
    override fun bounds(): RectF {
        val a2 = a2(); val b2 = b2(); val m = mid(); val r = tp().measureText(text) / 2 + size * 0.6f
        val rc = RectF(min(min(a.x, b.x), min(a2.x, b2.x)), min(min(a.y, b.y), min(a2.y, b2.y)), max(max(a.x, b.x), max(a2.x, b2.x)), max(max(a.y, b.y), max(a2.y, b2.y)))
        rc.union(m.x - r, m.y - r, m.x + r, m.y + r); return rc
    }
    override fun moved(dx: Float, dy: Float) = copy(a = PointF(a.x + dx, a.y + dy), b = PointF(b.x + dx, b.y + dy))
    override fun styled(newColor: Int?, newThick: Float?, unit: Float): DimEl {
        val c2 = newColor ?: color
        if (newThick == null) return copy(color = c2)
        return copy(color = c2, width = newThick * unit, head = (10 + newThick * 3.5f) * unit * mh, size = (8 + newThick * 2.2f) * unit * ms)
    }
    override fun thick(unit: Float) = width / unit
    override val canResize get() = false
    fun withEnd(i: Int, p: PointF) = if (i == 0) copy(a = p) else copy(b = p)
    fun withOffset(p: PointF): DimEl { val n = nrm(); return copy(off = (p.x - (a.x + b.x) / 2) * n.x + (p.y - (a.y + b.y) / 2) * n.y) }
    fun offsetHandle() = mid()
    fun length() = hypot(b.x - a.x, b.y - a.y)
    override fun hit(x: Float, y: Float, tol: Float): Boolean {
        val a2 = a2(); val b2 = b2(); val t = tol + width / 2
        if (distToSeg(x, y, a2, b2) <= t || distToSeg(x, y, a, a2) <= t || distToSeg(x, y, b, b2) <= t) return true
        val m = mid(); return hypot(x - m.x, y - m.y) <= tp().measureText(text) / 2 + size
    }
}

fun distToSeg(x: Float, y: Float, a: PointF, b: PointF): Float {
    val dx = b.x - a.x; val dy = b.y - a.y
    val l2 = dx * dx + dy * dy
    if (l2 == 0f) return hypot(x - a.x, y - a.y)
    val t = (((x - a.x) * dx + (y - a.y) * dy) / l2).coerceIn(0f, 1f)
    return hypot(x - (a.x + t * dx), y - (a.y + t * dy))
}
