package de.micha3582.knipser

import android.Manifest
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.graphics.PathParser
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var ed: EditorView
    private lateinit var btnUndo: IconButton
    private lateinit var btnRedo: IconButton
    private lateinit var btnDel: IconButton
    private lateinit var btnFront: IconButton
    private lateinit var btnBack: IconButton
    private var lastFitTap = 0L
    private lateinit var thickBar: SeekBar
    private lateinit var optRow: LinearLayout
    private lateinit var imageBar: LinearLayout
    private lateinit var imageBars: LinearLayout
    private lateinit var swatchRow: LinearLayout
    private val toolBtns = HashMap<Tool, IconButton>()
    private val toolThick = HashMap<Tool, Float>()
    private val swatches = ArrayList<View>()
    private val blue = Color.parseColor("#1E88E5")
    private var pendingSave = false
    private var dirty = false
    private var prevTool = Tool.POINTER
    private var syncing = false
    private var lastTapTime = 0L
    private var lastTapTool: Tool? = null

    private val palette = intArrayOf(
        Color.parseColor("#E53935"), Color.parseColor("#FB8C00"), Color.parseColor("#FDD835"), Color.parseColor("#43A047"),
        Color.parseColor("#1E88E5"), Color.parseColor("#8E24AA"), Color.BLACK, Color.WHITE, Color.parseColor("#9E9E9E"), Color.parseColor("#37474F"))

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) load(uri) }
    private val permReq = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok && pendingSave) save() else if (!ok) toast("Ohne Speicher-Berechtigung kann nicht gespeichert werden")
        pendingSave = false
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Prefs.init(this)
        ed = EditorView(this)
        ed.onChange = { refresh() }
        ed.onSelect = { selectionChanged() }
        ed.onTextRequest = { p, existing -> askText(p, existing) }
        ed.onCropRequest = { r -> askCrop(r) }
        ed.onDimText = { d, isNew -> askDim(d, isNew) }
        ed.textStyle = { t -> t.copy(font = Prefs.tFont, bold = Prefs.tBold, italic = Prefs.tItalic, shadow = Prefs.tShadow,
            shDist = Prefs.tShDist, shAngle = Prefs.tShAngle, shBlur = Prefs.tShBlur, shAlpha = Prefs.tShAlpha) }
        ed.onPicked = { c -> setColor(c); ed.tool = prevTool; ed.applyColor(); refresh() }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#1B1B1B")) }
        root.setOnApplyWindowInsetsListener { v, ins ->
            @Suppress("DEPRECATION") v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins
        }

        // Obere Leiste
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#202020")); setPadding(dp(2), dp(2), dp(2), dp(2)) }
        fun tb(b: IconButton, a: () -> Unit): IconButton { b.iconDp = 22f; b.setOnClickListener { a() }; top.addView(b, LinearLayout.LayoutParams(0, dp(46), 1f)); return b }
        tb(IconButton(this, Ic.OPEN, null, "Bild öffnen")) { picker.launch("image/*") }
        btnUndo = tb(IconButton(this, Ic.UNDO, null, "Rückgängig")) { ed.undo() }
        btnRedo = tb(IconButton(this, Ic.REDO, null, "Wiederholen")) { ed.redo() }
        btnDel = tb(IconButton(this, Ic.TRASH, null, "Auswahl löschen")) { ed.deleteSelected() }
        tb(IconButton(this, Ic.FIT, null, "Bild einpassen · Doppeltipp = 100 %")) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastFitTap < 350) ed.zoom100() else ed.resetView()
            lastFitTap = now
        }
        lateinit var imgToggle: IconButton
        imgToggle = tb(IconButton(this, Ic.IMAGE, null, "Bild-Leiste (Drehen, Spiegeln, Größe …)")) {
            val on = imageBars.visibility != View.VISIBLE; imageBars.visibility = if (on) View.VISIBLE else View.GONE; Prefs.imageBar = on; imgToggle.active = on
        }
        imgToggle.active = Prefs.imageBar
        btnFront = tb(IconButton(this, Ic.FRONT, null, "Element nach vorne")) { ed.reorder(1) }
        btnBack = tb(IconButton(this, Ic.BACK, null, "Element nach hinten")) { ed.reorder(-1) }
        tb(IconButton(this, Ic.SHARE, null, "Teilen")) { share() }
        tb(IconButton(this, Ic.SAVE, null, "Speichern")) { saveClicked() }
        tb(IconButton(this, Ic.MORE, null, "Optionen")) { optionsDialog() }.apply { fillIcon = true }
        root.addView(top)

        // Werkzeuge
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), dp(2), dp(4), dp(2)) }
        listOf(
            Triple("Auswahl", Tool.POINTER, Ic.POINTER), Triple("Pfeil", Tool.ARROW, Ic.ARROW), Triple("Rahmen", Tool.RECT, Ic.RECT),
            Triple("Linie", Tool.LINE, Ic.LINE), Triple("Stift", Tool.PEN, Ic.PEN), Triple("Marker", Tool.MARKER, Ic.MARKER),
            Triple("Text", Tool.TEXT, Ic.TEXT), Triple("Nummer", Tool.NUMBER, Ic.NUMBER), Triple("Maß", Tool.DIM, Ic.DIM), Triple("Verpixeln", Tool.PIXEL, Ic.PIXEL),
            Triple("Weich", Tool.SOFTEN, Ic.SOFTEN), Triple("Zuschnitt", Tool.CROP, Ic.CROP), Triple("Füllen", Tool.FILL, Ic.FILL),
            Triple("Pipette", Tool.PIPETTE, Ic.PIPETTE)
        ).forEach { (n, t, ic) ->
            val b = IconButton(this, ic, n)
            if (t == Tool.ARROW) b.fillIcon = true
            b.setOnClickListener {
                val now = android.os.SystemClock.uptimeMillis()
                if (t != Tool.POINTER && t == ed.tool && t == lastTapTool && now - lastTapTime < 450) { ed.sticky = !ed.sticky; toast(if (ed.sticky) "Werkzeug festgehalten (nochmal doppelt tippen = lösen)" else "Werkzeug nicht mehr festgehalten"); refresh() }
                else setTool(t)
                lastTapTime = now; lastTapTool = t
            }; toolBtns[t] = b
            tools.addView(b, LinearLayout.LayoutParams(dp(62), dp(54)))
        }
        root.addView(hscroll(tools).apply { setBackgroundColor(Color.parseColor("#262626")) })

        // Einklappbare Leiste „Bild“ (Drehen, Spiegeln, Größe …)
        imageBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#2A2A2A")); setPadding(dp(2), dp(2), dp(2), dp(2)); }
        listOf(
            Triple("Links", "M6,12 A7,7 0 1 1 12,19 M6,12 L3,9 M6,12 L9,9", { fx { Fx.rotate(it, 270f) } }),
            Triple("Rechts", "M18,12 A7,7 0 1 0 12,19 M18,12 L21,9 M18,12 L15,9", { fx { Fx.rotate(it, 90f) } }),
            Triple("Spiegeln", "M12,3 V21 M8,7 L3,12 L8,17 Z M16,7 L21,12 L16,17 Z", { fx { Fx.flip(it, true) } }),
            Triple("Kippen", "M3,12 H21 M7,8 L12,3 L17,8 Z M7,16 L12,21 L17,16 Z", { fx { Fx.flip(it, false) } }),
            Triple("Größe", "M5,19 L19,5 M19,5 H12 M19,5 V12 M5,19 H12 M5,19 V12", { if (ed.hasImage()) resizeDialog() }),
            Triple("Rand", "M12,3 V8 M12,21 V16 M3,12 H8 M21,12 H16 M9,9 H15 V15 H9 Z", { canvasDialog() }),
            Triple("Hell", "M12,4 A8,8 0 1 0 12,20 A8,8 0 1 0 12,4 Z M12,4 V20", { brightDialog() }),
            Triple("Grau", "M4,4 H20 V20 H4 Z M12,4 V20 M4,12 H12", { fx { Fx.matrix(it, Fx.gray) } })
        ).forEach { (n, ic, act) ->
            val b = IconButton(this, ic, n); b.setOnClickListener { if (ed.hasImage()) act() else toast("Erst ein Bild öffnen") }
            imageBar.addView(b, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        val imageBar2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#2A2A2A")); setPadding(dp(2), 0, dp(2), dp(2)) }
        listOf(
            Triple("Farbton", "M12,3 C12,3 5,11 5,15 A7,7 0 0 0 19,15 C19,11 12,3 12,3 Z", { sliders("Farbton / Sättigung", listOf(Triple("Farbton", -180..180, 0), Triple("Sättigung", -100..100, 0), Triple("Helligkeit", -100..100, 0))) { v -> fx { Fx.matrix(it, Fx.hueSat(v[0], v[1], v[2])) } } }),
            Triple("Balance", "M12,3 V21 M5,8 H19 M5,8 L2,14 H8 Z M19,8 L16,14 H22 Z", { sliders("Farbbalance", listOf(Triple("Rot", -100..100, 0), Triple("Grün", -100..100, 0), Triple("Blau", -100..100, 0))) { v -> fx { Fx.matrix(it, Fx.balance(v[0], v[1], v[2])) } } }),
            Triple("Invert.", "M3,3 H14 V14 H3 Z M10,10 H21 V21 H10 Z", { fx { Fx.matrix(it, Fx.invert) } }),
            Triple("Schärfen", "M12,3 L21,20 H3 Z M12,10 V15", { fx { Fx.sharpen(it) } }),
            Triple("Auflösen", "M4,4 H10 V10 H4 Z M14,4 H20 V10 H14 Z M4,14 H10 V20 H4 Z M14,14 H20 V20 H14 Z", { sliders("Auflösen", listOf(Triple("Blockgröße", 2..80, 12))) { v -> fx { Fx.pixelate(it, v[0]) } } }),
            Triple("Rahmen", "M3,3 H21 V21 H3 Z M7,7 H17 V17 H7 Z", { sliders("Rahmen (aktuelle Farbe)", listOf(Triple("Breite", 1..80, 6))) { v -> val c = ed.color; fx { Fx.border(it, v[0], c) } } }),
            Triple("Schatten", "M4,4 H15 V15 H4 Z M18,8 V18 H8 M20,11 V20 H11", { sliders("Schatten", listOf(Triple("Abstand", 0..40, 6), Triple("Weichheit", 1..40, 7), Triple("Deckkraft", 5..100, 50))) { v -> fx { Fx.shadow(it, v[0], v[1], v[2]) } } }),
            Triple("Marke", "M4,20 L12,4 L20,20 M7.5,14 H16.5", { watermarkDialog() })
        ).forEach { (n, ic, act) ->
            val b = IconButton(this, ic, n); b.setOnClickListener { if (ed.hasImage()) act() else toast("Erst ein Bild öffnen") }
            imageBar2.addView(b, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        imageBars = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (Prefs.imageBar) View.VISIBLE else View.GONE }
        imageBars.addView(imageBar); imageBars.addView(imageBar2)
        root.addView(imageBars)

        // Optionen zum Werkzeug
        optRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(6), 0) }
        root.addView(hscroll(optRow).apply { setBackgroundColor(Color.parseColor("#222222")) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))

        root.addView(ed, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Untere Leiste: Farben + Stärke
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#262626")); setPadding(dp(8), dp(4), dp(8), dp(4)) }
        swatchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bottom.addView(swatchRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
        val tr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tr.addView(TextView(this).apply { text = "Stärke"; setTextColor(Color.LTGRAY) })
        thickBar = SeekBar(this).apply {
            max = 19; progress = 3
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, user: Boolean) {
                    if (!user || syncing) return
                    ed.thick = (p + 1).toFloat(); thickKind()?.let { k -> toolThick[k] = ed.thick; Prefs.setThick(k.name, ed.thick) }; ed.applyThick()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        tr.addView(thickBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) })
        bottom.addView(tr)
        root.addView(bottom)
        setContentView(root)
        ed.color = Prefs.color ?: ed.color; ed.thick = Prefs.getThick("ARROW", 4f); syncing = true; thickBar.progress = (ed.thick.toInt() - 1).coerceIn(0, 19); syncing = false
        buildSwatches()
        refresh()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (Prefs.autoSave && ed.hasImage()) { if (dirty) saveClicked(); closedAt = android.os.SystemClock.elapsedRealtime(); moveTaskToBack(true) }
                else if (dirty && ed.hasImage()) AlertDialog.Builder(this@MainActivity).setTitle("Änderungen speichern?")
                    .setPositiveButton("Speichern") { _, _ -> saveClicked(); finish() }
                    .setNegativeButton("Verwerfen") { _, _ -> finish() }
                    .setNeutralButton("Abbrechen", null).showStyled()
                else finish()
            }
        })
        if (s == null) handleIntent(intent) else dirty = s.getBoolean("dirty")
    }

    override fun onStop() {
        super.onStop()
        if (Prefs.autoSave && dirty && ed.hasImage() && !isChangingConfigurations && Build.VERSION.SDK_INT > 28) save()
    }
    /** Zeitpunkt, an dem die App per Zurück „geschlossen“ wurde: Bearbeitung bleibt noch kurz erhalten. */
    private var closedAt = 0L
    private val keepMs = 30_000L
    override fun onRestart() {
        super.onRestart()
        if (closedAt > 0 && android.os.SystemClock.elapsedRealtime() - closedAt > keepMs) {
            closedAt = 0
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish()
        } else closedAt = 0
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); closedAt = 0; handleIntent(intent) }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putBoolean("dirty", dirty) }

    private fun handleIntent(i: Intent) {
        val uri: Uri? = when (i.action) {
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> i.data
            else -> null
        }
        if (uri != null) load(uri) else if (!ed.hasImage()) picker.launch("image/*")
    }

    private fun decode(uri: Uri): Bitmap? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: throw Exception("Bild nicht lesbar")
            val orient = try { contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } } catch (e: Exception) { null } ?: ExifInterface.ORIENTATION_NORMAL
            val mx = Matrix()
            when (orient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> mx.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> mx.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> mx.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> mx.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> mx.postScale(1f, -1f)
            }
            if (!mx.isIdentity) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, mx, true)
            if (bmp.config != Bitmap.Config.ARGB_8888) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
            return bmp
        } catch (e: Throwable) { toast("Fehler beim Öffnen: ${e.message}"); return null }
    }
    private fun load(uri: Uri) { decode(uri)?.let { ed.setImage(it); dirty = false; lastUri = null; lastFile = null; refresh() } }

    // ---- Werkzeuge, Optionen, Farben ----
    private fun setTool(t: Tool) {
        if (t == Tool.PIPETTE && ed.tool != Tool.PIPETTE) prevTool = ed.tool
        ed.tool = t
        if (t != Tool.POINTER && t != Tool.PIPETTE) {
            ed.thick = toolThick.getOrPut(t) { Prefs.getThick(t.name, 4f) }; syncing = true; thickBar.progress = (ed.thick.toInt() - 1).coerceIn(0, 19); syncing = false
        }
        refresh()
    }

    private fun setColor(c: Int) { ed.color = c; Prefs.color = c }

    /** Für welche Werkzeug-Art der Stärke-Regler gerade gilt (auch für das markierte Element). */
    private fun thickKind(): Tool? = if (ed.tool != Tool.POINTER) ed.tool.takeIf { it != Tool.PIPETTE } else when (val e = ed.selected) {
        is LineEl -> if (e.arrow) Tool.ARROW else Tool.LINE
        is FormEl -> Tool.RECT
        is PenEl -> if (e.marker) Tool.MARKER else Tool.PEN
        is TextEl -> Tool.TEXT
        is NumberEl -> Tool.NUMBER
        is DimEl -> Tool.DIM
        else -> null
    }

    private fun selectionChanged() {
        val s = ed.selected
        (s as? TextEl)?.let { t -> Prefs.tFont = t.font; Prefs.tBold = t.bold; Prefs.tItalic = t.italic; Prefs.tShadow = t.shadow
            Prefs.tShDist = t.shDist; Prefs.tShAngle = t.shAngle; Prefs.tShBlur = t.shBlur; Prefs.tShAlpha = t.shAlpha }
        if (s != null) {
            s.color?.let { ed.color = it }
            s.thick(ed.unit)?.let { t -> ed.thick = t.coerceIn(1f, 20f); syncing = true; thickBar.progress = (ed.thick.roundToInt() - 1).coerceIn(0, 19); syncing = false }
        }
        refresh()
    }

    private fun buildSwatches() {
        swatchRow.removeAllViews(); swatches.clear()
        fun cell(v: View) = swatchRow.addView(v, LinearLayout.LayoutParams(0, dp(40), 1f))
        cell(IconButton(this, Ic.PIPETTE, null, "Farbpipette").apply { iconDp = 22f; setOnClickListener { setTool(Tool.PIPETTE) } })
        val cols = palette.toList() + Prefs.customColors.take(1)
        cols.forEach { c ->
            val box = FrameLayout(this).apply { setOnClickListener { setColor(c); ed.applyColor(); refresh() } }
            val dot = View(this).apply { tag = c }
            swatches.add(dot)
            box.addView(dot, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            cell(box)
        }
        cell(IconButton(this, "M12,5 V19 M5,12 H19", null, "Eigene Farbe wählen").apply { iconDp = 22f; setOnClickListener { colorDialog() } })
        refresh()
    }

    private fun chip(text: String, on: Boolean = false, click: () -> Unit) {
        val tv = TextView(this).apply {
            this.text = text; setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0); background = GradientDrawable().apply { setColor(if (on) blue else Color.parseColor("#363636")); cornerRadius = dp(16).toFloat() }
            setOnClickListener { click() }
        }
        optRow.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { setMargins(dp(3), 0, dp(3), 0) })
    }

    private fun lockButton() {
        val b = IconButton(this, if (Prefs.rotSnap) Ic.LOCK else Ic.UNLOCK, null, "Drehen: einrasten bei 0°, 45°, 90° … (offen = frei drehen)")
        b.iconDp = 20f; b.active = Prefs.rotSnap
        b.setOnClickListener { Prefs.rotSnap = !Prefs.rotSnap; toast(if (Prefs.rotSnap) "Drehung rastet bei 0°, 45°, 90° … ein" else "Drehung frei"); refresh() }
        optRow.addView(b, LinearLayout.LayoutParams(dp(38), dp(34)).apply { setMargins(dp(3), 0, dp(3), 0) })
    }

    private fun buildOptions() {
        optRow.removeAllViews()
        val sel = ed.selected
        val ctx = when { sel is LineEl -> if (sel.arrow) Tool.ARROW else Tool.LINE; sel is FormEl -> Tool.RECT; sel is DimEl -> Tool.DIM; sel is TextEl -> Tool.TEXT; sel != null -> Tool.POINTER; else -> ed.tool }
        val selLine = sel as? LineEl; val selForm = sel as? FormEl
        fun dashChip() {
            val cur = selLine?.dash ?: selForm?.dash ?: Prefs.dash
            chip("Linie: " + DASH_NAMES[cur]) {
                choose("Linienart", DASH_NAMES, cur, { cv, i, w, h -> previewDash(cv, i, w, h) }) { i ->
                    Prefs.dash = i
                    ed.updateSelected { e -> when (e) { is LineEl -> e.copy(dash = i); is FormEl -> e.copy(dash = i); else -> null } }; refresh()
                }
            }
        }
        when (ctx) {
            Tool.TEXT -> {
                val st = sel as? TextEl
                fun upd() { ed.updateSelected { e -> (e as? TextEl)?.copy(font = Prefs.tFont, bold = Prefs.tBold, italic = Prefs.tItalic, shadow = Prefs.tShadow,
                    shDist = Prefs.tShDist, shAngle = Prefs.tShAngle, shBlur = Prefs.tShBlur, shAlpha = Prefs.tShAlpha) }; refresh() }
                chip("Schrift: " + FONT_NAMES[Prefs.tFont]) {
                    choose("Schriftart", FONT_NAMES, Prefs.tFont, { cv, i, w, h ->
                        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 20f; typeface = fontFace(i, Prefs.tBold, Prefs.tItalic) }
                        cv.drawText("Abc 123", 4f, h / 2 + 7f, p) }) { i -> Prefs.tFont = i; upd() }
                }
                if (st != null) lockButton()
                chip("Fett", Prefs.tBold) { Prefs.tBold = !Prefs.tBold; upd() }
                chip("Kursiv", Prefs.tItalic) { Prefs.tItalic = !Prefs.tItalic; upd() }
                chip(if (Prefs.tShadow) "Schatten ✓" else "Schatten", Prefs.tShadow) { Prefs.tShadow = !Prefs.tShadow; upd() }
                if (Prefs.tShadow) chip("Schatten einstellen …") {
                    fun withVals(t: TextEl, v: IntArray) = t.copy(shadow = true, shDist = v[0], shAngle = v[1], shBlur = v[2], shAlpha = v[3])
                    sliders("Textschatten", listOf(Triple("Abstand", 0..40, Prefs.tShDist), Triple("Winkel", 0..359, Prefs.tShAngle), Triple("Weichheit", 0..30, Prefs.tShBlur), Triple("Deckkraft", 5..100, Prefs.tShAlpha)),
                        live = { v -> ed.previewSelected((ed.selected as? TextEl)?.let { withVals(it, v) }) }) { v ->
                        Prefs.tShDist = v[0]; Prefs.tShAngle = v[1]; Prefs.tShBlur = v[2]; Prefs.tShAlpha = v[3]; upd() }
                }
            }
            Tool.ARROW -> {
                val st = selLine?.style ?: Prefs.arrowStyle; val both = selLine?.both ?: Prefs.arrowBoth
                chip("Spitze: " + ARROW_NAMES[st]) {
                    val ord = intArrayOf(3, 0, 1, 2, 4)   // Anzeige-Reihenfolge: Modern zuerst
                    choose("Pfeilspitze", Array(ord.size) { ARROW_NAMES[ord[it]] }, ord.indexOf(st), { cv, i, w, h -> previewArrow(cv, ord[i], w, h) }) { k ->
                        val i = ord[k]; Prefs.arrowStyle = i; ed.updateSelected { e -> (e as? LineEl)?.copy(style = i) }; refresh()
                    }
                }
                chip(if (both) "Doppelpfeil ✓" else "Doppelpfeil", both) {
                    Prefs.arrowBoth = !both; ed.updateSelected { e -> (e as? LineEl)?.copy(both = !both) }; refresh()
                }
                dashChip()
            }
            Tool.LINE -> dashChip()
            Tool.DIM -> if (sel is DimEl) {
                chip("Pfeil −") { Prefs.dimHead = Prefs.dimHead / 1.25f; ed.updateSelected { e -> (e as? DimEl)?.let { it.copy(head = it.head / 1.25f, mh = it.mh / 1.25f) } } }
                chip("Pfeil +") { Prefs.dimHead = Prefs.dimHead * 1.25f; ed.updateSelected { e -> (e as? DimEl)?.let { it.copy(head = it.head * 1.25f, mh = it.mh * 1.25f) } } }
                chip("Text −") { Prefs.dimText = Prefs.dimText / 1.25f; ed.updateSelected { e -> (e as? DimEl)?.let { it.copy(size = it.size / 1.25f, ms = it.ms / 1.25f) } } }
                chip("Text +") { Prefs.dimText = Prefs.dimText * 1.25f; ed.updateSelected { e -> (e as? DimEl)?.let { it.copy(size = it.size * 1.25f, ms = it.ms * 1.25f) } } }
                chip("Text ändern") { askDim(sel, false) }
            }
            Tool.RECT -> {
                val f = selForm?.form ?: Prefs.rectForm
                chip("Form: " + FORM_NAMES[f]) {
                    choose("Form", FORM_NAMES, f, { cv, i, w, h -> previewForm(cv, i, w, h) }) { i ->
                        Prefs.rectForm = i; ed.updateSelected { e -> (e as? FormEl)?.copy(form = i) }; refresh()
                    }
                }
                dashChip()
                lockButton()
            }
            Tool.PIXEL, Tool.SOFTEN -> {
                val px = ctx == Tool.PIXEL
                val sh = if (px) Prefs.blurShape else Prefs.softenShape; val ed2 = if (px) Prefs.blurEdge else Prefs.softenEdge
                val names = arrayOf("Rechteck", "Ellipse", "Freihand (Lasso)")
                chip("Form: " + names[sh]) { choose("Form", names, sh, null) { i -> if (px) Prefs.blurShape = i else Prefs.softenShape = i; refresh() } }
                val en = arrayOf("Harte Kante", "Weiche Kante", "Sehr weiche Kante")
                chip(en[ed2]) { choose("Kante", en, ed2, null) { i -> if (px) Prefs.blurEdge = i else Prefs.softenEdge = i; refresh() } }
            }
            Tool.FILL -> {
                val n = arrayOf("Fläche füllen", "Farbe im ganzen Bild ersetzen")
                chip(n[Prefs.fillMode]) { choose("Füllen", n, Prefs.fillMode, null) { i -> Prefs.fillMode = i; refresh() } }
            }
            Tool.PIPETTE -> {
                val vals = intArrayOf(1, 3, 5, 11, 31); val n = vals.map { if (it == 1) "1 Pixel" else "Ø $it × $it" }.toTypedArray()
                chip("Bereich: " + n[vals.indexOf(Prefs.pickSample).coerceAtLeast(0)]) { choose("Aufnahmebereich", n, vals.indexOf(Prefs.pickSample), null) { i -> Prefs.pickSample = vals[i]; refresh() } }
            }
            Tool.POINTER -> if (sel is ImageEl) lockButton()
            else -> {}
        }
    }

    private fun choose(title: String, names: Array<String>, cur: Int, preview: ((Canvas, Int, Float, Float) -> Unit)?, pick: (Int) -> Unit) {
        val d = resources.displayMetrics.density
        lateinit var dlg: AlertDialog
        val ad = object : BaseAdapter() {
            override fun getCount() = names.size
            override fun getItem(i: Int) = names[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, v: View?, p: ViewGroup?): View {
                val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(6), dp(16), dp(6)) }
                row.addView(TextView(this@MainActivity).apply { text = if (i == cur) "✓" else ""; textSize = 16f; setTextColor(blue) }, LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT))
                if (preview != null) row.addView(object : View(this@MainActivity) {
                    override fun onDraw(c: Canvas) { c.scale(d, d); preview(c, i, 80f, 30f) }
                }, LinearLayout.LayoutParams(dp(80), dp(30)).apply { rightMargin = dp(12) })
                row.addView(TextView(this@MainActivity).apply { text = names[i]; textSize = 16f; setTextColor(Color.WHITE) })
                row.setOnClickListener { pick(i); dlg.dismiss() }
                return row
            }
        }
        dlg = AlertDialog.Builder(this).setTitle(title).setAdapter(ad, null).create()
        styled(dlg).show()
    }

    private fun previewArrow(c: Canvas, i: Int, w: Float, h: Float) = LineEl(PointF(6f, h / 2), PointF(w - 6f, h / 2), Color.WHITE, 2.4f, true, i, false).draw(c, DrawCtx())
    private fun previewDash(c: Canvas, i: Int, w: Float, h: Float) = LineEl(PointF(6f, h / 2), PointF(w - 6f, h / 2), Color.WHITE, 2.4f, false, 0, false, i).draw(c, DrawCtx())
    private fun previewForm(c: Canvas, i: Int, w: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 1.8f }
        val path = PathParser.createPathFromPathData(FORM_ICONS[i]); val mt = Matrix(); mt.setScale(h / 24f, h / 24f); mt.postTranslate((w - h) / 2, 0f); path.transform(mt); c.drawPath(path, p)
    }

    private fun colorDialog() {
        val hsv = FloatArray(3); Color.colorToHSV(ed.color, hsv)
        val lay = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0) }
        val prev = View(this); lay.addView(prev, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
        val hex = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT; setSingleLine() }
        var lock = false
        fun upd() { val c = Color.HSVToColor(hsv); prev.setBackgroundColor(c); lock = true; hex.setText(String.format("#%06X", c and 0xFFFFFF)); lock = false }
        fun bar(name: String, max: Int, v: Int, set: (Int) -> Unit) {
            lay.addView(TextView(this).apply { text = name })
            lay.addView(SeekBar(this).apply { this.max = max; progress = v; setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { if (u) { set(p); upd() } }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {} }) })
        }
        bar("Farbton", 360, hsv[0].toInt()) { hsv[0] = it.toFloat().coerceAtMost(359.9f) }
        bar("Sättigung", 100, (hsv[1] * 100).toInt()) { hsv[1] = it / 100f }
        bar("Helligkeit", 100, (hsv[2] * 100).toInt()) { hsv[2] = it / 100f }
        lay.addView(hex)
        hex.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) { if (lock) return; try { val c = Color.parseColor(e.toString().trim()); Color.colorToHSV(c, hsv); prev.setBackgroundColor(c) } catch (x: Exception) {} }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} })
        upd()
        AlertDialog.Builder(this).setTitle("Eigene Farbe").setView(lay).setPositiveButton("OK") { _, _ ->
            val c = Color.HSVToColor(hsv); setColor(c)
            Prefs.customColors = (listOf(c) + Prefs.customColors.filter { it != c }).take(8)
            buildSwatches(); ed.applyColor()
        }.setNegativeButton("Abbrechen", null).showStyled()
    }

    private fun refresh() {
        btnUndo.isEnabled = ed.canUndo; btnRedo.isEnabled = ed.canRedo
        btnDel.isEnabled = ed.selected != null; btnFront.isEnabled = ed.selected != null; btnBack.isEnabled = ed.selected != null
        toolBtns.forEach { (t, b) -> b.active = t == ed.tool; b.locked = ed.sticky && t == ed.tool }
        swatches.forEach { v ->
            val c = v.tag as Int; val on = c == ed.color
            v.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c); setStroke(dp(if (on) 3 else 1), if (on) Color.WHITE else Color.parseColor("#666666")) }
        }
        if (ed.canUndo) dirty = true
        buildOptions()
    }

    // ---- Dialoge ----
    private fun askText(p: PointF, existing: TextEl?) {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(existing?.text ?: ""); setSelection(text.length)
        }
        AlertDialog.Builder(this).setTitle("Text").setView(et)
            .setPositiveButton("OK") { _, _ -> ed.addText(et.text.toString(), p, existing) }
            .setNegativeButton("Abbrechen", null).showStyled()
    }
    private fun askDim(d: DimEl, isNew: Boolean) {
        val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT; setSingleLine(); hint = "z. B. Ø 50 oder 120 mm"; if (!isNew) { setText(d.text); setSelection(text.length) } }
        AlertDialog.Builder(this).setTitle("Maßtext (leer = nur Maßlinie)").setView(et)
            .setPositiveButton("OK") { _, _ -> val t = et.text.toString(); if (isNew) ed.addDim(d.copy(text = t)) else ed.editDim(d, t) }
            .setNegativeButton("Abbrechen", null).showStyled()
    }
    private fun askCrop(r: Rect) {
        AlertDialog.Builder(this).setTitle("Zuschneiden?").setMessage("${r.width()} × ${r.height()} px")
            .setPositiveButton("Zuschneiden") { _, _ -> ed.doCrop(r); setTool(Tool.POINTER) }
            .setNegativeButton("Abbrechen") { _, _ -> ed.clearCrop() }
            .setOnCancelListener { ed.clearCrop() }.showStyled()
    }

    /** Regler-Dialog. Mit [live] wird nicht abgedunkelt, sitzt unten und lässt Eingaben im Bild durch: Änderungen sind sofort sichtbar. */
    private fun sliders(title: String, specs: List<Triple<String, IntRange, Int>>, live: ((IntArray) -> Unit)? = null, ok: (IntArray) -> Unit) {
        val lay = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(if (live != null) 2 else 10), dp(20), 0) }
        val vals = IntArray(specs.size) { specs[it].third }
        specs.forEachIndexed { i, (name, range, def) ->
            val l = TextView(this).apply { text = "$name: $def"; if (live != null) textSize = 13f }
            lay.addView(l)
            lay.addView(SeekBar(this).apply { max = range.last - range.first; progress = def - range.first
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { vals[i] = p + range.first; l.text = "$name: ${vals[i]}"; if (u) live?.invoke(vals) }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {} }) })
        }
        val dlg = styled(AlertDialog.Builder(this).setTitle(title).setView(lay)
            .setPositiveButton("Anwenden") { _, _ -> ed.previewSelected(null); ok(vals) }
            .setNegativeButton("Abbrechen") { _, _ -> ed.previewSelected(null) }.create())
        if (live != null) {
            dlg.setCanceledOnTouchOutside(false)
            dlg.setOnDismissListener { ed.previewSelected(null) }
            dlg.window?.apply {
                clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
                setGravity(Gravity.BOTTOM)
            }
        }
        dlg.show()
    }
    private fun fx(f: (Bitmap) -> Bitmap) { try { ed.transform(f) } catch (e: Throwable) { toast("Nicht möglich: ${e.javaClass.simpleName}") } }

    private fun optionsDialog() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)) }
        fun sw(text: String, sub: String, on: Boolean, set: (Boolean) -> Unit) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
            val tx = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            tx.addView(TextView(this).apply { this.text = text; textSize = 16f; setTextColor(Color.WHITE) })
            tx.addView(TextView(this).apply { this.text = sub; textSize = 12f; setTextColor(Color.parseColor("#9A9A9A")) })
            row.addView(tx, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Switch(this).apply { isChecked = on; setOnCheckedChangeListener { _, v -> set(v) } })
            col.addView(row)
        }
        sw("Automatisch speichern", "Beim Verlassen der App wird das Bild gespeichert – ohne Nachfrage", Prefs.autoSave) { Prefs.autoSave = it }
        sw("In Zwischenablage legen", "Jedes Speichern kopiert das Bild auch in die Zwischenablage", Prefs.clipSave) { Prefs.clipSave = it }
        val fmt = TextView(this).apply {
            text = "Bildformat: ${Prefs.format.uppercase()}  ›"; textSize = 16f; setTextColor(Color.WHITE); setPadding(0, dp(14), 0, dp(10))
            setOnClickListener { formatDialog() }
        }
        col.addView(fmt)
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "" }
        col.addView(TextView(this).apply {
            text = "MyMarker für Android  ·  Version $ver\nErstellt von Michael Arthen"; textSize = 12f; setTextColor(Color.parseColor("#9A9A9A")); setPadding(0, dp(18), 0, dp(6))
        })
        styled(AlertDialog.Builder(this).setTitle("Optionen").setView(col).setPositiveButton("Fertig", null).create()).show()
    }

    private fun styled(d: AlertDialog): AlertDialog {
        d.window?.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.parseColor("#262626")); cornerRadius = dp(16).toFloat() })
        return d
    }
    private fun AlertDialog.Builder.showStyled(): AlertDialog = styled(create()).also { it.show() }

    private fun canvasDialog() { sliders("Rand in Pixeln (aktuelle Farbe)", listOf(Triple("Rand", 1..400, 40))) { v -> val c = ed.color; fx { Fx.canvasExtend(it, v[0], c) } } }
    private fun brightDialog() { sliders("Helligkeit / Kontrast", listOf(Triple("Helligkeit", -100..100, 0), Triple("Kontrast", -100..100, 0))) { v -> fx { Fx.matrix(it, Fx.brightnessContrast(v[0], v[1])) } } }

    private fun resizeDialog() {
        val b = ed.export() ?: return
        val lay = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0) }
        val w = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(b.width.toString()); hint = "Breite" }
        val h = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(b.height.toString()); hint = "Höhe" }
        val lockBox = CheckBox(this).apply { text = "Seitenverhältnis beibehalten"; isChecked = true }
        var busy = false
        w.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) { if (busy || !lockBox.isChecked) return; val v = e.toString().toIntOrNull() ?: return; busy = true; h.setText((v * b.height / b.width.toFloat()).roundToInt().toString()); busy = false }
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {} })
        h.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) { if (busy || !lockBox.isChecked) return; val v = e.toString().toIntOrNull() ?: return; busy = true; w.setText((v * b.width / b.height.toFloat()).roundToInt().toString()); busy = false }
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {} })
        lay.addView(TextView(this).apply { text = "Breite (px)" }); lay.addView(w); lay.addView(TextView(this).apply { text = "Höhe (px)" }); lay.addView(h); lay.addView(lockBox)
        AlertDialog.Builder(this).setTitle("Bildgröße").setView(lay).setPositiveButton("Anwenden") { _, _ ->
            val nw = w.text.toString().toIntOrNull() ?: return@setPositiveButton; val nh = h.text.toString().toIntOrNull() ?: return@setPositiveButton
            if (nw in 1..12000 && nh in 1..12000) fx { Fx.resize(it, nw, nh) } else toast("Ungültige Größe")
        }.setNegativeButton("Abbrechen", null).showStyled()
    }

    private fun watermarkDialog() {
        val et = EditText(this).apply { setText("Vertraulich"); setSingleLine() }
        AlertDialog.Builder(this).setTitle("Wasserzeichen-Text (aktuelle Farbe)").setView(et)
            .setPositiveButton("Anwenden") { _, _ -> val t = et.text.toString(); val c = ed.color; if (t.isNotBlank()) fx { Fx.watermark(it, t, c) } }
            .setNegativeButton("Abbrechen", null).showStyled()
    }

    private fun formatDialog() {
        val fm = arrayOf("jpg", "png", "webp")
        choose("Bildformat beim Speichern", arrayOf("JPG", "PNG", "WebP"), fm.indexOf(Prefs.format), null) { i ->
            Prefs.format = fm[i]
            if (fm[i] != "png") sliders("Qualität", listOf(Triple("Qualität", 1..100, if (fm[i] == "jpg") Prefs.jpgQuality else Prefs.webpQuality))) { v -> if (fm[i] == "jpg") Prefs.jpgQuality = v[0] else Prefs.webpQuality = v[0] }
            toast("Format: ${fm[i].uppercase()}")
        }
    }

    // ---- Speichern / Teilen ----
    private fun stamp() = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.GERMANY).format(java.util.Date())
    private fun mime() = when (Prefs.format) { "png" -> "image/png"; "webp" -> "image/webp"; else -> "image/jpeg" }
    @Suppress("DEPRECATION")
    private fun encode(bmp: Bitmap, out: java.io.OutputStream) {
        when (Prefs.format) {
            "png" -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            "webp" -> Fx.onWhite(bmp).compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, Prefs.webpQuality, out)
            else -> Fx.onWhite(bmp).compress(Bitmap.CompressFormat.JPEG, Prefs.jpgQuality, out)
        }
    }

    private fun saveClicked() {
        if (!ed.hasImage()) return
        if (Build.VERSION.SDK_INT <= 28 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingSave = true; permReq.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return
        }
        save()
    }
    /** Zuletzt gespeicherte Datei dieser Bearbeitung: wird beim erneuten Speichern überschrieben statt neu angelegt. */
    private var lastUri: Uri? = null
    private var lastFile: File? = null
    private var lastFmt = ""

    private fun save(): Boolean {
        val out = ed.export() ?: return false
        val name = "MyMarker_${stamp()}.${Prefs.format}"
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                var done = false
                val old = lastUri
                if (old != null && lastFmt == Prefs.format) {
                    try { contentResolver.openOutputStream(old, "wt")?.use { encode(out, it); done = true } } catch (e: Exception) { done = false }
                }
                if (!done) {
                    val cv = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, mime())
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MyMarker")
                    }
                    val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: throw Exception("MediaStore")
                    contentResolver.openOutputStream(uri)?.use { encode(out, it) }
                    lastUri = uri
                }
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MyMarker"); dir.mkdirs()
                val f = lastFile?.takeIf { lastFmt == Prefs.format } ?: File(dir, name)
                f.outputStream().use { encode(out, it) }
                android.media.MediaScannerConnection.scanFile(this, arrayOf(f.path), null, null)
                lastFile = f
            }
            lastFmt = Prefs.format
            dirty = false
            if (Prefs.clipSave) { copyClip(false); toast("Gespeichert und in der Zwischenablage") } else toast("Gespeichert in Bilder/MyMarker")
            return true
        } catch (e: Exception) { toast("Speichern fehlgeschlagen: ${e.message}"); return false }
    }

    private fun shareUri(): Uri? {
        val out = ed.export() ?: return null
        val dir = File(cacheDir, "share"); dir.mkdirs(); dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, "knipser_${System.currentTimeMillis()}.${Prefs.format}")
        f.outputStream().use { encode(out, it) }
        return FileProvider.getUriForFile(this, "de.micha3582.knipser.files", f)
    }
    private fun share() {
        try {
            val uri = shareUri() ?: return
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = mime(); putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Teilen"))
        } catch (e: Exception) { toast("Teilen fehlgeschlagen: ${e.message}") }
    }
    private fun copyClip(say: Boolean = false) {
        try {
            val uri = shareUri() ?: return
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newUri(contentResolver, "MyMarker", uri)); if (say) toast("Bild kopiert")
        } catch (e: Exception) { toast("Kopieren fehlgeschlagen: ${e.message}") }
    }
    // ---- UI-Helfer ----
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun hscroll(v: View) = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(v) }
}
