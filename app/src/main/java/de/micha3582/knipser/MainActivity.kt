package de.micha3582.knipser

import android.Manifest
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import kotlin.math.max

class MainActivity : ComponentActivity() {
    private lateinit var ed: EditorView
    private lateinit var btnUndo: IconButton
    private lateinit var btnRedo: IconButton
    private lateinit var btnDel: IconButton
    private lateinit var thickBar: SeekBar
    private val toolBtns = HashMap<Tool, IconButton>()
    private val bg = Color.parseColor("#1B1B1B")
    private val blue = Color.parseColor("#1E88E5")
    private val swatches = ArrayList<View>()
    private var pendingSave = false
    private var dirty = false

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) load(uri) }
    private val permReq = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok && pendingSave) save() else if (!ok) toast("Ohne Speicher-Berechtigung kann nicht gespeichert werden")
        pendingSave = false
    }

    private val colors = intArrayOf(
        Color.parseColor("#E53935"), Color.parseColor("#FB8C00"), Color.parseColor("#FDD835"), Color.parseColor("#43A047"),
        Color.parseColor("#1E88E5"), Color.parseColor("#8E24AA"), Color.WHITE, Color.BLACK)

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        ed = EditorView(this)
        ed.onChange = { refresh() }
        ed.onTextRequest = { p, existing -> askText(p, existing) }
        ed.onCropRequest = { r -> askCrop(r) }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom); ins
        }

        // Obere Leiste: gleich breite Symbolknöpfe, passt ohne Scrollen
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#202020")); setPadding(dp(4), dp(2), dp(4), dp(2)) }
        fun tb(b: IconButton, a: () -> Unit): IconButton { b.setOnClickListener { a() }; top.addView(b, LinearLayout.LayoutParams(0, dp(46), 1f)); return b }
        tb(IconButton(this, Ic.OPEN, null, "Bild öffnen")) { picker.launch("image/*") }
        btnUndo = tb(IconButton(this, Ic.UNDO, null, "Rückgängig")) { ed.undo() }
        btnRedo = tb(IconButton(this, Ic.REDO, null, "Wiederholen")) { ed.redo() }
        btnDel = tb(IconButton(this, Ic.TRASH, null, "Auswahl löschen")) { ed.deleteSelected() }
        tb(IconButton(this, Ic.FIT, null, "Bild einpassen (Zoom zurücksetzen)")) { ed.resetView() }
        tb(IconButton(this, Ic.ZOOM, null, "Zoom 100 %")) { ed.zoom100() }
        tb(IconButton(this, Ic.SHARE, null, "Teilen")) { share() }
        tb(IconButton(this, Ic.SAVE, null, "Speichern")) { saveClicked() }
        root.addView(top)

        // Werkzeuge: Symbol mit kleiner Beschriftung, seitlich scrollbar
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), dp(2), dp(4), dp(2)) }
        listOf(
            Triple("Auswahl", Tool.POINTER, Ic.POINTER), Triple("Pfeil", Tool.ARROW, Ic.ARROW), Triple("Rahmen", Tool.RECT, Ic.RECT),
            Triple("Ellipse", Tool.ELLIPSE, Ic.ELLIPSE), Triple("Linie", Tool.LINE, Ic.LINE), Triple("Stift", Tool.PEN, Ic.PEN),
            Triple("Marker", Tool.MARKER, Ic.MARKER), Triple("Text", Tool.TEXT, Ic.TEXT), Triple("Nummer", Tool.NUMBER, Ic.NUMBER),
            Triple("Pixeln", Tool.PIXEL, Ic.PIXEL), Triple("Zuschnitt", Tool.CROP, Ic.CROP)
        ).forEach { (n, t, ic) ->
            val b = IconButton(this, ic, n)
            b.setOnClickListener { ed.tool = t; refresh() }; toolBtns[t] = b
            tools.addView(b, LinearLayout.LayoutParams(dp(60), dp(54)))
        }
        root.addView(hscroll(tools).apply { setBackgroundColor(Color.parseColor("#262626")) })

        root.addView(ed, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Untere Leiste: Farben + Stärke
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#262626")); setPadding(dp(8), dp(4), dp(8), dp(4)) }
        val cr = row()
        colors.forEach { c ->
            val v = View(this).apply {
                tag = c
                setOnClickListener { ed.color = c; ed.applyStyle(); refresh() }
            }
            swatches.add(v)
            cr.addView(v, LinearLayout.LayoutParams(dp(34), dp(34)).apply { setMargins(dp(5), dp(2), dp(5), dp(2)) })
        }
        bottom.addView(hscroll(cr))
        val tr = row(); tr.gravity = Gravity.CENTER_VERTICAL
        tr.addView(TextView(this).apply { text = "Stärke"; setTextColor(Color.LTGRAY) })
        thickBar = SeekBar(this).apply {
            max = 19; progress = 3
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, user: Boolean) { if (user) { ed.thick = (p + 1).toFloat(); ed.applyStyle() } }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        tr.addView(thickBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) })
        bottom.addView(tr)
        root.addView(bottom)
        setContentView(root)
        ed.thick = 4f
        refresh()

        if (s == null) handleIntent(intent) else dirty = s.getBoolean("dirty")
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handleIntent(i) }

    private fun handleIntent(i: Intent) {
        val uri: Uri? = when (i.action) {
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> i.data
            else -> null
        }
        if (uri != null) load(uri) else if (ed.bmp == null) picker.launch("image/*")
    }

    private fun load(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: throw Exception("Bild nicht lesbar")
            val orient = contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
            val mx = Matrix()
            when (orient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> mx.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> mx.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> mx.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> mx.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> mx.postScale(1f, -1f)
            }
            if (!mx.isIdentity) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, mx, true)
            if (!bmp.isMutable || bmp.config != Bitmap.Config.ARGB_8888) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
            ed.setImage(bmp); dirty = false
        } catch (e: Exception) { toast("Fehler beim Öffnen: ${e.message}") }
    }

    private fun refresh() {
        btnUndo.isEnabled = ed.canUndo; btnRedo.isEnabled = ed.canRedo
        btnDel.isEnabled = ed.selected != null
        toolBtns.forEach { (t, b) -> b.active = t == ed.tool }
        swatches.forEach { v ->
            val c = v.tag as Int; val on = c == ed.color
            v.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c); setStroke(dp(if (on) 3 else 1), if (on) Color.WHITE else Color.parseColor("#666666")) }
        }
        if (ed.canUndo) dirty = true
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putBoolean("dirty", dirty) }

    // ---- Dialoge ----
    private fun askText(p: PointF, existing: TextEl?) {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(existing?.text ?: ""); setSelection(text.length)
        }
        AlertDialog.Builder(this).setTitle("Text").setView(et)
            .setPositiveButton("OK") { _, _ -> ed.addText(et.text.toString(), p, existing) }
            .setNegativeButton("Abbrechen", null).show()
    }

    private fun askCrop(r: Rect) {
        AlertDialog.Builder(this).setTitle("Zuschneiden?").setMessage("${r.width()} × ${r.height()} px")
            .setPositiveButton("Zuschneiden") { _, _ -> ed.doCrop(r); ed.tool = Tool.POINTER; refresh() }
            .setNegativeButton("Abbrechen") { _, _ -> ed.clearCrop() }
            .setOnCancelListener { ed.clearCrop() }.show()
    }

    // ---- Speichern / Teilen ----
    private fun saveClicked() {
        if (ed.bmp == null) return
        if (Build.VERSION.SDK_INT <= 28 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingSave = true; permReq.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return
        }
        save()
    }

    private fun save() {
        val out = ed.export() ?: return
        val name = "Knipser_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.GERMANY).format(java.util.Date()) + ".png"
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Knipser")
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: throw Exception("MediaStore")
                contentResolver.openOutputStream(uri)?.use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Knipser"); dir.mkdirs()
                val f = File(dir, name); f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                android.media.MediaScannerConnection.scanFile(this, arrayOf(f.path), null, null)
            }
            dirty = false; toast("Gespeichert: Bilder/Knipser/$name")
        } catch (e: Exception) { toast("Speichern fehlgeschlagen: ${e.message}") }
    }

    private fun share() {
        val out = ed.export() ?: return
        try {
            val dir = File(cacheDir, "share"); dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            val f = File(dir, "knipser_${System.currentTimeMillis()}.png")
            f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(this, "de.micha3582.knipser.files", f)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "image/png"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Teilen"))
        } catch (e: Exception) { toast("Teilen fehlgeschlagen: ${e.message}") }
    }

    // ---- UI-Helfer ----
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), dp(3), dp(4), dp(3)) }
    private fun hscroll(v: View) = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(v) }
    private fun rounded(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(5).toFloat() }
    private fun btn(t: String, a: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(Color.WHITE); background = rounded(Color.parseColor("#363636"))
        minWidth = 0; minimumWidth = dp(44); setPadding(dp(12), 0, dp(12), 0); textSize = 14f
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)).apply { setMargins(dp(2), 0, dp(2), 0) }
        setOnClickListener { a() }
    }
}
