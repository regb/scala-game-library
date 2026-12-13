package sgl.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import java.io.File
import sgl.GlyphBitmap
import sgl.GlyphRasterizer

internal class AndroidGlyphRasterizer(context: Context, bytes: ByteArray) : GlyphRasterizer {
    private val face: Typeface

    init {
        val file = File.createTempFile("sgl", ".font", context.cacheDir)
        try {
            file.writeBytes(bytes)
            face = requireNotNull(Typeface.Builder(file).build()) { "Invalid font" }
        } finally {
            file.delete()
        }
    }

    override fun rasterize(codePoint: Int, pixelSize: Int): GlyphBitmap {
        val text = String(Character.toChars(codePoint))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = face
            textSize = pixelSize.toFloat()
            hinting = Paint.HINTING_OFF
        }
        val bounds = Rect()
        paint.getTextBounds(text, 0, text.length, bounds)
        if (bounds.isEmpty) return GlyphBitmap(0, 0, ByteArray(0), 0f, 0f)
        bounds.inset(-1, -1)
        val w = bounds.width()
        val h = bounds.height()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).drawText(text, -bounds.left.toFloat(), -bounds.top.toFloat(), paint)
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val alpha = ByteArray(pixels.size) { (pixels[it] ushr 24).toByte() }
            return GlyphBitmap(w, h, alpha, bounds.left.toFloat(), bounds.top.toFloat())
        } finally {
            bitmap.recycle()
        }
    }
}
