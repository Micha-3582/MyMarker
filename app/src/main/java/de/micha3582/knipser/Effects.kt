package de.micha3582.knipser

import android.graphics.*
import kotlin.math.*

object Fx {
    private fun argb(b: Bitmap): Bitmap = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)

    /** Kastenunschärfe, dreimal hintereinander ≈ Gauß. */
    fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        if (r < 1) return
        val tmp = IntArray(px.size)
        repeat(3) { pass(px, tmp, w, h, r, true); pass(tmp, px, w, h, r, false) }
    }
    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horiz: Boolean) {
        val outer = if (horiz) h else w; val inner = if (horiz) w else h
        val win = 2 * r + 1
        for (o in 0 until outer) {
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            fun idx(i: Int) = if (horiz) o * w + i else i * w + o
            for (i in -r..r) { val v = src[idx(i.coerceIn(0, inner - 1))]; sa += v ushr 24; sr += (v shr 16) and 255; sg += (v shr 8) and 255; sb += v and 255 }
            for (i in 0 until inner) {
                dst[idx(i)] = ((sa / win) shl 24) or ((sr / win) shl 16) or ((sg / win) shl 8) or (sb / win)
                val add = src[idx((i + r + 1).coerceIn(0, inner - 1))]; val rem = src[idx((i - r).coerceIn(0, inner - 1))]
                sa += (add ushr 24) - (rem ushr 24); sr += ((add shr 16) and 255) - ((rem shr 16) and 255)
                sg += ((add shr 8) and 255) - ((rem shr 8) and 255); sb += (add and 255) - (rem and 255)
            }
        }
    }

    fun pixelate(src: Bitmap, block: Int): Bitmap {
        val sw = max(1, src.width / block); val sh = max(1, src.height / block)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        return Bitmap.createScaledBitmap(small, src.width, src.height, false)
    }
    fun soften(src: Bitmap, radius: Int): Bitmap {
        val b = argb(src).copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        boxBlur(px, b.width, b.height, radius); b.setPixels(px, 0, b.width, 0, 0, b.width, b.height); return b
    }

    /** Wendet eine Maske (Form + weiche Kante) auf das Bild an: außerhalb der Form durchsichtig. */
    fun masked(img: Bitmap, shape: Int, poly: List<PointF>?, edge: Int, unit: Float): Bitmap {
        if (shape == 0 && edge == 0) return img
        val w = img.width; val h = img.height
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val mc = Canvas(mask); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val inset = if (edge > 0) edge * 5f * unit else 0f
        when (shape) {
            1 -> mc.drawOval(RectF(inset, inset, w - inset, h - inset), p)
            2 -> if (poly != null && poly.size > 2) { val path = Path(); path.moveTo(poly[0].x, poly[0].y); poly.drop(1).forEach { path.lineTo(it.x, it.y) }; path.close(); mc.drawPath(path, p) }
            else -> mc.drawRect(inset, inset, w - inset, h - inset, p)
        }
        if (edge > 0) {
            val px = IntArray(w * h); mask.getPixels(px, 0, w, 0, 0, w, h)
            boxBlur(px, w, h, max(1, (edge * 4 * unit).toInt())); mask.setPixels(px, 0, w, 0, 0, w, h)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out); oc.drawBitmap(img, 0f, 0f, null)
        oc.drawBitmap(mask, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        return out
    }

    /** Flächenfüllung wie im Windows-Knipser (Toleranz je Farbkanal), Rand um 1 px erweitert und weich verlaufend. */
    fun fill(src: Bitmap, x: Int, y: Int, color: Int, mode: Int, tol: Int = 24): Bitmap {
        val b = argb(src).copy(Bitmap.Config.ARGB_8888, true)
        val w = b.width; val h = b.height
        if (x !in 0 until w || y !in 0 until h) return b
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val t = px[y * w + x]
        if ((t and 0xFFFFFF) == (color and 0xFFFFFF)) return b
        val tr = (t shr 16) and 255; val tg = (t shr 8) and 255; val tb = t and 255
        fun near(v: Int) = abs(((v shr 16) and 255) - tr) <= tol && abs(((v shr 8) and 255) - tg) <= tol && abs((v and 255) - tb) <= tol
        val mask = ByteArray(w * h)
        if (mode == 1) { for (i in px.indices) if (near(px[i])) mask[i] = 1 }
        else {
            val stack = IntArray(w * h); var sp = 0
            stack[sp++] = y * w + x; mask[y * w + x] = 1
            while (sp > 0) {
                val i = stack[--sp]; val cx = i % w; val cy = i / w
                if (cx > 0 && mask[i - 1].toInt() == 0 && near(px[i - 1])) { mask[i - 1] = 1; stack[sp++] = i - 1 }
                if (cx < w - 1 && mask[i + 1].toInt() == 0 && near(px[i + 1])) { mask[i + 1] = 1; stack[sp++] = i + 1 }
                if (cy > 0 && mask[i - w].toInt() == 0 && near(px[i - w])) { mask[i - w] = 1; stack[sp++] = i - w }
                if (cy < h - 1 && mask[i + w].toInt() == 0 && near(px[i + w])) { mask[i + w] = 1; stack[sp++] = i + w }
            }
        }
        // Rand glätten: 1 px dehnen, dann 3×3 mitteln → weicher Übergang statt ausgefranster Kante
        val dil = ByteArray(w * h)
        for (yy in 0 until h) for (xx in 0 until w) {
            var m = 0
            for (dy in -1..1) { val ny = yy + dy; if (ny < 0 || ny >= h) continue
                for (dx in -1..1) { val nx = xx + dx; if (nx in 0 until w && mask[ny * w + nx].toInt() != 0) { m = 1; break } }
                if (m == 1) break }
            dil[yy * w + xx] = m.toByte()
        }
        val cr = (color shr 16) and 255; val cg = (color shr 8) and 255; val cb = color and 255
        for (yy in 0 until h) for (xx in 0 until w) {
            var sum = 0
            for (dy in -1..1) { val ny = (yy + dy).coerceIn(0, h - 1); for (dx in -1..1) sum += dil[ny * w + (xx + dx).coerceIn(0, w - 1)] }
            if (sum == 0) continue
            val a = sum / 9f; val i = yy * w + xx; val v = px[i]
            val r = (((v shr 16) and 255) * (1 - a) + cr * a).toInt(); val g = (((v shr 8) and 255) * (1 - a) + cg * a).toInt(); val bl = ((v and 255) * (1 - a) + cb * a).toInt()
            px[i] = (255 shl 24) or (r shl 16) or (g shl 8) or bl
        }
        b.setPixels(px, 0, w, 0, 0, w, h); return b
    }

    fun matrix(src: Bitmap, cm: ColorMatrix): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }); return out
    }
    fun brightnessContrast(b: Int, c: Int): ColorMatrix {
        val s = (100 + c) / 100f; val t = 128f * (1 - s) + b * 2.55f
        return ColorMatrix(floatArrayOf(s, 0f, 0f, 0f, t, 0f, s, 0f, 0f, t, 0f, 0f, s, 0f, t, 0f, 0f, 0f, 1f, 0f))
    }
    fun hueSat(hue: Int, sat: Int, light: Int): ColorMatrix {
        val m = ColorMatrix(); m.setSaturation(max(0f, (100 + sat) / 100f))
        val a = Math.toRadians(hue.toDouble()); val co = cos(a).toFloat(); val si = sin(a).toFloat()
        m.postConcat(ColorMatrix(floatArrayOf(
            0.213f + co * 0.787f - si * 0.213f, 0.715f - co * 0.715f - si * 0.715f, 0.072f - co * 0.072f + si * 0.928f, 0f, 0f,
            0.213f - co * 0.213f + si * 0.143f, 0.715f + co * 0.285f + si * 0.140f, 0.072f - co * 0.072f - si * 0.283f, 0f, 0f,
            0.213f - co * 0.213f - si * 0.787f, 0.715f - co * 0.715f + si * 0.715f, 0.072f + co * 0.928f + si * 0.072f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f)))
        val l = light * 2.55f
        m.postConcat(ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, l, 0f, 1f, 0f, 0f, l, 0f, 0f, 1f, 0f, l, 0f, 0f, 0f, 1f, 0f))); return m
    }
    fun balance(r: Int, g: Int, b: Int) = ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, r * 1.28f, 0f, 1f, 0f, 0f, g * 1.28f, 0f, 0f, 1f, 0f, b * 1.28f, 0f, 0f, 0f, 1f, 0f))
    val invert = ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
    val gray = ColorMatrix().apply { setSaturation(0f) }

    fun sharpen(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val a = IntArray(w * h); argb(src).getPixels(a, 0, w, 0, 0, w, h)
        val o = a.copyOf()
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x; var res = a[i] and (255 shl 24)
            for (sh in intArrayOf(16, 8, 0)) {
                val v = 5 * ((a[i] shr sh) and 255) - ((a[i - 1] shr sh) and 255) - ((a[i + 1] shr sh) and 255) - ((a[i - w] shr sh) and 255) - ((a[i + w] shr sh) and 255)
                res = res or (v.coerceIn(0, 255) shl sh)
            }
            o[i] = res
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); out.setPixels(o, 0, w, 0, 0, w, h); return out
    }

    fun rotate(src: Bitmap, deg: Float): Bitmap { val m = Matrix(); m.postRotate(deg); return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true) }
    fun flip(src: Bitmap, horiz: Boolean): Bitmap { val m = Matrix(); if (horiz) m.postScale(-1f, 1f) else m.postScale(1f, -1f); return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true) }
    fun resize(src: Bitmap, w: Int, h: Int): Bitmap = Bitmap.createScaledBitmap(src, max(1, w), max(1, h), true)

    fun border(src: Bitmap, px: Int, color: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width + 2 * px, src.height + 2 * px, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(color); c.drawBitmap(src, px.toFloat(), px.toFloat(), null); return out
    }
    fun shadow(src: Bitmap, offset: Int, blur: Int, opacity: Int): Bitmap {
        val pad = blur * 2 + offset
        val w = src.width + pad * 2; val h = src.height + pad * 2
        val sh = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val a = Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, opacity / 100f, 0f))) }
        Canvas(sh).drawBitmap(src, (pad + offset).toFloat(), (pad + offset).toFloat(), a)
        val px = IntArray(w * h); sh.getPixels(px, 0, w, 0, 0, w, h); boxBlur(px, w, h, blur); sh.setPixels(px, 0, w, 0, 0, w, h)
        Canvas(sh).drawBitmap(src, pad.toFloat(), pad.toFloat(), null); return sh
    }
    fun watermark(src: Bitmap, text: String, color: Int): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true); val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; alpha = 90; typeface = Typeface.DEFAULT_BOLD; textSize = max(src.width, src.height) / 14f }
        val tw = p.measureText(text)
        c.save(); c.rotate(-30f, src.width / 2f, src.height / 2f)
        val stepY = p.textSize * 3.2f; val stepX = tw + p.textSize * 2
        var y = -src.height.toFloat()
        while (y < src.height * 2f) { var x = -src.width.toFloat(); while (x < src.width * 2f) { c.drawText(text, x, y, p); x += stepX }; y += stepY }
        c.restore(); return out
    }
    fun canvasExtend(src: Bitmap, px: Int, color: Int) = border(src, px, color)
    fun onWhite(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(Color.WHITE); c.drawBitmap(src, 0f, 0f, null); return out
    }
}
