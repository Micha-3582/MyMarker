package de.micha3582.knipser

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.*

enum class Tool { POINTER, ARROW, LINE, RECT, PEN, MARKER, TEXT, NUMBER, DIM, PIXEL, SOFTEN, CROP, FILL, PIPETTE }

class EditorView(ctx: Context) : View(ctx) {
    private class State(val bmp: Bitmap, val els: List<Element>)
    private val dens = resources.displayMetrics.density

    var bmp: Bitmap? = null; private set
    private var els: List<Element> = emptyList()
    private val undoS = ArrayList<State>()
    private val redoS = ArrayList<State>()
    private val dctx = DrawCtx()

    var tool = Tool.POINTER
        set(v) { if (v != field) sticky = false; dimStage = 0; field = v; cropRect = null; lasso = null; if (v != Tool.POINTER) select(null); invalidate(); onSelect?.invoke() }
    var color = Color.parseColor("#E53935")
    var thick = 4f
    var selected: Element? = null; private set

    var onChange: (() -> Unit)? = null
    var onSelect: (() -> Unit)? = null
    var onTextRequest: ((PointF, TextEl?) -> Unit)? = null
    var onCropRequest: ((Rect) -> Unit)? = null
    var onPicked: ((Int) -> Unit)? = null
    var onDimText: ((DimEl, Boolean) -> Unit)? = null
    private var dimStage = 0; private var dimDownStage = 0
    private var dimA = PointF(); private var dimB = PointF(); private var dimOff = 0f

    // Ansicht
    private var scale = 1f; private var tx = 0f; private var ty = 0f
    private val m = Matrix(); private val inv = Matrix()
    private var cur: Element? = null                // gerade gezeichnetes Element
    private var dragStart: PointF? = null
    private var dragOrig: Element? = null; private var dragCur: Element? = null
    private var dragMode = 0                        // 1 verschieben, 2 Größe, 3 Endpunkt, 4 drehen
    private var dragHandle = 0
    private var moved = false
    private var cropRect: RectF? = null
    private var lasso: ArrayList<PointF>? = null
    private var multi = false
    private var lastFx = 0f; private var lastFy = 0f
    private var tapOnSelected = false
    private var stylusId = -1
    private var pickBmp: Bitmap? = null; private var pickPos: PointF? = null; private var pickColor = 0

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val ns = (scale * d.scaleFactor).coerceIn(fitScale() * 0.5f, fitScale() * 30f)
            val f = ns / scale
            tx = d.focusX - (d.focusX - tx) * f; ty = d.focusY - (d.focusY - ty) * f; scale = ns
            flash("${(scale * 100).toInt()} %"); return true
        }
    })
    private val bg = Paint().apply { color = Color.parseColor("#121212") }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.parseColor("#1E88E5") }
    private val hFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }
    private val dimPaint = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val cropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14f * dens; textAlign = Paint.Align.CENTER }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 30, 30, 30) }

    val unit get() = (bmp?.let { max(it.width, it.height) } ?: 1000) / 600f
    val canUndo get() = undoS.isNotEmpty()
    val canRedo get() = redoS.isNotEmpty()
    fun hasImage() = bmp != null

    // ---- Ansicht ----
    private var flashText: String? = null
    private val flashHide = Runnable { flashText = null; invalidate() }
    private fun flash(t: String) { flashText = t; removeCallbacks(flashHide); postDelayed(flashHide, 1500); invalidate() }

    fun setImage(b: Bitmap) {
        bmp = b; els = emptyList(); undoS.clear(); redoS.clear(); selected = null
        fit(); onChange?.invoke(); onSelect?.invoke(); invalidate()
    }
    private fun fitScale(): Float { val b = bmp ?: return 1f; return min(width / b.width.toFloat(), height / b.height.toFloat()).coerceAtLeast(0.01f) }
    private fun fit() { val b = bmp ?: return; scale = fitScale(); tx = (width - b.width * scale) / 2; ty = (height - b.height * scale) / 2 }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (bmp == null) return; if (ow == 0 || oh == 0) fit() else { tx += (w - ow) / 2f; ty += (h - oh) / 2f } }
    fun resetView() { fit(); flash("Eingepasst · ${(scale * 100).toInt()} %") }
    fun zoom100() {
        if (bmp == null) return
        val cx = width / 2f; val cy = height / 2f; val f = 1f / scale
        tx = cx - (cx - tx) * f; ty = cy - (cy - ty) * f; scale = 1f; flash("100 %")
    }

    // ---- Verlauf ----
    private fun push() { undoS.add(State(bmp!!, els)); if (undoS.size > 25) undoS.removeAt(0); redoS.clear() }
    private fun commit(newEls: List<Element>) { if (bmp == null) return; push(); els = newEls; onChange?.invoke(); invalidate() }
    private fun replace(old: Element, new: Element) { commit(els.map { if (it === old) new else it }); selected = new; onSelect?.invoke() }
    fun undo() = restore(undoS, redoS)
    fun redo() = restore(redoS, undoS)
    private fun restore(from: ArrayList<State>, to: ArrayList<State>) {
        if (from.isEmpty()) return
        val s = from.removeAt(from.size - 1)
        to.add(State(bmp!!, els))
        val sizeChanged = s.bmp.width != bmp!!.width || s.bmp.height != bmp!!.height
        bmp = s.bmp; els = s.els; selected = null; if (sizeChanged) fit()
        onChange?.invoke(); onSelect?.invoke(); invalidate()
    }
    fun deleteSelected() { val s = selected ?: return; selected = null; commit(els.filter { it !== s }); onSelect?.invoke() }
    fun select(e: Element?) { if (selected === e) return; selected = e; onSelect?.invoke(); invalidate() }

    /** Farbe/Stärke auf das gewählte Element anwenden. */
    fun applyColor() { val s = selected ?: return; val n = s.styled(color, null, unit); if (n !== s && n != s) replace(s, n) }
    fun applyThick() { val s = selected ?: return; val n = s.styled(null, thick, unit); if (n !== s && n != s) replace(s, n) }
    /** Neues Element ablegen: danach Auswahl mit markiertem Element (außer das Werkzeug ist festgehalten). */
    private fun finishNew(n: Element) {
        commit(els + n)
        if (sticky) return
        tool = Tool.POINTER; selected = n; onSelect?.invoke()
    }
    var sticky = false
    /** Live-Vorschau eines geänderten markierten Elements, ohne Undo-Schritt (null = aus). */
    fun previewSelected(n: Element?) { if (n == null) { dragOrig = null; dragCur = null } else { dragOrig = selected; dragCur = n }; invalidate() }
    var textStyle: (TextEl) -> TextEl = { it }
    fun updateSelected(f: (Element) -> Element?) { val s = selected ?: return; val n = f(s) ?: return; if (n !== s) replace(s, n) }
    fun reorder(dir: Int) {
        val s = selected ?: return; val i = els.indexOf(s); val j = i + dir
        if (i < 0 || j !in els.indices) return
        val l = els.toMutableList(); l.removeAt(i); l.add(j, s); commit(l)
    }
    private fun numberNext() = (els.filterIsInstance<NumberEl>().maxOfOrNull { it.n } ?: 0) + 1

    fun addText(t: String, pos: PointF, editing: TextEl?) {
        if (t.isBlank()) return
        if (editing != null) replace(editing, editing.copy(text = t))
        else { val n = textStyle(TextEl(t, pos, color, (8 + thick * 2.2f) * unit)); finishNew(n) }
    }
    fun addImage(b: Bitmap) {
        val img = bmp ?: return
        val f = min(1f, min(img.width * 0.6f / b.width, img.height * 0.6f / b.height))
        val w = b.width * f; val h = b.height * f
        val n = ImageEl(b, RectF((img.width - w) / 2, (img.height - h) / 2, (img.width + w) / 2, (img.height + h) / 2))
        commit(els + n); selected = n; onSelect?.invoke()
    }

    /** Bild mit allen Elementen ohne Auswahlrahmen. */
    fun export(): Bitmap? {
        val b = bmp ?: return null
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        drawAll(Canvas(out), b, false); return out
    }
    /** Elemente einrechnen und das Ergebnis als neues Bild übernehmen (Bild-Menü, Füllen, Zuschnitt). */
    fun transform(f: (Bitmap) -> Bitmap) {
        val comp = export() ?: return
        val nb = f(comp)
        val sizeChanged = nb.width != bmp!!.width || nb.height != bmp!!.height
        push(); bmp = nb; els = emptyList(); selected = null
        if (sizeChanged) fit(); onChange?.invoke(); onSelect?.invoke(); invalidate()
    }
    fun doCrop(r: Rect) {
        val rr = Rect(r); val b = bmp ?: return
        if (!rr.intersect(0, 0, b.width, b.height) || rr.width() < 4 || rr.height() < 4) return
        cropRect = null
        transform { Bitmap.createBitmap(it, rr.left, rr.top, rr.width(), rr.height()) }
    }
    fun clearCrop() { cropRect = null; invalidate() }

    private fun drawAll(c: Canvas, b: Bitmap, preview: Boolean) {
        c.drawBitmap(b, 0f, 0f, null)
        for (e in els) (if (preview && e === dragOrig && dragCur != null) dragCur!! else e).draw(c, dctx)
        if (preview) cur?.draw(c, dctx)
        if (preview && dimStage > 0) dimPreview()?.let { it.draw(c, dctx) } ?: run { selPaint.pathEffect = null; c.drawCircle(dimA.x, dimA.y, 6f * dens / scale, hFill) }
    }

    // ---- Zeichnen ----
    override fun onDraw(c: Canvas) {
        c.drawPaint(bg)
        val b = bmp ?: return
        c.save(); c.translate(tx, ty); c.scale(scale, scale)
        drawAll(c, b, true)
        selected?.let { s -> drawSelection(c, if (s === dragOrig && dragCur != null) dragCur!! else s) }
        cropRect?.let { r ->
            val bw = b.width.toFloat(); val bh = b.height.toFloat()
            if (tool == Tool.CROP) {
                c.drawRect(0f, 0f, bw, r.top, dimPaint); c.drawRect(0f, r.bottom, bw, bh, dimPaint)
                c.drawRect(0f, r.top, r.left, r.bottom, dimPaint); c.drawRect(r.right, r.top, bw, r.bottom, dimPaint)
            }
            cropPaint.strokeWidth = 2.5f / scale
            cropPaint.pathEffect = if (tool == Tool.CROP) null else DashPathEffect(floatArrayOf(10f / scale, 8f / scale), 0f)
            if (tool != Tool.CROP && Prefs.run { if (tool == Tool.PIXEL) blurShape else softenShape } == 1) c.drawOval(r, cropPaint) else c.drawRect(r, cropPaint)
        }
        lasso?.let { l -> if (l.size > 1) { val p = Path(); p.moveTo(l[0].x, l[0].y); l.drop(1).forEach { p.lineTo(it.x, it.y) }
            cropPaint.strokeWidth = 2.5f / scale; cropPaint.pathEffect = DashPathEffect(floatArrayOf(10f / scale, 8f / scale), 0f); c.drawPath(p, cropPaint) } }
        c.restore()
        drawLoupe(c)
        flashText?.let { t ->
            val w = txt.measureText(t) + 24 * dens
            c.drawRoundRect(width - w - 10 * dens, 10 * dens, width - 10 * dens, 42 * dens, 16 * dens, 16 * dens, pill)
            c.drawText(t, width - w / 2 - 10 * dens, 31 * dens, txt)
        }
    }

    private fun rotPt(p: PointF, c: PointF, deg: Float): PointF {
        val a = Math.toRadians(deg.toDouble())
        return PointF((c.x + (p.x - c.x) * cos(a) - (p.y - c.y) * sin(a)).toFloat(), (c.y + (p.x - c.x) * sin(a) + (p.y - c.y) * cos(a)).toFloat())
    }
    /** Griffe in Bildkoordinaten: 0..3 Ecken bzw. 0/1 Linienenden, 4 = Drehgriff. */
    private fun handles(e: Element): List<Pair<Int, PointF>> {
        val out = ArrayList<Pair<Int, PointF>>(); val off = 32f * dens / scale
        if (e is DimEl) { out.add(0 to e.a); out.add(1 to e.b); out.add(5 to e.offsetHandle()); return out }
        if (e is LineEl) {
            out.add(0 to e.a); out.add(1 to e.b); return out
        }
        val r = e.bounds(); val c = e.center()
        if (e.canResize) {
            val corners = listOf(PointF(r.left, r.top), PointF(r.right, r.top), PointF(r.right, r.bottom), PointF(r.left, r.bottom))
            corners.forEachIndexed { i, p -> out.add(i to rotPt(p, c, e.rot)) }
        }
        if (e is TextEl || e is ImageEl || e is FormEl) out.add(4 to rotPt(PointF(r.centerX(), r.top - off), c, e.rot))
        return out
    }
    private fun drawSelection(c: Canvas, e: Element) {
        selPaint.strokeWidth = 2f / scale; selPaint.pathEffect = DashPathEffect(floatArrayOf(10f / scale, 7f / scale), 0f)
        val hs = handles(e); val rr = 7f * dens / scale
        if (e !is LineEl && e !is DimEl) {
            val r = RectF(e.bounds()); r.inset(-3f / scale, -3f / scale)
            c.save(); val ce = e.center(); c.rotate(e.rot, ce.x, ce.y); c.drawRect(r, selPaint); c.restore()
        } else if (e is LineEl) { c.drawLine(e.a.x, e.a.y, e.b.x, e.b.y, selPaint) }
        selPaint.pathEffect = null
        hs.forEach { (id, p) ->
            if (id == 4) {
                val base = if (e is LineEl) PointF((e.a.x + e.b.x) / 2, (e.a.y + e.b.y) / 2) else rotPt(PointF(e.bounds().centerX(), e.bounds().top), e.center(), e.rot)
                c.drawLine(base.x, base.y, p.x, p.y, selPaint)
                c.drawCircle(p.x, p.y, rr, hFill); c.drawCircle(p.x, p.y, rr, selPaint)
            } else { c.drawCircle(p.x, p.y, rr * .85f, hFill); c.drawCircle(p.x, p.y, rr * .85f, selPaint) }
        }
    }

    // ---- Pipette mit Lupe ----
    private fun sampleAt(b: Bitmap, x: Int, y: Int): Int {
        val n = Prefs.pickSample; if (n <= 1) return b.getPixel(x.coerceIn(0, b.width - 1), y.coerceIn(0, b.height - 1))
        var r = 0; var g = 0; var bl = 0; var cnt = 0; val h = n / 2
        for (yy in y - h..y + h) for (xx in x - h..x + h) {
            if (xx !in 0 until b.width || yy !in 0 until b.height) continue
            val v = b.getPixel(xx, yy); r += Color.red(v); g += Color.green(v); bl += Color.blue(v); cnt++
        }
        return if (cnt == 0) 0 else Color.rgb(r / cnt, g / cnt, bl / cnt)
    }
    private fun drawLoupe(c: Canvas) {
        val pb = pickBmp ?: return; val sp = pickPos ?: return
        val pi = toImg(sp.x, sp.y); val px = pi.x.toInt(); val py = pi.y.toInt()
        val rad = 62f * dens; val cx = sp.x.coerceIn(rad, width - rad)
        val cy = if (sp.y - rad - 70f * dens > 0) sp.y - rad - 56f * dens else sp.y + rad + 56f * dens
        val cells = 15; val half = cells / 2
        val dst = RectF(cx - rad, cy - rad, cx + rad, cy + rad)
        c.save(); val clip = Path(); clip.addCircle(cx, cy, rad, Path.Direction.CW); c.clipPath(clip)
        c.drawColor(Color.BLACK)
        val src = Rect(px - half, py - half, px + half + 1, py + half + 1)
        val p = Paint().apply { isFilterBitmap = false }
        // Randbereiche außerhalb des Bildes bleiben schwarz
        val s2 = Rect(src); val d2 = RectF(dst); val cw = dst.width() / cells
        if (s2.left < 0) { d2.left += -s2.left * cw; s2.left = 0 }
        if (s2.top < 0) { d2.top += -s2.top * cw; s2.top = 0 }
        if (s2.right > pb.width) { d2.right -= (s2.right - pb.width) * cw; s2.right = pb.width }
        if (s2.bottom > pb.height) { d2.bottom -= (s2.bottom - pb.height) * cw; s2.bottom = pb.height }
        if (s2.width() > 0 && s2.height() > 0) c.drawBitmap(pb, s2, d2, p)
        c.restore()
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * dens; color = Color.WHITE }
        c.drawCircle(cx, cy, rad, ring)
        ring.strokeWidth = 1.5f * dens; ring.color = Color.BLACK
        c.drawRect(cx - cw / 2, cy - cw / 2, cx + cw / 2, cy + cw / 2, ring)
        val hex = String.format("#%06X", pickColor and 0xFFFFFF)
        val w = txt.measureText(hex) + 40 * dens
        pill.color = Color.argb(220, 30, 30, 30)
        c.drawRoundRect(cx - w / 2, cy + rad + 6 * dens, cx + w / 2, cy + rad + 34 * dens, 14 * dens, 14 * dens, pill)
        val sw = Paint().apply { this.color = pickColor }
        c.drawCircle(cx - w / 2 + 16 * dens, cy + rad + 20 * dens, 7 * dens, sw)
        c.drawText(hex, cx + 8 * dens, cy + rad + 26 * dens, txt)
        pill.color = Color.argb(190, 30, 30, 30)
    }

    // ---- Eingabe ----
    private fun toImg(x: Float, y: Float): PointF {
        m.reset(); m.postScale(scale, scale); m.postTranslate(tx, ty); m.invert(inv)
        val p = floatArrayOf(x, y); inv.mapPoints(p); return PointF(p[0], p[1])
    }
    private fun clampP(p: PointF): PointF { val b = bmp!!; return PointF(p.x.coerceIn(0f, b.width.toFloat()), p.y.coerceIn(0f, b.height.toFloat())) }
    private fun normRect(a: PointF, b: PointF) = RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val b = bmp ?: return true
        // Stift: nur der Stift-Zeiger zählt (Handballen/Finger daneben werden ignoriert, kein Zoomen währenddessen)
        var act = ev.actionMasked
        var sx = ev.x; var sy = ev.y
        if (act == MotionEvent.ACTION_DOWN) {
            val tt = ev.getToolType(0)
            stylusId = if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) ev.getPointerId(0) else -1
            multi = false
        }
        if (stylusId >= 0) {
            val idx = ev.findPointerIndex(stylusId)
            if (idx < 0) return true
            if (act == MotionEvent.ACTION_POINTER_DOWN && ev.actionIndex != idx) return true
            if (act == MotionEvent.ACTION_POINTER_UP) { if (ev.actionIndex != idx) return true; act = MotionEvent.ACTION_UP }
            if (act == MotionEvent.ACTION_POINTER_DOWN) return true
            sx = ev.getX(idx); sy = ev.getY(idx)
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) { /* weiter unten */ }
        } else {
            scaler.onTouchEvent(ev)
            if (ev.pointerCount >= 2) {
                val fx = (ev.getX(0) + ev.getX(1)) / 2; val fy = (ev.getY(0) + ev.getY(1)) / 2
                if (!multi) { multi = true; cur = null; dragCur = null; dragOrig = null; dragMode = 0; pickBmp = null; lasso = null; if (tool != Tool.CROP) cropRect = null }
                else { tx += fx - lastFx; ty += fy - lastFy; invalidate() }
                lastFx = fx; lastFy = fy
                return true
            }
            if (multi) { if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) multi = false; return true }
        }
        if (act == MotionEvent.ACTION_CANCEL && stylusId >= 0 && !moved && dragStart != null && (tool == Tool.TEXT || tool == Tool.NUMBER || tool == Tool.FILL || tool == Tool.POINTER)) act = MotionEvent.ACTION_UP
        val p = toImg(sx, sy)
        val slop = if (stylusId >= 0) 10f * dens else max(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), 8f * dens)
        val tol = 16f * dens / scale
        when (act) {
            MotionEvent.ACTION_DOWN -> {
                dragStart = p; moved = false; dragMode = 0
                when (tool) {
                    Tool.POINTER -> {
                        val sel = selected
                        val h = if (sel != null) handles(sel).firstOrNull { (_, hp) -> hypot(hp.x - p.x, hp.y - p.y) <= 28f * dens / scale } else null
                        val rotZone = sel is FormEl && h == null && sel.let { f ->
                            val r = f.bounds(); val c = f.center()
                            listOf(PointF(r.left, r.top), PointF(r.right, r.top), PointF(r.right, r.bottom), PointF(r.left, r.bottom)).any { q ->
                                val w = rotPt(q, c, f.rot); val d = hypot(w.x - p.x, w.y - p.y); d > 28f * dens / scale && d < 64f * dens / scale } }
                        if (sel != null && (h != null || rotZone)) {
                            val h = h ?: (4 to p)
                            dragOrig = sel; dragCur = sel; dragHandle = h.first
                            dragMode = when { h.first == 4 -> 4; h.first == 5 -> 5; sel is LineEl || sel is DimEl -> 3; else -> 2 }
                            tapOnSelected = false
                        } else {
                            val hit = els.lastOrNull { it.hit(p.x, p.y, tol) }
                            tapOnSelected = hit != null && selected === hit
                            if (hit != null) { select(hit); dragOrig = hit; dragCur = hit; dragMode = 1 } else select(null)
                        }
                    }
                    Tool.PEN, Tool.MARKER -> cur = PenEl(listOf(clampP(p)), color, thick * unit, tool == Tool.MARKER)
                    Tool.ARROW, Tool.LINE -> cur = lineOf(p, p)
                    Tool.RECT -> cur = formOf(p, p)
                    Tool.PIXEL, Tool.SOFTEN -> {
                        if (shapeOfBlur() == 2) lasso = arrayListOf(clampP(p)) else cropRect = RectF(p.x, p.y, p.x, p.y)
                    }
                    Tool.CROP -> cropRect = RectF(p.x, p.y, p.x, p.y)
                    Tool.DIM -> { dimDownStage = dimStage; when (dimStage) { 0 -> { dimA = clampP(p); dimB = dimA }; 1 -> dimB = clampP(p); else -> dimOff = projOff(p) } }
                    Tool.PIPETTE -> { pickBmp = export(); pickPos = PointF(sx, sy); updatePick(p) }
                    else -> {}
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val s = dragStart ?: return true
                if (hypot(p.x - s.x, p.y - s.y) * scale > slop) moved = true
                when (tool) {
                    Tool.POINTER -> dragOrig?.let { o -> if (moved || dragMode >= 2) dragCur = dragged(o, s, p) }
                    Tool.PEN, Tool.MARKER -> (cur as? PenEl)?.let { cur = it.copy(pts = it.pts + clampP(p)) }
                    Tool.ARROW, Tool.LINE -> cur = lineOf(s, clampP(p))
                    Tool.RECT -> cur = formOf(s, clampP(p))
                    Tool.PIXEL, Tool.SOFTEN -> if (lasso != null) lasso!!.add(clampP(p)) else cropRect = clipRect(normRect(s, p))
                    Tool.CROP -> cropRect = clipRect(normRect(s, p))
                    Tool.PIPETTE -> { pickPos = PointF(sx, sy); updatePick(p) }
                    Tool.DIM -> if (dimDownStage == 2) dimOff = projOff(p) else dimB = clampP(p)
                    else -> {}
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val s = dragStart ?: return true
                when (tool) {
                    Tool.POINTER -> {
                        val o = dragOrig; val n = dragCur
                        dragOrig = null; dragCur = null
                        if (o != null && n != null && n !== o && (moved || dragMode >= 2)) replace(o, n)
                        else if (o is TextEl && !moved && tapOnSelected) onTextRequest?.invoke(o.pos, o)
                        else if (o is DimEl && !moved && tapOnSelected) onDimText?.invoke(o, false)
                        dragMode = 0
                    }
                    Tool.PEN, Tool.MARKER -> { val c3 = cur; cur = null; if (c3 != null) finishNew(c3) }
                    Tool.ARROW, Tool.LINE, Tool.RECT -> {
                        val c2 = cur; cur = null
                        val ok = when (c2) {
                            is LineEl -> hypot(c2.b.x - c2.a.x, c2.b.y - c2.a.y) > 4f
                            is FormEl -> c2.r.width() > 4f && c2.r.height() > 4f
                            else -> false
                        }
                        if (c2 != null && moved && ok) finishNew(c2) else invalidate()
                    }
                    Tool.TEXT -> if (!moved) onTextRequest?.invoke(clampP(s), null)
                    Tool.NUMBER -> if (!moved) { val n = NumberEl(numberNext(), clampP(s), color, (thick * 2.5f + 6) * unit); finishNew(n) }
                    Tool.PIXEL, Tool.SOFTEN -> finishBlur()
                    Tool.CROP -> {
                        val r = cropRect
                        if (r != null && r.width() > 6 && r.height() > 6) onCropRequest?.invoke(Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()))
                        else { cropRect = null; invalidate() }
                    }
                    Tool.DIM -> when (dimDownStage) {
                        0 -> { if (moved && hypot(dimB.x - dimA.x, dimB.y - dimA.y) > 4f) { dimStage = 2; dimOff = 40f * dens / scale } else dimStage = 1 }
                        1 -> { if (hypot(dimB.x - dimA.x, dimB.y - dimA.y) > 4f) { dimStage = 2; dimOff = 40f * dens / scale } }
                        else -> {
                            val d = newDim(dimA, dimB, dimOff, "")
                            dimStage = 0; onDimText?.invoke(d, true)
                        }
                    }
                    Tool.FILL -> if (!moved) { val c0 = color; val md = Prefs.fillMode; val x = s.x.toInt(); val y = s.y.toInt(); val tolThick = thick; transform { Fx.fill(it, x, y, c0, md, (tolThick * 6).toInt()) }; if (!sticky) tool = Tool.POINTER }
                    Tool.PIPETTE -> { val col = pickColor; pickBmp = null; pickPos = null; invalidate(); onPicked?.invoke(col) }
                }
                dragStart = null
            }
            MotionEvent.ACTION_CANCEL -> { cur = null; dragCur = null; dragOrig = null; cropRect = null; lasso = null; pickBmp = null; dragStart = null; invalidate() }
        }
        return true
    }

    private fun newDim(a: PointF, b: PointF, off: Float, text: String): DimEl =
        DimEl(a, b, off, text, color, thick * unit, (10 + thick * 3.5f) * unit * Prefs.dimHead, (8 + thick * 2.2f) * unit * Prefs.dimText, Prefs.dimHead, Prefs.dimText)
    private fun dimPreview(): DimEl? = if (hypot(dimB.x - dimA.x, dimB.y - dimA.y) < 2f) null else newDim(dimA, dimB, if (dimStage == 2) dimOff else 0f, "")
    private fun projOff(p: PointF): Float {
        val dx = dimB.x - dimA.x; val dy = dimB.y - dimA.y; val l = max(1e-3f, hypot(dx, dy))
        return (p.x - (dimA.x + dimB.x) / 2) * (-dy / l) + (p.y - (dimA.y + dimB.y) / 2) * (dx / l)
    }
    fun addDim(d: DimEl) = finishNew(d)
    fun editDim(old: DimEl, text: String) = replace(old, old.copy(text = text))

    private fun clipRect(r: RectF): RectF { val b = bmp!!; r.intersect(0f, 0f, b.width.toFloat(), b.height.toFloat()); return r }
    private fun updatePick(p: PointF) { val pb = pickBmp ?: return; pickColor = sampleAt(pb, p.x.toInt(), p.y.toInt()) or (0xFF shl 24) }
    private fun shapeOfBlur() = if (tool == Tool.PIXEL) Prefs.blurShape else Prefs.softenShape

    private fun lineOf(a: PointF, b: PointF): LineEl {
        val arrow = tool == Tool.ARROW
        return LineEl(a, b, color, thick * unit, arrow, Prefs.arrowStyle, arrow && Prefs.arrowBoth, Prefs.dash)
    }
    private fun formOf(a: PointF, b: PointF) = FormEl(Prefs.rectForm, normRect(a, b), 0f, color, thick * unit, Prefs.dash)

    /** Ergebnis des Ziehens: verschieben, Größe ändern, Endpunkt ziehen oder drehen. */
    private fun dragged(o: Element, s: PointF, p: PointF): Element = when (dragMode) {
        1 -> o.moved(p.x - s.x, p.y - s.y)
        3 -> if (o is DimEl) o.withEnd(dragHandle, clampP(p)) else (o as LineEl).withEnd(dragHandle, clampP(p))
        5 -> (o as DimEl).withOffset(p)
        4 -> {
            val c = o.center()
            val d = Math.toDegrees((atan2(p.y - c.y, p.x - c.x) - atan2(s.y - c.y, s.x - c.x)).toDouble()).toFloat()
            var target = o.rot + d
            if (o !is LineEl && Prefs.rotSnap) { val snap = (target / 45f).roundToInt() * 45f; if (abs(snap - target) < 4f) target = snap }
            o.rotatedBy(if (o is LineEl) d else target - o.rot)
        }
        2 -> {
            val r = o.bounds(); val c = o.center()
            val corners = listOf(PointF(r.left, r.top), PointF(r.right, r.top), PointF(r.right, r.bottom), PointF(r.left, r.bottom))
            val opp = corners[(dragHandle + 2) % 4]
            val q = o.unrot(p.x, p.y)
            val nl = normRect(opp, q)
            if (nl.width() < 8f) nl.right = nl.left + 8f
            if (nl.height() < 8f) nl.bottom = nl.top + 8f
            val wc = rotPt(PointF(nl.centerX(), nl.centerY()), c, o.rot)
            val nr = RectF(wc.x - nl.width() / 2, wc.y - nl.height() / 2, wc.x + nl.width() / 2, wc.y + nl.height() / 2)
            o.resized(nr)
        }
        else -> o
    }

    private fun finishBlur() {
        val comp = export(); val s = dragStart
        val shape = shapeOfBlur(); val edge = if (tool == Tool.PIXEL) Prefs.blurEdge else Prefs.softenEdge
        val poly = lasso; val rect = cropRect
        lasso = null; cropRect = null
        if (comp == null) return
        val box: Rect = if (shape == 2 && poly != null && poly.size > 2) {
            val r = RectF(poly[0].x, poly[0].y, poly[0].x, poly[0].y); poly.forEach { r.union(it.x, it.y) }
            Rect(r.left.toInt(), r.top.toInt(), ceil(r.right).toInt(), ceil(r.bottom).toInt())
        } else if (rect != null) Rect(rect.left.toInt(), rect.top.toInt(), ceil(rect.right).toInt(), ceil(rect.bottom).toInt()) else { invalidate(); return }
        box.intersect(0, 0, comp.width, comp.height)
        if (box.width() < 6 || box.height() < 6) { invalidate(); return }
        val region = Bitmap.createBitmap(comp, box.left, box.top, box.width(), box.height())
        val maxDim = max(comp.width, comp.height)
        val fx = if (tool == Tool.PIXEL) Fx.pixelate(region, max(8, maxDim / 90)) else Fx.soften(region, max(6, maxDim / 110))
        val local = poly?.map { PointF(it.x - box.left, it.y - box.top) }
        val img = Fx.masked(fx, shape, local, edge, unit)
        finishNew(ImageEl(img, RectF(box)))
    }
}
