package com.parkar.geocam

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.provider.MediaStore
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.StaticLayout
import android.text.TextPaint
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Draws ONE slim strip at the bottom of the photo, then saves to Pictures/GeoCam with GPS EXIF. */
object Stamper {

    fun process(ctx: Context, raw: File, s: Snap) {
        val src = BitmapFactory.decodeFile(raw.path) ?: error("decode failed")
        val deg = when (ExifInterface(raw.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        var bmp = src
        if (deg != 0f) {
            bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(deg) }, true)
            src.recycle()
        }
        if (!bmp.isMutable) {
            val m = bmp.copy(Bitmap.Config.ARGB_8888, true)
            bmp.recycle(); bmp = m
        }

        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = minOf(w, h) / 34f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val pad = paint.textSize * 0.6f
        val bar = paint.textSize * 0.25f
        val ls = Stamp.lines(s)
        val sb = SpannableStringBuilder(ls.joinToString("\n"))
        sb.setSpan(RelativeSizeSpan(1.2f), 0, ls[0].length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val lastStart = sb.length - ls.last().length
        sb.setSpan(ForegroundColorSpan(0xFF19D3B5.toInt()), lastStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val textW = (w - 2 * pad - bar).toInt()
        val layout = StaticLayout.Builder.obtain(sb, 0, sb.length, paint, textW).build()
        val stripH = layout.height + 2 * pad

        val c = Canvas(bmp)
        c.drawRect(0f, h - stripH, w, h, Paint().apply { color = 0xCC0B0F14.toInt() })
        c.drawRect(0f, h - stripH, bar, h, Paint().apply { color = 0xFF19D3B5.toInt() })
        c.save(); c.translate(pad + bar, h - stripH + pad); layout.draw(c); c.restore()

        val name = "GEO_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
        val tmp = File(ctx.cacheDir, name)
        FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bmp.recycle()

        ExifInterface(tmp.path).apply {
            s.loc?.let {
                setLatLong(it.latitude, it.longitude)
                if (it.hasAltitude()) setAltitude(it.altitude)
            }
            setAttribute(ExifInterface.TAG_SOFTWARE, Stamp.CREDIT)
            saveAttributes()
        }

        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GeoCam")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: error("save failed")
        ctx.contentResolver.openOutputStream(uri)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
        cv.clear(); cv.put(MediaStore.Images.Media.IS_PENDING, 0)
        ctx.contentResolver.update(uri, cv, null, null)
        tmp.delete(); raw.delete()
    }
}
