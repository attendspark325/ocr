package ai.scriptum.ocr.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.photo.Photo
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

enum class ScanFilter(val label: String) {
    ORIGINAL("Original"),
    AUTO("Auto enhance"),
    GRAYSCALE("Grayscale"),
    BLACK_WHITE("B&W document"),
}

/**
 * On-device preprocessing (works offline): perspective correction, rotation, contrast
 * enhancement (CLAHE), denoise + adaptive threshold binarisation, and memory-safe decoding.
 */
@Singleton
class ImageProcessor @Inject constructor() {

    /** Decodes with subsampling so large camera images never exceed [maxDim] pixels; applies EXIF rotation. */
    suspend fun load(path: String, maxDim: Int = MAX_DIM): Bitmap = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val raw = BitmapFactory.decodeFile(path, opts) ?: error("Cannot decode image")
        val rotation = runCatching { ExifInterface(path).rotationDegrees }.getOrDefault(0)
        val rotated = if (rotation != 0) rotate(raw, rotation).also { raw.recycle() } else raw
        downscale(rotated, maxDim)
    }

    fun downscale(src: Bitmap, maxDim: Int): Bitmap {
        val m = max(src.width, src.height)
        if (m <= maxDim) return src
        val s = maxDim.toFloat() / m
        return Bitmap.createScaledBitmap(src, (src.width * s).roundToInt(), (src.height * s).roundToInt(), true).also {
            if (it != src) src.recycle()
        }
    }

    fun rotate(src: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return src
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    /** Perspective-corrects the region inside [quad] into a flat, rectangular page. */
    fun warp(src: Bitmap, quad: Quad): Bitmap {
        if (quad == Quad.FULL) return src.copy(Bitmap.Config.ARGB_8888, false)
        val w = src.width.toFloat(); val h = src.height.toFloat()
        val (outW, outH) = Quad.edgeLengths(quad, w, h).let { it.first.roundToInt().coerceAtLeast(16) to it.second.roundToInt().coerceAtLeast(16) }
        val srcPts = MatOfPoint2f(*quad.points.map { Point((it.x * w).toDouble(), (it.y * h).toDouble()) }.toTypedArray())
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0), Point(outW - 1.0, 0.0), Point(outW - 1.0, outH - 1.0), Point(0.0, outH - 1.0),
        )
        val transform = Imgproc.getPerspectiveTransform(srcPts, dstPts)
        val input = Mat(); val output = Mat()
        Utils.bitmapToMat(src, input)
        Imgproc.warpPerspective(input, output, transform, Size(outW.toDouble(), outH.toDouble()), Imgproc.INTER_CUBIC)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(output, out)
        listOf(input, output, transform).forEach { it.release() }
        return out
    }

    fun applyFilter(src: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL) return src
        val rgba = Mat(); Utils.bitmapToMat(src, rgba)
        val result = Mat()
        when (filter) {
            ScanFilter.GRAYSCALE -> {
                val g = Mat(); Imgproc.cvtColor(rgba, g, Imgproc.COLOR_RGBA2GRAY)
                Imgproc.cvtColor(g, result, Imgproc.COLOR_GRAY2RGBA); g.release()
            }
            ScanFilter.BLACK_WHITE -> {
                val g = Mat(); Imgproc.cvtColor(rgba, g, Imgproc.COLOR_RGBA2GRAY)
                val d = Mat(); Photo.fastNlMeansDenoising(g, d, 7f)
                val bw = Mat()
                val block = (max(src.width, src.height) / 40) or 1
                Imgproc.adaptiveThreshold(d, bw, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, block.coerceAtLeast(15), 12.0)
                Imgproc.cvtColor(bw, result, Imgproc.COLOR_GRAY2RGBA)
                listOf(g, d, bw).forEach { it.release() }
            }
            ScanFilter.AUTO -> {
                // CLAHE on the luminance channel lifts faded ink without blowing out the paper, then unsharp mask.
                val rgb = Mat(); Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
                val lab = Mat(); Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
                val channels = ArrayList<Mat>(); Core.split(lab, channels)
                Imgproc.createCLAHE(2.0, Size(8.0, 8.0)).apply(channels[0], channels[0])
                Core.merge(channels, lab)
                Imgproc.cvtColor(lab, rgb, Imgproc.COLOR_Lab2RGB)
                val blur = Mat(); Imgproc.GaussianBlur(rgb, blur, Size(0.0, 0.0), 2.0)
                Core.addWeighted(rgb, 1.5, blur, -0.5, 0.0, rgb)
                Imgproc.cvtColor(rgb, result, Imgproc.COLOR_RGB2RGBA)
                (channels + listOf(rgb, lab, blur)).forEach { it.release() }
            }
            ScanFilter.ORIGINAL -> Unit
        }
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(result, out)
        rgba.release(); result.release()
        return out
    }

    suspend fun saveJpeg(bitmap: Bitmap, file: File, quality: Int = 88): File = withContext(Dispatchers.IO) {
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        file
    }

    /** Full pipeline used when the user confirms a page. */
    suspend fun process(originalPath: String, quad: Quad, rotation: Int, filter: ScanFilter, out: File): File =
        withContext(Dispatchers.Default) {
            val src = load(originalPath)
            val warped = warp(src, quad)
            if (warped != src) src.recycle()
            val rotated = rotate(warped, rotation)
            if (rotated != warped) warped.recycle()
            val filtered = applyFilter(rotated, filter)
            if (filtered != rotated) rotated.recycle()
            saveJpeg(filtered, out).also { filtered.recycle() }
        }

    companion object { const val MAX_DIM = 2400 }
}
