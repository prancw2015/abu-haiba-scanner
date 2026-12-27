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

    fun flipBitmap(source: Bitmap, horizontal: Boolean, vertical: Boolean): Bitmap {
        if (!horizontal && !vertical) return source
        val m = Matrix().apply {
            postScale(if (horizontal) -1f else 1f, if (vertical) -1f else 1f)
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    }

    fun renderPage(
        source: Bitmap,
        cropQuad: CropQuad,
        filter: FilterType,
        brightness: Float,
        contrast: Float,
        rotationDegrees: Int,
        saturation: Float = 1f,
        sharpness: Float = 0f,
        flipHorizontal: Boolean = false,
        flipVertical: Boolean = false
    ): Bitmap {
        val cropped = if (cropQuad.isFullImage()) source else perspectiveCrop(source, cropQuad)
        val rotated = if (rotationDegrees % 360 != 0) {
            rotateBitmap(cropped, rotationDegrees).also { if (it !== cropped && cropped !== source) cropped.recycle() }
        } else cropped
        val flipped = if (flipHorizontal || flipVertical) {
            flipBitmap(rotated, flipHorizontal, flipVertical).also {
                if (it !== rotated && rotated !== source) rotated.recycle()
            }
        } else rotated

        val filtered = applyFilter(flipped, filter, brightness, contrast, saturation)
        if (flipped !== source && flipped !== filtered) flipped.recycle()

        val effectiveSharp = sharpness.coerceIn(0f, 1f).let {
            if (filter == FilterType.SHARP_TEXT) max(it, 0.55f) else it
        }
        return if (effectiveSharp > 0.02f) {
            val sharpened = applyUnsharpMask(filtered, effectiveSharp)
            if (sharpened !== filtered) filtered.recycle()
            sharpened
        } else {
            filtered
        }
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
        contrast: Float = 1f,
        saturation: Float = 1f
    ): Bitmap {
        // Pixel-domain advanced filters (true shadow removal & adaptive local threshold)
        val base = when (filter) {
            FilterType.MAGIC_COLOR -> applyIlluminationNormalize(source, colorBoost = 1.24f, whiteClip = 0.88f)
            FilterType.BW -> applyAdaptiveThreshold(source, offset = 12, windowDiv = 16)
            FilterType.BW_STRONG -> applyAdaptiveThreshold(source, offset = 22, windowDiv = 14)
            FilterType.ECO_PRINT -> applyIlluminationNormalize(source, colorBoost = 0.65f, whiteClip = 0.80f)
            else -> source
        }

        val out = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        val cm = ColorMatrix()
        when (filter) {
            FilterType.ORIGINAL,
            FilterType.MAGIC_COLOR,
            FilterType.BW,
            FilterType.BW_STRONG,
            FilterType.ECO_PRINT -> { /* already handled */ }

            FilterType.GRAYSCALE -> {
                cm.setSaturation(0f)
                val c = 1.22f
                val t = (-0.5f * c + 0.5f) * 255f + 12f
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
                val b = 34f
                cm.set(
                    floatArrayOf(
                        1.08f, 0f, 0f, 0f, b,
                        0f, 1.08f, 0f, 0f, b,
                        0f, 0f, 1.08f, 0f, b,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
            FilterType.SHARP_TEXT -> {
                val c = 1.32f
                val t = (-0.5f * c + 0.5f) * 255f + 14f
                cm.set(
                    floatArrayOf(
                        c, 0f, 0f, 0f, t,
                        0f, c, 0f, 0f, t,
                        0f, 0f, c, 0f, t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
            FilterType.WARM_TONE -> {
                cm.set(
                    floatArrayOf(
                        1.06f, 0f, 0f, 0f, 12f,
                        0f, 1.02f, 0f, 0f, 6f,
                        0f, 0f, 0.90f, 0f, -6f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
            FilterType.BLUE_INK -> {
                cm.setSaturation(0f)
                val c = 1.55f
                val t = (-0.5f * c + 0.5f) * 255f + 18f
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            c * 0.45f, 0f, 0f, 0f, t + 10f,
                            0f, c * 0.68f, 0f, 0f, t + 16f,
                            0f, 0f, c * 1.15f, 0f, t + 32f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
        }

        // Apply manual saturation
        val clampedSat = saturation.coerceIn(0f, 2.0f)
        if (clampedSat != 1f && filter != FilterType.BW && filter != FilterType.BW_STRONG && filter != FilterType.GRAYSCALE) {
            val satCm = ColorMatrix().apply { setSaturation(clampedSat) }
            cm.postConcat(satCm)
        }

        // Apply manual brightness & contrast adjustments on top
        val clampedC = contrast.coerceIn(0.5f, 2.0f)
        val clampedB = brightness.coerceIn(-100f, 100f)
        if (clampedC != 1f || clampedB != 0f) {
            val t = (-0.5f * clampedC + 0.5f) * 255f + clampedB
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
        canvas.drawBitmap(base, 0f, 0f, paint)
        if (base !== source) base.recycle()
        return out
    }

    /**
     * Local **Illumination Normalization** (Magic Color Pro):
     * Estimates uneven paper lighting / shadows via downscaled box blur and divides it out,
     * turning gray/shadowed paper pure white `#FFFFFF` while keeping ink and stamps vivid.
     */
    private fun applyIlluminationNormalize(
        source: Bitmap,
        colorBoost: Float = 1.24f,
        whiteClip: Float = 0.88f
    ): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 16 || h < 16) return source

        // Estimate background illumination map at small scale
        val bgW = (w / 10).coerceIn(24, 128)
        val bgH = (h / 10).coerceIn(24, 128)
        val small = Bitmap.createScaledBitmap(source, bgW, bgH, true)
        val bgPixels = IntArray(bgW * bgH)
        small.getPixels(bgPixels, 0, bgW, 0, 0, bgW, bgH)
        small.recycle()

        // 2-pass separable box blur over small map to smooth out text strokes
        val lum = IntArray(bgW * bgH)
        for (i in bgPixels.indices) {
            val p = bgPixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            lum[i] = max(r, max(g, b))
        }
        val blur = boxBlurGray(lum, bgW, bgH, radius = max(3, min(bgW, bgH) / 14))
        for (i in bgPixels.indices) {
            val v = blur[i].coerceIn(60, 255)
            bgPixels[i] = Color.rgb(v, v, v)
        }
        val bgSmall = Bitmap.createBitmap(bgPixels, bgW, bgH, Bitmap.Config.ARGB_8888)
        val bgFull = Bitmap.createScaledBitmap(bgSmall, w, h, true)
        bgSmall.recycle()

        val srcPx = IntArray(w * h)
        val bgPx = IntArray(w * h)
        val outPx = IntArray(w * h)
        source.getPixels(srcPx, 0, w, 0, 0, w, h)
        bgFull.getPixels(bgPx, 0, w, 0, 0, w, h)
        bgFull.recycle()

        val invClip = 1f / whiteClip.coerceIn(0.65f, 0.98f)
        for (i in srcPx.indices) {
            val sp = srcPx[i]
            val sr = (sp shr 16) and 0xFF
            val sg = (sp shr 8) and 0xFF
            val sb = sp and 0xFF
            val bg = ((bgPx[i] shr 16) and 0xFF).coerceAtLeast(64)

            val scale = (255f / bg) * invClip
            var nr = sr * scale
            var ng = sg * scale
            var nb = sb * scale

            // Soft S-curve & saturation boost for vivid ink/stamps on clean white paper
            val gray = 0.299f * nr + 0.587f * ng + 0.114f * nb
            nr = gray + (nr - gray) * colorBoost
            ng = gray + (ng - gray) * colorBoost
            nb = gray + (nb - gray) * colorBoost

            if (gray > 215f) {
                val lift = (gray - 215f) / 40f
                nr += (255f - nr) * lift
                ng += (255f - ng) * lift
                nb += (255f - nb) * lift
            }

            outPx[i] = Color.rgb(
                nr.roundToInt().coerceIn(0, 255),
                ng.roundToInt().coerceIn(0, 255),
                nb.roundToInt().coerceIn(0, 255)
            )
        }

        return Bitmap.createBitmap(outPx, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Shadow-safe **Adaptive Local Threshold** using an integral image.
     */
    private fun applyAdaptiveThreshold(source: Bitmap, offset: Int = 12, windowDiv: Int = 16): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 16 || h < 16) return source

        val srcPx = IntArray(w * h)
        source.getPixels(srcPx, 0, w, 0, 0, w, h)

        val iw = w + 1
        val integral = LongArray(iw * (h + 1))
        val gray = IntArray(w * h)

        for (y in 0 until h) {
            var rowSum = 0L
            val yOff = y * w
            val iRow = (y + 1) * iw
            val prevRow = y * iw
            for (x in 0 until w) {
                val p = srcPx[yOff + x]
                val g = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
                gray[yOff + x] = g
                rowSum += g
                integral[iRow + x + 1] = integral[prevRow + x + 1] + rowSum
            }
        }

        val halfWin = (min(w, h) / windowDiv).coerceIn(10, 44)
        val outPx = IntArray(w * h)

        for (y in 0 until h) {
            val y0 = max(0, y - halfWin)
            val y1 = min(h - 1, y + halfWin)
            val r0 = y0 * iw
            val r1 = (y1 + 1) * iw
            val rowOff = y * w
            for (x in 0 until w) {
                val x0 = max(0, x - halfWin)
                val x1 = min(w - 1, x + halfWin)
                val count = ((x1 - x0 + 1) * (y1 - y0 + 1)).toLong()
                val sum = integral[r1 + x1 + 1] - integral[r0 + x1 + 1] - integral[r1 + x0] + integral[r0 + x0]
                val mean = (sum / count).toInt()
                val v = if (gray[rowOff + x] < mean - offset) 18 else 255
                outPx[rowOff + x] = Color.rgb(v, v, v)
            }
        }

        return Bitmap.createBitmap(outPx, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Fast separable unsharp mask for crisp text sharpness.
     */
    private fun applyUnsharpMask(source: Bitmap, amount: Float): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 8 || h < 8) return source

        val smallW = (w / 2).coerceAtLeast(4)
        val smallH = (h / 2).coerceAtLeast(4)
        val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val blurred = Bitmap.createScaledBitmap(small, w, h, true)
        small.recycle()

        val srcPx = IntArray(w * h)
        val blurPx = IntArray(w * h)
        val outPx = IntArray(w * h)
        source.getPixels(srcPx, 0, w, 0, 0, w, h)
        blurred.getPixels(blurPx, 0, w, 0, 0, w, h)
        blurred.recycle()

        val gain = amount.coerceIn(0f, 1f) * 1.45f
        for (i in srcPx.indices) {
            val sp = srcPx[i]
            val bp = blurPx[i]
            val sr = (sp shr 16) and 0xFF
            val sg = (sp shr 8) and 0xFF
            val sb = sp and 0xFF
            val br = (bp shr 16) and 0xFF
            val bg = (bp shr 8) and 0xFF
            val bb = bp and 0xFF
            val nr = (sr + (sr - br) * gain).roundToInt().coerceIn(0, 255)
            val ng = (sg + (sg - bg) * gain).roundToInt().coerceIn(0, 255)
            val nb = (sb + (sb - bb) * gain).roundToInt().coerceIn(0, 255)
            outPx[i] = Color.rgb(nr, ng, nb)
        }
        return Bitmap.createBitmap(outPx, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun boxBlurGray(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val tmp = IntArray(w * h)
        val dst = IntArray(w * h)
        // Horizontal pass
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sum = 0
                var count = 0
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                for (ix in x0..x1) {
                    sum += src[row + ix]
                    count++
                }
                tmp[row + x] = sum / count
            }
        }
        // Vertical pass
        for (y in 0 until h) {
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            for (x in 0 until w) {
                var sum = 0
                var count = 0
                for (iy in y0..y1) {
                    sum += tmp[iy * w + x]
                    count++
                }
                dst[y * w + x] = sum / count
            }
        }
        return dst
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
