package com.abuhaiba.scanner.engine

import androidx.camera.core.ImageProxy
import com.abuhaiba.scanner.data.CropQuad
import com.abuhaiba.scanner.data.NormalizedPoint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lightweight, zero-dependency real-time document edge detector and coordinate mapper.
 *
 * Designed to run on CameraX [ImageAnalysis] YUV frames (~160px max dimension) in a few
 * milliseconds without OpenCV, and to accurately map between PreviewView (`FILL_CENTER`)
 * normalized coordinates and full-resolution captured image coordinates.
 */
object DocumentEdgeDetector {

    private const val MAX_ANALYSIS_DIM = 160

    /**
     * Detects the dominant document quadrilateral from a CameraX [ImageProxy] Y-plane.
     *
     * @return a [CropQuad] in normalized coordinates `[0, 1]` relative to the *rotation-corrected*
     *         display orientation, or `null` if no confident document boundary is found.
     */
    fun detectFromImageProxy(image: ImageProxy): CropQuad? {
        return try {
            val plane = image.planes.firstOrNull() ?: return null
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val srcW = image.width
            val srcH = image.height
            if (srcW <= 0 || srcH <= 0) return null

            val rotation = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
            val rotW = if (rotation == 90 || rotation == 270) srcH else srcW
            val rotH = if (rotation == 90 || rotation == 270) srcW else srcH

            val scale = min(1f, MAX_ANALYSIS_DIM.toFloat() / max(rotW, rotH).toFloat())
            val w = max(24, (rotW * scale).roundToInt())
            val h = max(24, (rotH * scale).roundToInt())

            val gray = IntArray(w * h)
            val capacity = buffer.remaining()
            val yBytes = ByteArray(capacity)
            val pos = buffer.position()
            buffer.get(yBytes)
            buffer.position(pos)

            for (dy in 0 until h) {
                val ry = (dy.toFloat() / h) * rotH
                for (dx in 0 until w) {
                    val rx = (dx.toFloat() / w) * rotW
                    val (sx, sy) = when (rotation) {
                        90 -> ry to (srcH - 1f - rx)
                        180 -> (srcW - 1f - rx) to (srcH - 1f - ry)
                        270 -> (srcW - 1f - ry) to rx
                        else -> rx to ry
                    }
                    val ix = sx.roundToInt().coerceIn(0, srcW - 1)
                    val iy = sy.roundToInt().coerceIn(0, srcH - 1)
                    val idx = iy * rowStride + ix * pixelStride
                    gray[dy * w + dx] = if (idx in yBytes.indices) yBytes[idx].toInt() and 0xFF else 0
                }
            }

            detectFromGrayscale(gray, w, h)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Runs a two-stage detector on a small grayscale image:
     * 1. Adaptive brightness/contrast foreground segmentation (excels for bright paper on dark/wood/fabric surfaces).
     * 2. Sobel edge-energy bounding box fallback (helps when page and background have similar brightness).
     */
    internal fun detectFromGrayscale(rawGray: IntArray, w: Int, h: Int): CropQuad? {
        if (w < 20 || h < 20 || rawGray.size < w * h) return null

        // Light 3x3 box blur to suppress text strokes and camera sensor noise
        val gray = boxBlur3x3(rawGray, w, h)

        val lumaQuad = detectByForegroundRegion(gray, w, h)
        if (lumaQuad != null && isValidQuad(lumaQuad)) {
            return lumaQuad
        }

        val edgeQuad = detectByEdgeEnergy(gray, w, h)
        if (edgeQuad != null && isValidQuad(edgeQuad)) {
            return edgeQuad
        }

        return null
    }

    private fun boxBlur3x3(src: IntArray, w: Int, h: Int): IntArray {
        val dst = IntArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - 1)
            val y1 = min(h - 1, y + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - 1)
                val x1 = min(w - 1, x + 1)
                var sum = 0
                var count = 0
                for (yy in y0..y1) {
                    val row = yy * w
                    for (xx in x0..x1) {
                        sum += src[row + xx]
                        count++
                    }
                }
                dst[y * w + x] = sum / count
            }
        }
        return dst
    }

    private fun detectByForegroundRegion(gray: IntArray, w: Int, h: Int): CropQuad? {
        // Estimate background brightness from the outer border ring
        val borderMarginX = max(2, (w * 0.05f).roundToInt())
        val borderMarginY = max(2, (h * 0.05f).roundToInt())
        var bgSum = 0L
        var bgCount = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x < borderMarginX || x >= w - borderMarginX || y < borderMarginY || y >= h - borderMarginY) {
                    bgSum += gray[y * w + x]
                    bgCount++
                }
            }
        }
        if (bgCount == 0) return null
        val bgMean = bgSum.toFloat() / bgCount

        // Estimate center document brightness
        val cx0 = (w * 0.28f).roundToInt()
        val cx1 = (w * 0.72f).roundToInt()
        val cy0 = (h * 0.28f).roundToInt()
        val cy1 = (h * 0.72f).roundToInt()
        var fgSum = 0L
        var fgCount = 0
        for (y in cy0 until cy1) {
            for (x in cx0 until cx1) {
                fgSum += gray[y * w + x]
                fgCount++
            }
        }
        if (fgCount == 0) return null
        val fgMean = fgSum.toFloat() / fgCount

        // Require meaningful contrast between the center region and the outer border
        val contrast = fgMean - bgMean
        if (contrast < 22f) return null

        val threshold = (bgMean + contrast * 0.48f).roundToInt().coerceIn(30, 235)
        val mask = BooleanArray(w * h)
        for (i in mask.indices) {
            mask[i] = gray[i] >= threshold
        }

        // Find largest 4-connected component using iterative BFS
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var bestPixels = IntArray(0)
        var bestSize = 0
        val minArea = (w * h * 0.10f).roundToInt()

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val start = y * w + x
                if (!mask[start] || visited[start]) continue
                var head = 0
                var tail = 0
                queue[tail++] = start
                visited[start] = true
                while (head < tail) {
                    val idx = queue[head++]
                    val px = idx % w
                    val py = idx / w
                    if (px > 0 && mask[idx - 1] && !visited[idx - 1]) {
                        visited[idx - 1] = true
                        queue[tail++] = idx - 1
                    }
                    if (px < w - 1 && mask[idx + 1] && !visited[idx + 1]) {
                        visited[idx + 1] = true
                        queue[tail++] = idx + 1
                    }
                    if (py > 0 && mask[idx - w] && !visited[idx - w]) {
                        visited[idx - w] = true
                        queue[tail++] = idx - w
                    }
                    if (py < h - 1 && mask[idx + w] && !visited[idx + w]) {
                        visited[idx + w] = true
                        queue[tail++] = idx + w
                    }
                }
                if (tail > bestSize && tail >= minArea) {
                    bestSize = tail
                    bestPixels = queue.copyOf(tail)
                }
            }
        }

        if (bestSize < minArea) return null

        // Extract 4 extreme corners from the component boundary
        var tlIdx = bestPixels[0]
        var trIdx = bestPixels[0]
        var brIdx = bestPixels[0]
        var blIdx = bestPixels[0]

        var minSum = Int.MAX_VALUE
        var maxSum = Int.MIN_VALUE
        var minDiff = Int.MAX_VALUE
        var maxDiff = Int.MIN_VALUE

        for (idx in bestPixels) {
            val px = idx % w
            val py = idx / w
            val sum = px + py
            val diff = px - py
            if (sum < minSum) { minSum = sum; tlIdx = idx }
            if (sum > maxSum) { maxSum = sum; brIdx = idx }
            if (diff > maxDiff) { maxDiff = diff; trIdx = idx }
            if (diff < minDiff) { minDiff = diff; blIdx = idx }
        }

        val fw = (w - 1).toFloat()
        val fh = (h - 1).toFloat()
        return CropQuad(
            topLeft = NormalizedPoint((tlIdx % w) / fw, (tlIdx / w) / fh),
            topRight = NormalizedPoint((trIdx % w) / fw, (trIdx / w) / fh),
            bottomRight = NormalizedPoint((brIdx % w) / fw, (brIdx / w) / fh),
            bottomLeft = NormalizedPoint((blIdx % w) / fw, (blIdx / w) / fh)
        )
    }

    private fun detectByEdgeEnergy(gray: IntArray, w: Int, h: Int): CropQuad? {
        val rowEnergy = FloatArray(h)
        val colEnergy = FloatArray(w)

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val gx = -gray[(y - 1) * w + (x - 1)] + gray[(y - 1) * w + (x + 1)] -
                    2 * gray[y * w + (x - 1)] + 2 * gray[y * w + (x + 1)] -
                    gray[(y + 1) * w + (x - 1)] + gray[(y + 1) * w + (x + 1)]
                val gy = -gray[(y - 1) * w + (x - 1)] - 2 * gray[(y - 1) * w + x] - gray[(y - 1) * w + (x + 1)] +
                    gray[(y + 1) * w + (x - 1)] + 2 * gray[(y + 1) * w + x] + gray[(y + 1) * w + (x + 1)]
                val mag = abs(gx) + abs(gy)
                if (mag > 140) {
                    rowEnergy[y] += mag.toFloat()
                    colEnergy[x] += mag.toFloat()
                }
            }
        }

        val maxRow = rowEnergy.maxOrNull() ?: return null
        val maxCol = colEnergy.maxOrNull() ?: return null
        if (maxRow < 1200f || maxCol < 1200f) return null

        val rowThresh = maxRow * 0.42f
        val colThresh = maxCol * 0.42f

        val top = (1 until h / 2).firstOrNull { rowEnergy[it] >= rowThresh } ?: return null
        val bottom = (h - 2 downTo h / 2).firstOrNull { rowEnergy[it] >= rowThresh } ?: return null
        val left = (1 until w / 2).firstOrNull { colEnergy[it] >= colThresh } ?: return null
        val right = (w - 2 downTo w / 2).firstOrNull { colEnergy[it] >= colThresh } ?: return null

        val fw = (w - 1).toFloat()
        val fh = (h - 1).toFloat()
        return CropQuad(
            topLeft = NormalizedPoint(left / fw, top / fh),
            topRight = NormalizedPoint(right / fw, top / fh),
            bottomRight = NormalizedPoint(right / fw, bottom / fh),
            bottomLeft = NormalizedPoint(left / fw, bottom / fh)
        )
    }

    /**
     * Validates that the detected quadrilateral is reasonably large, convex, and non-degenerate.
     */
    fun isValidQuad(quad: CropQuad): Boolean {
        val pts = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        if (pts.any { it.x !in 0f..1f || it.y !in 0f..1f }) return false

        // Reject quads that collapse onto the full sensor edge with no real framing
        val area = polygonArea(pts)
        if (area < 0.14f || area > 0.94f) return false

        // Ensure all 4 sides have reasonable length
        val topW = dist(quad.topLeft, quad.topRight)
        val botW = dist(quad.bottomLeft, quad.bottomRight)
        val leftH = dist(quad.topLeft, quad.bottomLeft)
        val rightH = dist(quad.topRight, quad.bottomRight)
        if (min(min(topW, botW), min(leftH, rightH)) < 0.18f) return false

        // Check convexity via cross products (all same sign for convex quad)
        var pos = 0
        var neg = 0
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (cross > 0.001f) pos++ else if (cross < -0.001f) neg++
        }
        return (pos == 4 || neg == 4)
    }

    private fun polygonArea(pts: List<NormalizedPoint>): Float {
        var sum = 0f
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            sum += (a.x * b.y - b.x * a.y)
        }
        return abs(sum) * 0.5f
    }

    private fun dist(a: NormalizedPoint, b: NormalizedPoint): Float =
        hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()

    /**
     * Smoothly interpolates between [current] and [target] quads to avoid overlay jitter.
     */
    fun smoothQuad(current: CropQuad, target: CropQuad, alpha: Float = 0.28f): CropQuad {
        val a = alpha.coerceIn(0.05f, 1f)
        fun lerp(c: NormalizedPoint, t: NormalizedPoint) = NormalizedPoint(
            x = (c.x + (t.x - c.x) * a).coerceIn(0f, 1f),
            y = (c.y + (t.y - c.y) * a).coerceIn(0f, 1f)
        )
        return CropQuad(
            topLeft = lerp(current.topLeft, target.topLeft),
            topRight = lerp(current.topRight, target.topRight),
            bottomRight = lerp(current.bottomRight, target.bottomRight),
            bottomLeft = lerp(current.bottomLeft, target.bottomLeft)
        )
    }

    /**
     * Maps a normalized [CropQuad] in **PreviewView** space (`FILL_CENTER`) to normalized
     * coordinates in the full captured image space (`[0, 1]`).
     */
    fun mapViewQuadToImageQuad(
        viewQuad: CropQuad,
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float
    ): CropQuad {
        if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
            return viewQuad
        }
        val scale = max(viewWidth / imageWidth, viewHeight / imageHeight)
        val scaledW = imageWidth * scale
        val scaledH = imageHeight * scale
        val offsetX = (scaledW - viewWidth) * 0.5f
        val offsetY = (scaledH - viewHeight) * 0.5f

        fun mapPt(p: NormalizedPoint): NormalizedPoint {
            val vx = p.x * viewWidth
            val vy = p.y * viewHeight
            val ix = ((vx + offsetX) / scaledW).coerceIn(0f, 1f)
            val iy = ((vy + offsetY) / scaledH).coerceIn(0f, 1f)
            return NormalizedPoint(ix, iy)
        }

        return CropQuad(
            topLeft = mapPt(viewQuad.topLeft),
            topRight = mapPt(viewQuad.topRight),
            bottomRight = mapPt(viewQuad.bottomRight),
            bottomLeft = mapPt(viewQuad.bottomLeft)
        )
    }

    /**
     * Maps a normalized [CropQuad] in **image** space (`[0, 1]`) to normalized coordinates
     * in **PreviewView** space (`FILL_CENTER`).
     */
    fun mapImageQuadToViewQuad(
        imageQuad: CropQuad,
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float
    ): CropQuad {
        if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) {
            return imageQuad
        }
        val scale = max(viewWidth / imageWidth, viewHeight / imageHeight)
        val scaledW = imageWidth * scale
        val scaledH = imageHeight * scale
        val offsetX = (scaledW - viewWidth) * 0.5f
        val offsetY = (scaledH - viewHeight) * 0.5f

        fun mapPt(p: NormalizedPoint): NormalizedPoint {
            val vx = p.x * scaledW - offsetX
            val vy = p.y * scaledH - offsetY
            return NormalizedPoint(
                x = (vx / viewWidth).coerceIn(0.02f, 0.98f),
                y = (vy / viewHeight).coerceIn(0.02f, 0.98f)
            )
        }

        return CropQuad(
            topLeft = mapPt(imageQuad.topLeft),
            topRight = mapPt(imageQuad.topRight),
            bottomRight = mapPt(imageQuad.bottomRight),
            bottomLeft = mapPt(imageQuad.bottomLeft)
        )
    }
}
