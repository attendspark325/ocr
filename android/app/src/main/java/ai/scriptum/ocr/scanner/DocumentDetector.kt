package ai.scriptum.ocr.scanner

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * Real document boundary detection with OpenCV: blur -> Canny -> dilate -> contours ->
 * polygon approximation, choosing the largest convex quadrilateral. Falls back to the minimum-area
 * rectangle of the dominant contour. Runs on a downscaled grey image so it is fast enough for live preview.
 */
@Singleton
class DocumentDetector @Inject constructor() {

    /** [gray] is an 8-bit single-channel Mat. Returns normalised corners or null. */
    fun detect(gray: Mat): Quad? {
        val scale = WORK_SIZE / max(gray.cols(), gray.rows()).toDouble()
        val small = Mat()
        if (scale < 1.0) Imgproc.resize(gray, small, Size(), scale, scale, Imgproc.INTER_AREA) else gray.copyTo(small)
        val w = small.cols().toFloat(); val h = small.rows().toFloat()
        val imgArea = (w * h).toDouble()

        val blurred = Mat(); val edges = Mat()
        Imgproc.GaussianBlur(small, blurred, Size(5.0, 5.0), 0.0)
        // Otsu-derived thresholds adapt Canny to the lighting of each frame.
        val otsu = Imgproc.threshold(blurred, Mat(), 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        Imgproc.Canny(blurred, edges, otsu * 0.5, otsu)
        Imgproc.dilate(edges, edges, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)))

        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(edges, contours, Mat(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)

        var best: List<Point>? = null
        var bestArea = 0.0
        var largest: MatOfPoint? = null
        var largestArea = 0.0
        for (c in contours) {
            val area = Imgproc.contourArea(c)
            if (area > largestArea) { largestArea = area; largest = c }
            if (area < imgArea * MIN_AREA_FRACTION) continue
            val c2f = MatOfPoint2f(*c.toArray())
            val peri = Imgproc.arcLength(c2f, true)
            val approx = MatOfPoint2f()
            Imgproc.approxPolyDP(c2f, approx, 0.02 * peri, true)
            val pts = approx.toArray()
            if (pts.size == 4 && Imgproc.isContourConvex(MatOfPoint(*pts)) && area > bestArea) {
                bestArea = area
                best = pts.toList()
            }
        }

        if (best == null && largest != null && largestArea > imgArea * FALLBACK_AREA_FRACTION) {
            val rect = Imgproc.minAreaRect(MatOfPoint2f(*largest.toArray()))
            val pts = arrayOfNulls<Point>(4)
            rect.points(pts)
            best = pts.filterNotNull()
        }

        listOf(small, blurred, edges).forEach { it.release() }
        val found = best ?: return null
        val quad = Quad.ordered(found.map { Quad.Pt((it.x / w).toFloat().coerceIn(0f, 1f), (it.y / h).toFloat().coerceIn(0f, 1f)) })
        return quad.takeIf { it.area() > MIN_AREA_FRACTION }
    }

    fun detect(bitmap: Bitmap): Quad? {
        val rgba = Mat(); val gray = Mat()
        Utils.bitmapToMat(bitmap, rgba)
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        return detect(gray).also { rgba.release(); gray.release() }
    }

    /** Builds a grey Mat directly from the Y plane of a camera YUV frame (zero colour conversion). */
    fun grayFromYPlane(plane: java.nio.ByteBuffer, width: Int, height: Int, rowStride: Int): Mat {
        val mat = Mat(height, width, CvType.CV_8UC1)
        val row = ByteArray(width)
        // A copy of the position, so the frame can still be read by others.
        val buffer = plane.duplicate()
        for (y in 0 until height) {
            buffer.position(y * rowStride)
            buffer.get(row, 0, width)
            mat.put(y, 0, row)
        }
        return mat
    }

    /** Variance of the Laplacian: a standard sharpness/blur metric used to warn about blurry captures. */
    fun sharpness(bitmap: Bitmap): Double {
        val rgba = Mat(); val gray = Mat(); val lap = Mat()
        Utils.bitmapToMat(bitmap, rgba)
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.Laplacian(gray, lap, CvType.CV_64F)
        val mean = org.opencv.core.MatOfDouble(); val std = org.opencv.core.MatOfDouble()
        Core.meanStdDev(lap, mean, std)
        val v = std.get(0, 0)[0]
        listOf(rgba, gray, lap).forEach { it.release() }
        return v * v
    }

    private companion object {
        const val WORK_SIZE = 640.0
        const val MIN_AREA_FRACTION = 0.12
        const val FALLBACK_AREA_FRACTION = 0.30
    }
}
