package com.abuhaiba.scanner.engine

import androidx.camera.core.ImageProxy
import com.abuhaiba.scanner.data.CropQuad
import com.abuhaiba.scanner.data.NormalizedPoint
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Production-grade, zero-dependency real-time document edge detector and coordinate mapper.
 *
 * Uses **YUV color + luminance** (chroma stays neutral even in shadows on white/light paper),
 * **3x3 morphological opening** (severs thin bridges like cables or cloth specks),
 * **largest connected component** filtering, **trimmed straight-line fitting & intersection**
 * for all 4 sides, and **strict interior-angle convexity validation** (55°–125° per corner)
 * so it never produces distorted diagonal triangles or screen-border false positives.
 */
object DocumentEdgeDetector {

    private const val MAX_ANALYSIS_DIM = 144

    fun detectFromImageProxy(image: ImageProxy): CropQuad? {
        return try {
            val planes = image.planes
            if (planes.isEmpty()) return null
            val yPlane = planes[0]
            val uPlane = planes.getOrNull(1)
            val vPlane = planes.getOrNull(2)

            val srcW = image.width
            val srcH = image.height
            if (srcW <= 0 || srcH <= 0) return null

            val rotation = ((image.imageInfo.rotationDegrees % 360) + 360) % 360
            val rotW = if (rotation == 90 || rotation == 270) srcH else srcW
            val rotH = if (rotation == 90 || rotation == 270) srcW else srcH

            val scale = min(1f, MAX_ANALYSIS_DIM.toFloat() / max(rotW, rotH).toFloat())
            val w = max(32, (rotW * scale).roundToInt())
            val h = max(32, (rotH * scale).roundToInt())

            val yBytes = ByteArray(yPlane.buffer.remaining()).also {
                val p = yPlane.buffer.position()
                yPlane.buffer.get(it)
                yPlane.buffer.position(p)
            }
            val uBytes = uPlane?.let { pl ->
                ByteArray(pl.buffer.remaining()).also {
                    val p = pl.buffer.position()
                    pl.buffer.get(it)
                    pl.buffer.position(p)
                }
            }
            val vBytes = vPlane?.let { pl ->
                ByteArray(pl.buffer.remaining()).also {
                    val p = pl.buffer.position()
                    pl.buffer.get(it)
                    pl.buffer.position(p)
                }
            }

            val yRowStride = yPlane.rowStride
            val yPixStride = yPlane.pixelStride
            val uRowStride = uPlane?.rowStride ?: 0
            val uPixStride = uPlane?.pixelStride ?: 0
            val vRowStride = vPlane?.rowStride ?: 0
            val vPixStride = vPlane?.pixelStride ?: 0

            val luma = FloatArray(w * h)
            val uArr = FloatArray(w * h)
            val vArr = FloatArray(w * h)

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
                    val outIdx = dy * w + dx

                    val yIdx = iy * yRowStride + ix * yPixStride
                    luma[outIdx] = if (yIdx in yBytes.indices) (yBytes[yIdx].toInt() and 0xFF).toFloat() else 128f

                    if (uBytes != null && vBytes != null) {
                        val cx = ix / 2
                        val cy = iy / 2
                        val uIdx = cy * uRowStride + cx * uPixStride
                        val vIdx = cy * vRowStride + cx * vPixStride
                        uArr[outIdx] = if (uIdx in uBytes.indices) (uBytes[uIdx].toInt() and 0xFF).toFloat() else 128f
                        vArr[outIdx] = if (vIdx in vBytes.indices) (vBytes[vIdx].toInt() and 0xFF).toFloat() else 128f
                    } else {
                        uArr[outIdx] = 128f
                        vArr[outIdx] = 128f
                    }
                }
            }

            detectFromYuv(luma, uArr, vArr, w, h)
        } catch (_: Exception) {
            null
        }
    }

    internal fun detectFromYuv(
        rawY: FloatArray,
        rawU: FloatArray,
        rawV: FloatArray,
        w: Int,
        h: Int
    ): CropQuad? {
        if (w < 24 || h < 24) return null

        val y = boxBlur3x3(rawY, w, h)
        val u = boxBlur3x3(rawU, w, h)
        val v = boxBlur3x3(rawV, w, h)

        // Stage 1: Sample center (likely document) vs outer border ring (likely background)
        val centerU = sampleMean(u, w, h, 0.34f, 0.66f, 0.34f, 0.66f)
        val centerV = sampleMean(v, w, h, 0.34f, 0.66f, 0.34f, 0.66f)
        val centerY = sampleMean(y, w, h, 0.34f, 0.66f, 0.34f, 0.66f)
        val centerChroma = hypot((centerU - 128f).toDouble(), (centerV - 128f).toDouble()).toFloat()

        // Try multiple adaptive color-distance masks (handles shadows on white/light paper over colored/patterned backgrounds!)
        val mask = buildPaperMask(y, u, v, w, h, centerY, centerU, centerV, centerChroma)
        if (mask != null) {
            // Morphological open: erode then dilate to sever thin bridges (cables, bright cloth edges)
            val opened = dilate3x3(erode3x3(mask, w, h), w, h)
            // Keep largest interior-ish connected component
            val comp = largestComponentMask(opened, w, h)
            if (comp != null) {
                val quad = fitQuadFromComponentMask(comp, w, h)
                if (quad != null && isValidDocumentQuad(quad)) {
                    return quad
                }
            }
        }

        // Stage 2: Strong Sobel edge-line fallback (when paper & background have very similar color)
        val edgeQuad = detectByStrongEdges(y, w, h)
        if (edgeQuad != null && isValidDocumentQuad(edgeQuad)) {
            return edgeQuad
        }

        return null
    }

    private fun buildPaperMask(
        y: FloatArray,
        u: FloatArray,
        v: FloatArray,
        w: Int,
        h: Int,
        centerY: Float,
        centerU: Float,
        centerV: Float,
        centerChroma: Float
    ): BooleanArray? {
        // Compute color distance from the center paper color (weighting chroma heavily so shadows don't break the page!)
        val n = w * h
        val dist = FloatArray(n)
        for (i in 0 until n) {
            val du = u[i] - centerU
            val dv = v[i] - centerV
            val dy = y[i] - centerY
            // Chroma distance is shadow-invariant; luminance gets smaller weight so shaded paper stays inside the mask
            val chromaDist = sqrt(du * du + dv * dv)
            val lumaDist = abs(dy)
            dist[i] = chromaDist * 3.2f + lumaDist * 0.45f
        }

        // Sample average distance on the outer 6% ring (background) vs center
        var borderSum = 0f
        var borderCnt = 0
        var centerSum = 0f
        var centerCnt = 0
        val mx = max(2, (w * 0.06f).roundToInt())
        val my = max(2, (h * 0.06f).roundToInt())
        for (py in 0 until h) {
            for (px in 0 until w) {
                val d = dist[py * w + px]
                if (px < mx || px >= w - mx || py < my || py >= h - my) {
                    borderSum += d
                    borderCnt++
                } else if (px in (w * 0.34f).roundToInt()..(w * 0.66f).roundToInt() &&
                    py in (h * 0.34f).roundToInt()..(h * 0.66f).roundToInt()
                ) {
                    centerSum += d
                    centerCnt++
                }
            }
        }
        if (borderCnt == 0 || centerCnt == 0) return null
        val borderMean = borderSum / borderCnt
        val centerMean = centerSum / centerCnt

        // Require clear color/brightness separation between center page and outer background
        if (borderMean - centerMean < 14f) return null

        val thresh = (centerMean + (borderMean - centerMean) * 0.50f).coerceIn(18f, 95f)
        val isNeutralCenter = centerChroma < 24f

        val mask = BooleanArray(n)
        for (i in 0 until n) {
            val pxChroma = hypot((u[i] - 128f).toDouble(), (v[i] - 128f).toDouble()).toFloat()
            val matchesColor = dist[i] <= thresh
            // Extra safeguard: if the center looks like neutral paper, reject strongly colored background pixels
            val chromaOk = !isNeutralCenter || pxChroma <= (centerChroma + 18f)
            // Keep pixel if it matches the paper's color & isn't pitch-black noise
            mask[i] = matchesColor && chromaOk && y[i] >= 35f
        }
        return mask
    }

    /**
     * Fits 4 straight lines (Top, Right, Bottom, Left) to the component's outer boundary points
     * and intersects them to produce crisp, stable quadrilateral corners.
     */
    private fun fitQuadFromComponentMask(mask: BooleanArray, w: Int, h: Int): CropQuad? {
        // Compute centroid
        var sumX = 0L
        var sumY = 0L
        var cnt = 0
        for (py in 0 until h) {
            val row = py * w
            for (px in 0 until w) {
                if (mask[row + px]) {
                    sumX += px
                    sumY += py
                    cnt++
                }
            }
        }
        if (cnt < (w * h * 0.10f).roundToInt()) return null
        val cx = sumX.toFloat() / cnt
        val cy = sumY.toFloat() / cnt

        // Raycast OUTWARD from inside the paper (centroid row/column) so background objects
        // separated by dark gaps (like speakers, monitors, or walls behind a bag) are NEVER hit!
        val cxi = cx.roundToInt().coerceIn(2, w - 3)
        val cyi = cy.roundToInt().coerceIn(2, h - 3)

        val topPts = ArrayList<Pair<Float, Float>>(w)
        val botPts = ArrayList<Pair<Float, Float>>(w)
        val leftPts = ArrayList<Pair<Float, Float>>(h)
        val rightPts = ArrayList<Pair<Float, Float>>(h)

        fun raycastOutward(startX: Int, startY: Int, dx: Int, dy: Int): Pair<Int, Int>? {
            var x = startX
            var y = startY
            // If start pixel itself is slightly outside (e.g. dark ink/fold), step up to 4px to enter mask
            var entered = false
            var lastInsideX = x
            var lastInsideY = y
            var outRun = 0
            while (x in 1 until w - 1 && y in 1 until h - 1) {
                if (mask[y * w + x]) {
                    entered = true
                    lastInsideX = x
                    lastInsideY = y
                    outRun = 0
                } else if (entered) {
                    outRun++
                    // Stop cleanly once we leave the paper for 2 consecutive pixels
                    if (outRun >= 2) {
                        return lastInsideX to lastInsideY
                    }
                } else if (kotlin.math.abs(x - startX) + kotlin.math.abs(y - startY) > 6) {
                    return null
                }
                x += dx
                y += dy
            }
            return if (entered) lastInsideX to lastInsideY else null
        }

        // Scan vertical rays across the inner 80% of the paper width
        for (px in 3 until w - 3) {
            if (!mask[cyi * w + px]) continue
            raycastOutward(px, cyi, 0, -1)?.let { (_, ty) ->
                if (ty < cyi - h * 0.08f) topPts.add(px.toFloat() to ty.toFloat())
            }
            raycastOutward(px, cyi, 0, 1)?.let { (_, by) ->
                if (by > cyi + h * 0.08f) botPts.add(px.toFloat() to by.toFloat())
            }
        }
        // Scan horizontal rays across the inner 80% of the paper height
        for (py in 3 until h - 3) {
            if (!mask[py * w + cxi]) continue
            raycastOutward(cxi, py, -1, 0)?.let { (lx, _) ->
                if (lx < cxi - w * 0.08f) leftPts.add(lx.toFloat() to py.toFloat())
            }
            raycastOutward(cxi, py, 1, 0)?.let { (rx, _) ->
                if (rx > cxi + w * 0.08f) rightPts.add(rx.toFloat() to py.toFloat())
            }
        }

        if (topPts.size < w * 0.20f || botPts.size < w * 0.20f ||
            leftPts.size < h * 0.20f || rightPts.size < h * 0.20f
        ) {
            return null
        }

        // Fit robust trimmed linear models:
        // Top & Bottom: y = m*x + b
        // Left & Right: x = m*y + b
        val topLine = fitRobustLineYX(topPts) ?: return null
        val botLine = fitRobustLineYX(botPts) ?: return null
        val leftLine = fitRobustLineXY(leftPts) ?: return null
        val rightLine = fitRobustLineXY(rightPts) ?: return null

        val tl = intersectYXwithXY(topLine, leftLine) ?: return null
        val tr = intersectYXwithXY(topLine, rightLine) ?: return null
        val br = intersectYXwithXY(botLine, rightLine) ?: return null
        val bl = intersectYXwithXY(botLine, leftLine) ?: return null

        val fw = (w - 1).toFloat()
        val fh = (h - 1).toFloat()
        return CropQuad(
            topLeft = NormalizedPoint((tl.first / fw).coerceIn(0f, 1f), (tl.second / fh).coerceIn(0f, 1f)),
            topRight = NormalizedPoint((tr.first / fw).coerceIn(0f, 1f), (tr.second / fh).coerceIn(0f, 1f)),
            bottomRight = NormalizedPoint((br.first / fw).coerceIn(0f, 1f), (br.second / fh).coerceIn(0f, 1f)),
            bottomLeft = NormalizedPoint((bl.first / fw).coerceIn(0f, 1f), (bl.second / fh).coerceIn(0f, 1f))
        )
    }

    /** Fits `y = m * x + b` with two-pass outlier trimming (robust against fingers, cables, shadows). */
    private fun fitRobustLineYX(pts: List<Pair<Float, Float>>): Pair<Float, Float>? {
        val initial = ordinaryLeastSquares(pts) ?: return null
        val residuals = pts.map { (x, y) -> abs(y - (initial.first * x + initial.second)) }.sorted()
        val med = residuals[residuals.size / 2]
        val cut = max(2.5f, med * 2.2f)
        val inliers = pts.filter { (x, y) -> abs(y - (initial.first * x + initial.second)) <= cut }
        return if (inliers.size >= 8) ordinaryLeastSquares(inliers) else initial
    }

    /** Fits `x = m * y + b` with two-pass outlier trimming. */
    private fun fitRobustLineXY(pts: List<Pair<Float, Float>>): Pair<Float, Float>? {
        val swapped = pts.map { (x, y) -> y to x }
        return fitRobustLineYX(swapped)
    }

    private fun ordinaryLeastSquares(pts: List<Pair<Float, Float>>): Pair<Float, Float>? {
        if (pts.size < 4) return null
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var sxy = 0.0
        val n = pts.size.toDouble()
        for ((x, y) in pts) {
            sx += x
            sy += y
            sxx += x * x
            sxy += x * y
        }
        val denom = n * sxx - sx * sx
        if (abs(denom) < 1e-4) return null
        val m = (n * sxy - sx * sy) / denom
        val b = (sy - m * sx) / n
        // Reject wildly steep lines (> ~45 deg tilt for horizontal/vertical sides)
        if (abs(m) > 0.75) return null
        return m.toFloat() to b.toFloat()
    }

    /** Intersects `y = mt*x + bt` with `x = ml*y + bl`. */
    private fun intersectYXwithXY(yx: Pair<Float, Float>, xy: Pair<Float, Float>): Pair<Float, Float>? {
        val (mt, bt) = yx
        val (ml, bl) = xy
        val denom = 1f - mt * ml
        if (abs(denom) < 1e-3f) return null
        val y = (mt * bl + bt) / denom
        val x = ml * y + bl
        return x to y
    }

    private fun detectByStrongEdges(gray: FloatArray, w: Int, h: Int): CropQuad? {
        val rowEnergy = FloatArray(h)
        val colEnergy = FloatArray(w)

        for (y in 2 until h - 2) {
            for (x in 2 until w - 2) {
                val gx = -gray[(y - 1) * w + (x - 1)] + gray[(y - 1) * w + (x + 1)] -
                    2 * gray[y * w + (x - 1)] + 2 * gray[y * w + (x + 1)] -
                    gray[(y + 1) * w + (x - 1)] + gray[(y + 1) * w + (x + 1)]
                val gy = -gray[(y - 1) * w + (x - 1)] - 2 * gray[(y - 1) * w + x] - gray[(y - 1) * w + (x + 1)] +
                    gray[(y + 1) * w + (x - 1)] + 2 * gray[(y + 1) * w + x] + gray[(y + 1) * w + (x + 1)]
                val mag = abs(gx) + abs(gy)
                if (mag > 120f) {
                    rowEnergy[y] += mag
                    colEnergy[x] += mag
                }
            }
        }

        val maxRow = rowEnergy.maxOrNull() ?: return null
        val maxCol = colEnergy.maxOrNull() ?: return null
        if (maxRow < 1800f || maxCol < 1800f) return null

        val top = (2 until h / 2).maxByOrNull { rowEnergy[it] } ?: return null
        val bottom = (h / 2 until h - 2).maxByOrNull { rowEnergy[it] } ?: return null
        val left = (2 until w / 2).maxByOrNull { colEnergy[it] } ?: return null
        val right = (w / 2 until w - 2).maxByOrNull { colEnergy[it] } ?: return null

        if (rowEnergy[top] < maxRow * 0.45f || rowEnergy[bottom] < maxRow * 0.45f ||
            colEnergy[left] < maxCol * 0.45f || colEnergy[right] < maxCol * 0.45f
        ) {
            return null
        }

        val fw = (w - 1).toFloat()
        val fh = (h - 1).toFloat()
        return CropQuad(
            topLeft = NormalizedPoint(left / fw, top / fh),
            topRight = NormalizedPoint(right / fw, top / fh),
            bottomRight = NormalizedPoint(right / fw, bottom / fh),
            bottomLeft = NormalizedPoint(left / fw, bottom / fh)
        )
    }

    private fun largestComponentMask(mask: BooleanArray, w: Int, h: Int): BooleanArray? {
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var bestPixels: IntArray? = null
        var bestSize = 0
        val minArea = (w * h * 0.12f).roundToInt()

        for (py in 1 until h - 1) {
            for (px in 1 until w - 1) {
                val start = py * w + px
                if (!mask[start] || visited[start]) continue
                var head = 0
                var tail = 0
                queue[tail++] = start
                visited[start] = true
                var touchesCenter = false
                while (head < tail) {
                    val idx = queue[head++]
                    val x = idx % w
                    val y = idx / w
                    if (x in (w * 0.35f).roundToInt()..(w * 0.65f).roundToInt() &&
                        y in (h * 0.35f).roundToInt()..(h * 0.65f).roundToInt()
                    ) {
                        touchesCenter = true
                    }
                    if (x > 0 && mask[idx - 1] && !visited[idx - 1]) {
                        visited[idx - 1] = true; queue[tail++] = idx - 1
                    }
                    if (x < w - 1 && mask[idx + 1] && !visited[idx + 1]) {
                        visited[idx + 1] = true; queue[tail++] = idx + 1
                    }
                    if (y > 0 && mask[idx - w] && !visited[idx - w]) {
                        visited[idx - w] = true; queue[tail++] = idx - w
                    }
                    if (y < h - 1 && mask[idx + w] && !visited[idx + w]) {
                        visited[idx + w] = true; queue[tail++] = idx + w
                    }
                }
                if (touchesCenter && tail > bestSize && tail >= minArea) {
                    bestSize = tail
                    bestPixels = queue.copyOf(tail)
                }
            }
        }
        val pixels = bestPixels ?: return null
        val out = BooleanArray(w * h)
        for (idx in pixels) out[idx] = true
        return out
    }

    private fun erode3x3(src: BooleanArray, w: Int, h: Int): BooleanArray {
        val dst = BooleanArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                var ok = true
                outer@ for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (!src[(y + dy) * w + (x + dx)]) {
                            ok = false
                            break@outer
                        }
                    }
                }
                dst[y * w + x] = ok
            }
        }
        return dst
    }

    private fun dilate3x3(src: BooleanArray, w: Int, h: Int): BooleanArray {
        val dst = BooleanArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                var any = false
                outer@ for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (src[(y + dy) * w + (x + dx)]) {
                            any = true
                            break@outer
                        }
                    }
                }
                dst[y * w + x] = any
            }
        }
        return dst
    }

    private fun boxBlur3x3(src: FloatArray, w: Int, h: Int): FloatArray {
        val dst = FloatArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - 1)
            val y1 = min(h - 1, y + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - 1)
                val x1 = min(w - 1, x + 1)
                var sum = 0f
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

    private fun sampleMean(arr: FloatArray, w: Int, h: Int, x0f: Float, x1f: Float, y0f: Float, y1f: Float): Float {
        val x0 = (w * x0f).roundToInt().coerceIn(0, w - 1)
        val x1 = (w * x1f).roundToInt().coerceIn(0, w - 1)
        val y0 = (h * y0f).roundToInt().coerceIn(0, h - 1)
        val y1 = (h * y1f).roundToInt().coerceIn(0, h - 1)
        var sum = 0f
        var cnt = 0
        for (y in y0..y1) {
            for (x in x0..x1) {
                sum += arr[y * w + x]
                cnt++
            }
        }
        return if (cnt > 0) sum / cnt else 0f
    }

    /**
     * Strict validation: rejects degenerate slivers, crazy diagonal triangles,
     * and quads that collapse onto the full screen border.
     */
    fun isValidDocumentQuad(quad: CropQuad): Boolean {
        val pts = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        if (pts.any { it.x !in 0f..1f || it.y !in 0f..1f }) return false

        val area = polygonArea(pts)
        if (area < 0.14f || area > 0.88f) return false

        // Reject if 3 or more corners are hugging the screen edge
        val borderHits = pts.count { it.x <= 0.02f || it.x >= 0.98f || it.y <= 0.02f || it.y >= 0.98f }
        if (borderHits >= 3) return false

        val topW = dist(quad.topLeft, quad.topRight)
        val botW = dist(quad.bottomLeft, quad.bottomRight)
        val leftH = dist(quad.topLeft, quad.bottomLeft)
        val rightH = dist(quad.topRight, quad.bottomRight)
        if (min(min(topW, botW), min(leftH, rightH)) < 0.18f) return false

        // Opposite side lengths must be reasonably balanced (perspective projection)
        if (min(topW, botW) / max(topW, botW) < 0.48f) return false
        if (min(leftH, rightH) / max(leftH, rightH) < 0.48f) return false

        // Strict convexity + interior angle check (55°..125° per corner!)
        var pos = 0
        var neg = 0
        for (i in 0 until 4) {
            val prev = pts[(i + 3) % 4]
            val curr = pts[i]
            val next = pts[(i + 1) % 4]

            val v1x = prev.x - curr.x
            val v1y = prev.y - curr.y
            val v2x = next.x - curr.x
            val v2y = next.y - curr.y

            val cross = v1x * v2y - v1y * v2x
            if (cross > 0.001f) pos++ else if (cross < -0.001f) neg++

            val len1 = hypot(v1x.toDouble(), v1y.toDouble())
            val len2 = hypot(v2x.toDouble(), v2y.toDouble())
            if (len1 < 1e-4 || len2 < 1e-4) return false
            val cosAngle = ((v1x * v2x + v1y * v2y) / (len1 * len2)).coerceIn(-1.0, 1.0)
            val angleDeg = Math.toDegrees(acos(cosAngle))
            if (angleDeg < 55.0 || angleDeg > 125.0) return false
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

    fun smoothQuad(current: CropQuad, target: CropQuad, alpha: Float = 0.25f): CropQuad {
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
     * Maps a normalized [CropQuad] in **PreviewView** space (`FIT_CENTER`) to normalized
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
        val scale = min(viewWidth / imageWidth, viewHeight / imageHeight)
        val scaledW = imageWidth * scale
        val scaledH = imageHeight * scale
        val padX = (viewWidth - scaledW) * 0.5f
        val padY = (viewHeight - scaledH) * 0.5f

        fun mapPt(p: NormalizedPoint): NormalizedPoint {
            val vx = p.x * viewWidth
            val vy = p.y * viewHeight
            val ix = ((vx - padX) / scaledW).coerceIn(0f, 1f)
            val iy = ((vy - padY) / scaledH).coerceIn(0f, 1f)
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
     * in **PreviewView** space (`FIT_CENTER`).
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
        val scale = min(viewWidth / imageWidth, viewHeight / imageHeight)
        val scaledW = imageWidth * scale
        val scaledH = imageHeight * scale
        val padX = (viewWidth - scaledW) * 0.5f
        val padY = (viewHeight - scaledH) * 0.5f

        fun mapPt(p: NormalizedPoint): NormalizedPoint {
            val vx = padX + p.x * scaledW
            val vy = padY + p.y * scaledH
            return NormalizedPoint(
                x = (vx / viewWidth).coerceIn(0.01f, 0.99f),
                y = (vy / viewHeight).coerceIn(0.01f, 0.99f)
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
