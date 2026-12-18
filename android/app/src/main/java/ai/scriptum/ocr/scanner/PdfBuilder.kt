package ai.scriptum.ocr.scanner

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/** Creates a multi-page A4 PDF from processed scan pages, entirely on-device. */
@Singleton
class PdfBuilder @Inject constructor() {
    suspend fun build(pages: List<File>, out: File): File = withContext(Dispatchers.IO) {
        val doc = PdfDocument()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        try {
            pages.forEachIndexed { i, f ->
                val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
                val bmp = BitmapFactory.decodeFile(f.absolutePath, opts) ?: return@forEachIndexed
                val landscape = bmp.width > bmp.height
                val (pw, ph) = if (landscape) A4_H to A4_W else A4_W to A4_H
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
                val margin = 18f
                val s = min((pw - 2 * margin) / bmp.width, (ph - 2 * margin) / bmp.height)
                val dw = bmp.width * s; val dh = bmp.height * s
                val left = (pw - dw) / 2; val top = (ph - dh) / 2
                page.canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint)
                doc.finishPage(page)
                bmp.recycle()
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        out
    }

    private companion object {
        const val A4_W = 595 // points
        const val A4_H = 842
    }
}
