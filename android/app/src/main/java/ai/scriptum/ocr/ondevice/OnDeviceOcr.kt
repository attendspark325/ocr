package ai.scriptum.ocr.ondevice

import android.graphics.Bitmap
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

data class OnDeviceResult(val text: String, val script: String, val languageTag: String, val languageConfidence: Float, val blocks: Int)

/**
 * Genuinely offline OCR using bundled ML Kit models (no download, no network):
 *  - Latin script text recognition (English and other Latin-alphabet languages)
 *  - Devanagari text recognition (Hindi, Marathi, Nepali, Sanskrit)
 *  - Language identification of recognised text (100+ languages)
 * Handwriting, Telugu/Tamil/other Indic scripts, tables and equations need the online backend.
 */
@Singleton
class OnDeviceOcr @Inject constructor() {
    private val latin by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val devanagari by lazy { TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build()) }
    private val langId by lazy {
        LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.4f).build())
    }

    suspend fun recognize(bitmap: Bitmap, preferDevanagari: Boolean? = null): OnDeviceResult {
        val image = InputImage.fromBitmap(bitmap, 0)
        val candidates = when (preferDevanagari) {
            true -> listOf("Devanagari" to devanagari)
            false -> listOf("Latin" to latin)
            null -> listOf("Latin" to latin, "Devanagari" to devanagari)
        }
        // Choose the recogniser that produced the most script-consistent characters.
        val results = candidates.map { (script, client) ->
            val t = client.process(image).await()
            Triple(script, t, scoreFor(script, t.text))
        }
        val (script, best, _) = results.maxBy { it.third }
        val text = best.text
        val (tag, conf) = identifyLanguage(text)
        return OnDeviceResult(text, script, tag, conf, best.textBlocks.size)
    }

    /** Reads one camera frame. [rotation] is the clockwise turn that makes it upright. */
    suspend fun recognizeLines(frame: Bitmap, rotation: Int, useDevanagari: Boolean): List<LiveLine> {
        val sideways = rotation % 180 != 0
        val width = (if (sideways) frame.height else frame.width).toFloat()
        val height = (if (sideways) frame.width else frame.height).toFloat()
        val client = if (useDevanagari) devanagari else latin
        return client.process(InputImage.fromBitmap(frame, rotation)).await().textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            LiveLine(line.text, line.confidence, box.left / width, box.top / height, box.right / width, box.bottom / height)
        }
    }

    suspend fun identifyLanguage(text: String): Pair<String, Float> {
        if (text.isBlank()) return "und" to 0f
        val langs = langId.identifyPossibleLanguages(text.take(2000)).await()
        val top = langs.maxByOrNull { it.confidence } ?: return "und" to 0f
        return top.languageTag to top.confidence
    }

    private fun scoreFor(script: String, text: String): Int = when (script) {
        "Devanagari" -> text.count { it in '\u0900'..'\u097F' } * 2
        else -> text.count { it.isLetterOrDigit() && it.code < 0x0250 }
    }
}
