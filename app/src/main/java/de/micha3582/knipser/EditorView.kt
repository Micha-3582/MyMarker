package de.micha3582.knipser

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.*

enum class Tool { POINTER, ARROW, RECT, ELLIPSE, LINE, PEN, MARKER, TEXT, NUMBER, PIXEL, CROP }

class EditorView(ctx: Context) : View(ctx) {
    private class State(val bmp: Bitmap, val els: List<Element>)

    var bmp: Bitmap? = null; private set
    private var els: List<Element> = emptyList()
    private val undoS = ArrayList<State>()
    private val redoS = ArrayList<State>()
    private var dctx: DrawCtx? = null

    var tool = Tool.ARROW
        set(v) { field = v; cropRect = null; if (v != Tool.POINTER) select(null); invalidate() }
    var color = Color.parseColor("#E53935")
    var thick = 4f
    var selected: Element? = null; private set

    var onChange: (() -> Unit)? = null
    var onTextRequest: ((PointF, TextEl?) -> Unit)? = null
    var onCropRequest: ((Rect) -> Unit)? = null

    // Ansicht
    private var scale = 1f; private var tx = 0f; private var ty = 0f
    private val m = Matrix(); private val inv = Matrix()
    private var cur: Element? = null          // gerade gezeichnetes Element
    private var dragStart: PointF? = null
    private var moveOrig: Element? = null; private var moveCur: Element? = null
    private var moved = false
    private var cropRect: RectF? = null
    private var multi = false
    private var lastFx = 0f; private var lastFy = 0f
    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val ns = (scale * d.scaleFactor).coerceIn(fitScale() * 0.5f, fitScale() * 20f)
            val f = ns / scale
            tx = d.focusX - (d.focusX - tx) * f; ty = d.focusY - (d.focusY - ty) * f; scale = ns
            flash("${(scale * 100).toInt()} %"); return true
        }
    })
    private val bg = Paint().apply { color = Color.parseColor("#121212") }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.parseColor("#1E88E5"); pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f) }
    private val dimPaint = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val cropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }

    val unit get() = (bmp?.let { max(it.width, it.height) } ?: 1000) / 600f
    val canUndo get() = undoS.isNotEmpty()
    val canRedo get() = redoS.isNotEmpty()

    fun setImage(b: Bitmap) {
        dctx?.clear(); bmp = b; els = emptyList(); undoS.clear(); redoS.clear(); selected = null
        dctx = DrawCtx(b); fit(); onChange?.invoke(); invalidate()
    }
    private fun fitScale(): Float { val b = bmp ?: return 1f; return min(width / b.width.toFloat(), height / b.height.toFloat()).coerceAtLeast(0.01f) }
    private fun fit() { val b = bmp ?: return; scale = fitScale(); tx = (width - b.width * scale) / 2; ty = (height - b.height * scale) / 2 }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (bmp != null) fit() }
    fun resetView() { fit(); flash("Eingepasst · ${(scale * 100).toInt()} %") }
    fun zoom100() {
        val b = bmp ?: return
        val ns = 1f; val cx = width / 2f; val cy = height / 2f
        val f = ns / scale; tx = cx - (cx - tx) * f; ty = cy - (cy - ty) * f; scale = ns
        flash("100 %")
    }
    private var flashText: String? = null
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14f * resources.displayMetrics.density; textAlign = Paint.Align.CENTER }
    private val flashBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 30, 30, 30) }
    private val flashHide = Runnable { flashText = null; invalidate() }
    private fun flash(t: String) { flashText = t; removeCallbacks(flashHide); postDelayed(flashHide, 1500); invalidate() }

    // ---- Verlauf ----
    private fun commit(newEls: List<Element>, newBmp: Bitmap? = null) {
        val b = bmp ?: return
        undoS.add(State(b, els)); redoS.clear()
        if (newBmp != null) { bmp = newBmp; dctx?.clear(); dctx = DrawCtx(newBmp) }
        els = newEls; onChange?.invoke(); invalidate()
    }
    fun undo() { restore(undoS, redoS) }
    fun redo() { restore(redoS, undoS) }
    private fun restore(from: ArrayList<State>, to: ArrayList<State>) {
        if (from.isEmpty()) return
        val s = from.removeAt(from.size - 1)
        to.add(State(bmp!!, els))
        if (s.bmp !== bmp) { bmp = s.bmp; dctx?.clear(); dctx = DrawCtx(s.bmp); fit() }
        els = s.els; selected = null; onChange?.invoke(); invalidate()
    }
    fun deleteSelected() { val s = selected ?: return; selected = null; commit(els.filter { it !== s }) }
    fun applyStyle() {
        val s = selected ?: return
        val n = s.styled(color, thick * unit)
        if (n === s) return
        commit(els.map { if (it === s) n else it }); selected = n
    }
    fun select(e: Element?) { selected = e; onChange?.invoke(); invalidate() }
    fun numberNext() = els.count { it is NumberEl } + 1

    fun addText(t: String, pos: PointF, editing: TextEl?) {
        if (t.isBlank()) return
        if (editing != null) {
            val n = editing.copy(text = t); commit(els.map { if (it === editing) n else it }); selected = n
        } else {
            val n = TextEl(t, pos, color, (8 + thick * 2.2f) * unit); commit(els + n)
        }
    }
    fun doCrop(r: Rect) {
        val b = bmp ?: return
        val rr = Rect(r); if (!rr.intersect(0, 0, b.width, b.height) || rr.width() < 4 || rr.height() < 4) return
        val nb = Bitmap.createBitmap(rr.width(), rr.height(), Bitmap.Config.ARGB_8888)
        val c = Canvas(nb); c.translate(-rr.left.toFloat(), -rr.top.toFloat()); drawAll(c, b, withSel = false)
        // Nach dem Zuschneiden ist alles eingebrannt
        cropRect = null; selected = null
        undoS.add(State(b, els)); redoS.clear()
        bmp = nb; dctx?.clear(); dctx = DrawCtx(nb); els = emptyList(); fit(); onChange?.invoke(); invalidate()
    }

    fun export(): Bitmap? {
        val b = bmp ?: return null
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        drawAll(Canvas(out), b, withSel = false); return out
    }

    private fun drawAll(c: Canvas, b: Bitmap, withSel: Boolean) {
        val d = dctx ?: DrawCtx(b)
        c.drawBitmap(b, 0f, 0f, null)
        for (e in els) {
            val shown = if (e === moveOrig && moveCur != null) moveCur!! else e
            shown.draw(c, d)
        }
        cur?.draw(c, d)
    }

    override fun onDraw(c: Canvas) {
        c.drawPaint(bg)
        val b = bmp ?: return
        c.save(); c.translate(tx, ty); c.scale(scale, scale)
        drawAll(c, b, true)
        selected?.let { s ->
            val e = if (s === moveOrig && moveCur != null) moveCur!! else s
            selPaint.strokeWidth = 2f / scale
            val r = e.bounds(); r.inset(-4f / scale, -4f / scale); c.drawRect(r, selPaint)
        }
        cropRect?.let { r ->
            val bw = b.width.toFloat(); val bh = b.height.toFloat()
            c.drawRect(0f, 0f, bw, r.top, dimPaint); c.drawRect(0f, r.bottom, bw, bh, dimPaint)
            c.drawRect(0f, r.top, r.left, r.bottom, dimPaint); c.drawRect(r.right, r.top, bw, r.bottom, dimPaint)
            cropPaint.strokeWidth = 3f / scale; c.drawRect(r, cropPaint)
        }
        c.restore()
        flashText?.let { t ->
            val d = resources.displayMetrics.density; val w = flashPaint.measureText(t) + 24 * d
            c.drawRoundRect(width - w - 10 * d, 10 * d, width - 10 * d, 42 * d, 16 * d, 16 * d, flashBg)
            c.drawText(t, width - w / 2 - 10 * d, 31 * d, flashPaint)
        }
    }

    private fun toImg(x: Float, y: Float): PointF {
        m.reset(); m.postScale(scale, scale); m.postTranslate(tx, ty); m.invert(inv)
        val p = floatArrayOf(x, y); inv.mapPoints(p); return PointF(p[0], p[1])
    }
    private fun clampP(p: PointF): PointF { val b = bmp!!; return PointF(p.x.coerceIn(0f, b.width.toFloat()), p.y.coerceIn(0f, b.height.toFloat())) }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val b = bmp ?: return true
        scaler.onTouchEvent(ev)
        if (ev.pointerCount >= 2) {
            val fx = (ev.getX(0) + ev.getX(1)) / 2; val fy = (ev.getY(0) + ev.getY(1)) / 2
            if (!multi) { multi = true; cur = null; moveCur = null; moveOrig = null; } else { tx += fx - lastFx; ty += fy - lastFy; invalidate() }
            lastFx = fx; lastFy = fy
            if (ev.actionMasked == MotionEvent.ACTION_POINTER_UP) { multi = true }
            return true
        }
        if (multi) { if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) multi = false; return true }
        val p = toImg(ev.x, ev.y)
        val tol = 18f / scale
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragStart = p; moved = false
                when (tool) {
                    Tool.POINTER -> {
                        val hit = els.lastOrNull { it !is PixelEl && it.hit(p.x, p.y, tol) } ?: els.lastOrNull { it.hit(p.x, p.y, tol) }
                        tapOnSelected = hit != null && selected === hit
                        if (hit != null) { select(hit); moveOrig = hit; moveCur = hit } else select(null)
                    }
                    Tool.PEN, Tool.MARKER -> cur = PenEl(listOf(clampP(p)), color, thick * unit, tool == Tool.MARKER)
                    Tool.ARROW, Tool.RECT, Tool.ELLIPSE, Tool.LINE -> cur = shapeOf(p, p)
                    Tool.PIXEL -> cropRect = RectF(p.x, p.y, p.x, p.y)
                    Tool.CROP -> cropRect = RectF(p.x, p.y, p.x, p.y)
                    else -> {}
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val s = dragStart ?: return true
                if (hypot(p.x - s.x, p.y - s.y) * scale > 8f) moved = true
                when (tool) {
                    Tool.POINTER -> moveOrig?.let { o -> if (moved) { moveCur = o.moved(p.x - s.x, p.y - s.y) } }
                    Tool.PEN, Tool.MARKER -> (cur as? PenEl)?.let { cur = it.copy(pts = it.pts + clampP(p)) }
                    Tool.ARROW, Tool.RECT, Tool.ELLIPSE, Tool.LINE -> cur = shapeOf(s, clampP(p))
                    Tool.PIXEL, Tool.CROP -> cropRect = RectF(min(s.x, p.x), min(s.y, p.y), max(s.x, p.x), max(s.y, p.y)).also {
                        it.intersect(0f, 0f, b.width.toFloat(), b.height.toFloat())
                    }
                    else -> {}
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val s = dragStart ?: return true
                when (tool) {
                    Tool.POINTER -> {
                        val o = moveOrig; val mc = moveCur
                        moveOrig = null; moveCur = null
                        if (o != null && mc != null && moved && mc !== o) { commit(els.map { if (it === o) mc else it }); selected = mc; onChange?.invoke() }
                        else if (o is TextEl && !moved && tapOnSelected) onTextRequest?.invoke(o.pos, o)
                    }
                    Tool.PEN, Tool.MARKER -> { cur?.let { commit(els + it) }; cur = null }
                    Tool.ARROW, Tool.RECT, Tool.ELLIPSE, Tool.LINE -> {
                        val c2 = cur as? ShapeEl; cur = null
                        if (c2 != null && moved && hypot(c2.b.x - c2.a.x, c2.b.y - c2.a.y) > 4f) commit(els + c2)
                        else invalidate()
                    }
                    Tool.TEXT -> if (!moved) onTextRequest?.invoke(clampP(s), null)
                    Tool.NUMBER -> if (!moved) commit(els + NumberEl(numberNext(), clampP(s), color, thick * unit * 2.5f + 6 * unit))
                    Tool.PIXEL -> {
                        val r = cropRect; cropRect = null
                        if (r != null && r.width() > 6 && r.height() > 6) commit(els + PixelEl(Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())))
                        else invalidate()
                    }
                    Tool.CROP -> {
                        val r = cropRect
                        if (r != null && r.width() > 6 && r.height() > 6) onCropRequest?.invoke(Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()))
                        else { cropRect = null; invalidate() }
                    }
                }
                dragStart = null
            }
            MotionEvent.ACTION_CANCEL -> { cur = null; moveCur = null; moveOrig = null; cropRect = null; dragStart = null; invalidate() }
        }
        return true
    }
    private var tapOnSelected = false

    fun clearCrop() { cropRect = null; invalidate() }

    private fun shapeOf(a: PointF, b: PointF): ShapeEl {
        val k = when (tool) { Tool.ARROW -> ShapeKind.ARROW; Tool.RECT -> ShapeKind.RECT; Tool.ELLIPSE -> ShapeKind.ELLIPSE; else -> ShapeKind.LINE }
        return ShapeEl(k, a, b, color, thick * unit)
    }
}
