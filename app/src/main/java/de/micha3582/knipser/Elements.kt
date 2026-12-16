package de.micha3582.knipser

import android.graphics.*
import kotlin.math.*

/** Alle Zeichen-Elemente liegen in Bildkoordinaten und sind unveränderlich (Undo = alte Liste behalten). */
sealed class Element {
    abstract fun draw(c: Canvas, ctx: DrawCtx)
    abstract fun bounds(): RectF
    abstract fun moved(dx: Float, dy: Float): Element
    abstract fun styled(color: Int, width: Float): Element
    open fun hit(x: Float, y: Float, tol: Float): Boolean =
        RectF(bounds()).apply { inset(-tol, -tol) }.contains(x, y)
}

class DrawCtx(val base: Bitmap) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pixCache = HashMap<Rect, Bitmap>()
    fun pixelated(r: Rect): Bitmap = pixCache.getOrPut(r) {
        val block = max(8, max(base.width, base.height) / 90)
        val sw = max(1, r.width() / block); val sh = max(1, r.height() / block)
        val part = Bitmap.createBitmap(base, r.left, r.top, r.width(), r.height())
        val small = Bitmap.createScaledBitmap(part, sw, sh, true)
        val out = Bitmap.createScaledBitmap(small, r.width(), r.height(), false)
        if (part !== base) part.recycle()
        out
    }
    fun clear() { pixCache.values.forEach { it.recycle() }; pixCache.clear() }
}

enum class ShapeKind { RECT, ELLIPSE, LINE, ARROW }

data class ShapeEl(val kind: ShapeKind, val a: PointF, val b: PointF, val color: Int, val width: Float) : Element() {
    override fun draw(c: Canvas, ctx: DrawCtx) {
        val p = ctx.paint
        p.reset(); p.isAntiAlias = true; p.color = color; p.style = Paint.Style.STROKE
        p.strokeWidth = width; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        when (kind) {
            ShapeKind.RECT -> c.drawRect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y), p)
            ShapeKind.ELLIPSE -> c.drawOval(RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y)), p)
            ShapeKind.LINE -> c.drawLine(a.x, a.y, b.x, b.y, p)
            ShapeKind.ARROW -> {
                val ang = atan2(b.y - a.y, b.x - a.x)
                val head = width * 4f
                val bx = b.x - cos(ang) * head * 0.8f; val by = b.y - sin(ang) * head * 0.8f
                c.drawLine(a.x, a.y, bx, by, p)
                p.style = Paint.Style.FILL
                val path = Path()
                path.moveTo(b.x, b.y)
                path.lineTo(b.x - head * cos(ang - 0.45f), b.y - head * sin(ang - 0.45f))
                path.lineTo(b.x - head * cos(ang + 0.45f), b.y - head * sin(ang + 0.45f))
                path.close(); c.drawPath(path, p)
            }
        }
    }
    override fun bounds() = RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    override fun moved(dx: Float, dy: Float) = copy(a = PointF(a.x + dx, a.y + dy), b = PointF(b.x + dx, b.y + dy))
    override fun styled(color: Int, width: Float) = copy(color = color, width = width)
    override fun hit(x: Float, y: Float, tol: Float): Boolean {
        val t = tol + width / 2
        return when (kind) {
            ShapeKind.LINE, ShapeKind.ARROW -> distToSeg(x, y, a, b) <= t
            ShapeKind.RECT -> {
                val r = bounds(); val o = RectF(r).apply { inset(-t, -t) }; val i = RectF(r).apply { inset(t, t) }
                o.contains(x, y) && (i.width() <= 0 || i.height() <= 0 || !i.contains(x, y))
            }
            ShapeKind.ELLIPSE -> {
                val r = bounds(); val rx = r.width() / 2; val ry = r.height() / 2
                if (rx < 1 || ry < 1) return true
                val d = hypot((x - r.centerX()) / rx, (y - r.centerY()) / ry)
                abs(d - 1f) * min(rx, ry) <= t
            }
        }
    }
}

data class PenEl(val pts: List<PointF>, val color: Int, val width: Float, val marker: Boolean) : Element() {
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
    override fun bounds(): RectF {
        val r = RectF(pts[0].x, pts[0].y, pts[0].x, pts[0].y)
        pts.forEach { r.union(it.x, it.y) }
        r.inset(-w() / 2, -w() / 2); return r
    }
    override fun moved(dx: Float, dy: Float) = copy(pts = pts.map { PointF(it.x + dx, it.y + dy) })
    override fun styled(color: Int, width: Float) = copy(color = color, width = width)
    override fun hit(x: Float, y: Float, tol: Float): Boolean {
        val t = tol + w() / 2
        if (pts.size == 1) return hypot(x - pts[0].x, y - pts[0].y) <= t
        for (i in 1 until pts.size) if (distToSeg(x, y, pts[i - 1], pts[i]) <= t) return true
        return false
    }
}

data class TextEl(val text: String, val pos: PointF, val color: Int, val size: Float) : Element() {
    private fun paint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = this@TextEl.color; textSize = size; typeface = Typeface.DEFAULT_BOLD
    }
    override fun draw(c: Canvas, ctx: DrawCtx) {
        val p = paint(); val fm = p.fontMetrics
        text.split('\n').forEachIndexed { i, l -> c.drawText(l, pos.x, pos.y - fm.ascent + i * (fm.descent - fm.ascent), p) }
    }
    override fun bounds(): RectF {
        val p = paint(); val fm = p.fontMetrics; val ls = text.split('\n')
        return RectF(pos.x, pos.y, pos.x + (ls.maxOfOrNull { p.measureText(it) } ?: 0f), pos.y + ls.size * (fm.descent - fm.ascent))
    }
    override fun moved(dx: Float, dy: Float) = copy(pos = PointF(pos.x + dx, pos.y + dy))
    override fun styled(color: Int, width: Float) = copy(color = color, size = width * 3f)
}

data class NumberEl(val n: Int, val c: PointF, val color: Int, val r: Float) : Element() {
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
    override fun styled(color: Int, width: Float) = copy(color = color, r = width * 2.5f)
}

data class PixelEl(val rect: Rect) : Element() {
    override fun draw(c: Canvas, ctx: DrawCtx) {
        c.drawBitmap(ctx.pixelated(rect), rect.left.toFloat(), rect.top.toFloat(), null)
    }
    override fun bounds() = RectF(rect)
    override fun moved(dx: Float, dy: Float) = this
    override fun styled(color: Int, width: Float) = this
}

fun distToSeg(x: Float, y: Float, a: PointF, b: PointF): Float {
    val dx = b.x - a.x; val dy = b.y - a.y
    val l2 = dx * dx + dy * dy
    if (l2 == 0f) return hypot(x - a.x, y - a.y)
    val t = (((x - a.x) * dx + (y - a.y) * dy) / l2).coerceIn(0f, 1f)
    return hypot(x - (a.x + t * dx), y - (a.y + t * dy))
}
