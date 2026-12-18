package de.micha3582.knipser

import android.content.Context
import android.content.SharedPreferences

/** Einstellungen wie in den Windows-Settings (Pfeilstil, Form, Kante, Füllmodus, Format …). */
object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(c: Context) { sp = c.getSharedPreferences("knipser", Context.MODE_PRIVATE) }
    private fun int(k: String, d: Int) = sp.getInt(k, d)
    private fun put(k: String, v: Int) = sp.edit().putInt(k, v).apply()
    var color: Int? get() = if (sp.contains("color")) sp.getInt("color", 0) else null; set(v) { if (v != null) put("color", v) }
    fun getThick(tool: String, d: Float) = sp.getFloat("thick_$tool", d)
    fun setThick(tool: String, v: Float) = sp.edit().putFloat("thick_$tool", v).apply()
    var autoSave get() = sp.getBoolean("autoSave", true); set(v) = sp.edit().putBoolean("autoSave", v).apply()
    var clipSave get() = sp.getBoolean("clipSave", true); set(v) = sp.edit().putBoolean("clipSave", v).apply()
    var tFont get() = int("tFont", 0); set(v) = put("tFont", v)
    var tBold get() = sp.getBoolean("tBold", true); set(v) = sp.edit().putBoolean("tBold", v).apply()
    var tItalic get() = sp.getBoolean("tItalic", false); set(v) = sp.edit().putBoolean("tItalic", v).apply()
    var tShadow get() = sp.getBoolean("tShadow", false); set(v) = sp.edit().putBoolean("tShadow", v).apply()
    var tShDist get() = int("tShDist", 8); set(v) = put("tShDist", v)
    var tShAngle get() = int("tShAngle", 45); set(v) = put("tShAngle", v)
    var tShBlur get() = int("tShBlur", 6); set(v) = put("tShBlur", v)
    var tShAlpha get() = int("tShAlpha", 60); set(v) = put("tShAlpha", v)
    var rotSnap get() = sp.getBoolean("rotSnap", true); set(v) = sp.edit().putBoolean("rotSnap", v).apply()
    var imageBar get() = sp.getBoolean("imageBar", false); set(v) = sp.edit().putBoolean("imageBar", v).apply()
    fun getF(k: String, d: Float) = sp.getFloat(k, d)
    fun setF(k: String, v: Float) = sp.edit().putFloat(k, v).apply()
    var dimHead get() = getF("dimHead", 1f); set(v) = setF("dimHead", v)
    var dimText get() = getF("dimText", 1f); set(v) = setF("dimText", v)
    var arrowStyle get() = int("arrowStyle", 3); set(v) = put("arrowStyle", v)
    var arrowBoth get() = sp.getBoolean("arrowBoth", false); set(v) = sp.edit().putBoolean("arrowBoth", v).apply()
    var dash get() = int("dash", 0); set(v) = put("dash", v)
    var rectForm get() = int("rectForm", 0); set(v) = put("rectForm", v)
    var blurShape get() = int("blurShape", 0); set(v) = put("blurShape", v)
    var softenShape get() = int("softenShape", 0); set(v) = put("softenShape", v)
    var blurEdge get() = int("blurEdge", 0); set(v) = put("blurEdge", v)
    var softenEdge get() = int("softenEdge", 0); set(v) = put("softenEdge", v)
    var fillMode get() = int("fillMode", 0); set(v) = put("fillMode", v)
    var pickSample get() = int("pickSample", 1); set(v) = put("pickSample", v)
    var format get() = sp.getString("format", "jpg") ?: "jpg"; set(v) = sp.edit().putString("format", v).apply()
    var jpgQuality get() = int("jpgQ", 92); set(v) = put("jpgQ", v)
    var webpQuality get() = int("webpQ", 90); set(v) = put("webpQ", v)
    var customColors: List<Int>
        get() = (sp.getString("custom", "") ?: "").split(',').mapNotNull { it.toIntOrNull() }
        set(v) = sp.edit().putString("custom", v.joinToString(",")).apply()
}
