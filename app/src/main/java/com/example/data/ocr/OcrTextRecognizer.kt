package com.example.data.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * On-device Japanese OCR (ML Kit) used to pre-read labels / printed text on a
 * captured item BEFORE any Gemini call. The recognized text is matched against
 * learned rules, the official item dictionary and the keyword engine, and is
 * also passed to Gemini as a hint when those local routes cannot decide.
 */
object OcrTextRecognizer {

    private const val MAX_DIMENSION = 2048

    suspend fun recognize(bitmap: Bitmap): String {
        val scaled = scaleIfNeeded(bitmap)
        val client = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        return try {
            suspendCancellableCoroutine { cont ->
                val image = InputImage.fromBitmap(scaled, 0)
                client.process(image)
                    .addOnSuccessListener { visionText ->
                        if (cont.isActive) cont.resume(visionText.text.trim())
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume("")
                    }
            }
        } catch (_: Exception) {
            ""
        } finally {
            try { client.close() } catch (_: Exception) {}
        }
    }

    private fun scaleIfNeeded(bitmap: Bitmap): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= MAX_DIMENSION) return bitmap
        val ratio = MAX_DIMENSION.toFloat() / maxSide.toFloat()
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }
}
