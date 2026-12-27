package com.abuhaiba.scanner.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.abuhaiba.scanner.data.CropQuad
import com.abuhaiba.scanner.data.FilterType
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ImageProcessor {

    fun decodeUriWithExif(context: Context, uri: Uri, maxDim: Int = 2200): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null

            val rotation = try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val exif = ExifInterface(stream)
                    when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270
                        else -> 0
                    }
                } ?: 0
            } catch (_: Exception) {
                0
            }

            if (rotation != 0) rotateBitmap(raw, rotation).also { if (it !== raw) raw.recycle() }
            else raw
        } catch (_: Exception) {
            null
        }
    }

    private fun computeInSampleSize(w: Int, h: Int, maxDim: Int): Int {
        var sample = 1
        val largest = max(w, h)
        while (largest / sample > maxDim * 2) sample *= 2
        return max(1, sample)
    }

    fun rotateBitmap(source: Bitmap, degrees: Int): Bitmap {
        val norm = ((degrees % 360) + 360) % 360
        if (norm == 0) return source
        val m = Matrix().apply { postRotate(norm.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    }

    fun renderPage(
        source: Bitmap,
        cropQuad: CropQuad,
        filter: FilterType,
        brightness: Float,
        contrast: Float,
        rotationDegrees: Int
    ): Bitmap {
        val cropped = if (cropQuad.isFullImage()) source else perspectiveCrop(source, cropQuad)
        val rotated = if (rotationDegrees % 360 != 0) {
            rotateBitmap(cropped, rotationDegrees).also { if (it !== cropped && cropped !== source) cropped.recycle() }
        } else cropped
        val filtered = applyFilter(rotated, filter, brightness, contrast)
        if (rotated !== source && rotated !== filtered) rotated.recycle()
        return filtered
    }

    /**
     * Performs a 4-point perspective warp using Android's Matrix.setPolyToPoly.
     */
    fun perspectiveCrop(source: Bitmap, quad: CropQuad): Bitmap {
        val w = source.width.toFloat()
        val h = source.height.toFloat()

        val tlX = quad.topLeft.x.coerceIn(0f, 1f) * w
        val tlY = quad.topLeft.y.coerceIn(0f, 1f) * h
        val trX = quad.topRight.x.coerceIn(0f, 1f) * w
        val trY = quad.topRight.y.coerceIn(0f, 1f) * h
        val brX = quad.bottomRight.x.coerceIn(0f, 1f) * w
        val brY = quad.bottomRight.y.coerceIn(0f, 1f) * h
        val blX = quad.bottomLeft.x.coerceIn(0f, 1f) * w
        val blY = quad.bottomLeft.y.coerceIn(0f, 1f) * h

        val topW = hypot((trX - tlX).toDouble(), (trY - tlY).toDouble())
        val botW = hypot((brX - blX).toDouble(), (brY - blY).toDouble())
        val leftH = hypot((blX - tlX).toDouble(), (blY - tlY).toDouble())
        val rightH = hypot((brX - trX).toDouble(), (brY - trY).toDouble())

        val outW = max(200, max(topW, botW).roundToInt()).coerceAtMost(2400)
        val outH = max(200, max(leftH, rightH).roundToInt()).coerceAtMost(3200)

        val srcPts = floatArrayOf(tlX, tlY, trX, trY, brX, brY, blX, blY)
        val dstPts = floatArrayOf(0f, 0f, outW.toFloat(), 0f, outW.toFloat(), outH.toFloat(), 0f, outH.toFloat())

        val matrix = Matrix()
        val ok = matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)
        if (!ok) return source

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return out
    }

    fun applyFilter(
        source: Bitmap,
        filter: FilterType,
        brightness: Float = 0f,
        contrast: Float = 1f
    ): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        val cm = ColorMatrix()
        when (filter) {
            FilterType.ORIGINAL -> { /* no-op */ }
            FilterType.MAGIC_COLOR -> {
                val c = 1.28f
                val t = (-0.5f * c + 0.5f) * 255f + 16f
                cm.set(
                    floatArrayOf(
                        c, 0f, 0f, 0f, t,
                        0f, c, 0f, 0f, t,
                        0f, 0f, c, 0f, t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                val sat = ColorMatrix().apply { setSaturation(1.25f) }
                cm.postConcat(sat)
            }
            FilterType.GRAYSCALE -> {
                cm.setSaturation(0f)
                val c = 1.2f
                val t = (-0.5f * c + 0.5f) * 255f + 10f
                val boost = ColorMatrix(
                    floatArrayOf(
                        c, 0f, 0f, 0f, t,
                        0f, c, 0f, 0f, t,
                        0f, 0f, c, 0f, t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                cm.postConcat(boost)
            }
            FilterType.BW -> {
                cm.setSaturation(0f)
                val c = 2.6f
                val t = -180f
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            c, 0f, 0f, 0f, t,
                            0f, c, 0f, 0f, t,
                            0f, 0f, c, 0f, t,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            FilterType.BW_STRONG -> {
                cm.setSaturation(0f)
                val c = 4.2f
                val t = -360f
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            c, 0f, 0f, 0f, t,
                            0f, c, 0f, 0f, t,
                            0f, 0f, c, 0f, t,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            FilterType.LIGHTEN -> {
                val b = 32f
                cm.set(
                    floatArrayOf(
                        1.08f, 0f, 0f, 0f, b,
                        0f, 1.08f, 0f, 0f, b,
                        0f, 0f, 1.08f, 0f, b,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
        }

        // Apply manual brightness & contrast adjustments on top
        val clampedC = contrast.coerceIn(0.5f, 2.0f)
        val clampedB = brightness.coerceIn(-100f, 100f)
        val t = (-0.5f * clampedC + 0.5f) * 255f + clampedB
        if (clampedC != 1f || clampedB != 0f) {
            cm.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        clampedC, 0f, 0f, 0f, t,
                        0f, clampedC, 0f, 0f, t,
                        0f, 0f, clampedC, 0f, t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        paint.colorFilter = ColorMatrixColorFilter(cm)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    fun downscale(source: Bitmap, maxDim: Int): Bitmap {
        val largest = max(source.width, source.height)
        if (largest <= maxDim) return source
        val scale = maxDim.toFloat() / largest.toFloat()
        val w = max(1, (source.width * scale).roundToInt())
        val h = max(1, (source.height * scale).roundToInt())
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    /**
     * Composes a front & back ID card pair on a crisp A4 page at true printable scale.
     */
    fun composeIdCardOnA4(front: Bitmap, back: Bitmap?, copies: Int = 1): Bitmap {
        val a4W = 1240
        val a4H = 1754
        val out = Bitmap.createBitmap(a4W, a4H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val borderPaint = Paint().apply {
            color = Color.LTGRAY
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        val cardW = 505f // ~85.6mm @ 150 DPI
        val cardH = 318f // ~53.98mm @ 150 DPI
        val rows = copies.coerceIn(1, 2)
        val startY = if (rows == 1) (a4H - cardH * 2 - 70f) / 2f else 120f

        for (r in 0 until rows) {
            val topY = startY + r * (cardH * 2 + 120f)
            val leftX = (a4W - cardW) / 2f
            drawFitBitmap(canvas, front, leftX, topY, cardW, cardH, paint, borderPaint)
            if (back != null) {
                drawFitBitmap(canvas, back, leftX, topY + cardH + 55f, cardW, cardH, paint, borderPaint)
            }
        }
        return out
    }

    private fun drawFitBitmap(
        canvas: Canvas,
        bmp: Bitmap,
        x: Float,
        y: Float,
        boxW: Float,
        boxH: Float,
        paint: Paint,
        borderPaint: Paint
    ) {
        val scale = min(boxW / bmp.width, boxH / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dx = x + (boxW - dw) / 2f
        val dy = y + (boxH - dh) / 2f
        val scaled = Bitmap.createScaledBitmap(bmp, max(1, dw.roundToInt()), max(1, dh.roundToInt()), true)
        canvas.drawBitmap(scaled, dx, dy, paint)
        canvas.drawRect(dx, dy, dx + dw, dy + dh, borderPaint)
        if (scaled !== bmp) scaled.recycle()
    }

    /**
     * Splits a two-page book spread down the center into two separate pages (RTL: right page first).
     */
    fun splitBookSpread(source: Bitmap): List<Bitmap> {
        val w = source.width
        val h = source.height
        val half = w / 2
        if (half < 100 || h < 100) return listOf(source)
        val rightPage = Bitmap.createBitmap(source, half, 0, w - half, h)
        val leftPage = Bitmap.createBitmap(source, 0, 0, half, h)
        return listOf(rightPage, leftPage)
    }

    /**
     * Stamps a clean semi-transparent date & time badge onto the bottom-right corner of the photo.
     */
    fun stampTimestamp(source: Bitmap): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd  HH:mm", java.util.Locale.US)
        val label = sdf.format(java.util.Date())

        val textSize = (min(out.width, out.height) * 0.036f).coerceIn(22f, 58f)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            this.textSize = textSize
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(165, 15, 23, 42)
            style = Paint.Style.FILL
        }

        val padX = textSize * 0.55f
        val padY = textSize * 0.35f
        val textW = textPaint.measureText(label)
        val margin = textSize * 0.8f
        val rectLeft = out.width - margin - textW - padX * 2f
        val rectTop = out.height - margin - textSize - padY * 2f
        val rectRight = out.width - margin
        val rectBottom = out.height - margin
        val rect = android.graphics.RectF(rectLeft, rectTop, rectRight, rectBottom)
        canvas.drawRoundRect(rect, textSize * 0.35f, textSize * 0.35f, bgPaint)
        canvas.drawText(label, rectLeft + padX, rectBottom - padY - textPaint.descent() * 0.4f, textPaint)
        return out
    }

    /**
     * Composes an 8-copy printable passport / ID photo sheet (4x2 grid) on a crisp white A4 canvas.
     */
    fun composePassportPhotoSheet(photo: Bitmap): Bitmap {
        val a4W = 1240
        val a4H = 1754
        val out = Bitmap.createBitmap(a4W, a4H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val borderPaint = Paint().apply {
            color = Color.LTGRAY
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        val cols = 4
        val rows = 2
        val cellW = 240f // ~40mm @ 150 DPI
        val cellH = 310f // ~52mm @ 150 DPI
        val gap = 36f
        val totalW = cols * cellW + (cols - 1) * gap
        val totalH = rows * cellH + (rows - 1) * gap
        val startX = (a4W - totalW) * 0.5f
        val startY = (a4H - totalH) * 0.5f

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val x = startX + c * (cellW + gap)
                val y = startY + r * (cellH + gap)
                drawFitBitmap(canvas, photo, x, y, cellW, cellH, paint, borderPaint)
            }
        }
        return out
    }
}
