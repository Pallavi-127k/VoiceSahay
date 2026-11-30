package com.example.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import com.example.model.NormalizedBox
import com.example.model.OcrRegion
import com.example.model.normalizeLabelText
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.max
import kotlin.math.min

private const val TAG = "FormOcrProcessor"

interface FormOcrEngine {
    suspend fun extractRegions(bitmap: Bitmap, pageIndex: Int): List<OcrRegion>
}

/**
 * Runs on-device Google ML Kit Text Recognition on each oriented form page bitmap and converts
 * detected lines (split across large horizontal column gaps for tables) into normalized 0..1 regions.
 */
class MlKitFormOcrEngine : FormOcrEngine {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    override suspend fun extractRegions(bitmap: Bitmap, pageIndex: Int): List<OcrRegion> {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return emptyList()

        return try {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val result = recognizer.process(inputImage).await()
            extractFromMlKitText(result, width, height, pageIndex)
        } catch (e: Exception) {
            Log.w(TAG, "ML Kit OCR failed on page $pageIndex: ${e.message}")
            emptyList()
        }
    }

    internal fun extractFromMlKitText(
        text: Text,
        imageWidth: Int,
        imageHeight: Int,
        pageIndex: Int
    ): List<OcrRegion> {
        val regions = mutableListOf<OcrRegion>()
        var counter = 0

        for (block in text.textBlocks) {
            for (line in block.lines) {
                val elements = line.elements
                if (elements.isEmpty()) {
                    val rect = line.boundingBox ?: continue
                    val lineText = line.text.trim()
                    if (lineText.isEmpty()) continue
                    counter++
                    regions.add(
                        createRegion(
                            ocrId = "p${pageIndex}_r${counter.toString().padStart(3, '0')}",
                            rawText = lineText,
                            rect = rect,
                            confidence = line.confidence.takeIf { it in 0f..1f } ?: 0.85f,
                            imageWidth = imageWidth,
                            imageHeight = imageHeight,
                            pageIndex = pageIndex
                        )
                    )
                    continue
                }

                // Split lines across wide horizontal table gaps so e.g. "Physics" and "100" keep separate boxes
                val grouped = splitElementsByColumnGap(elements, imageWidth)
                for (group in grouped) {
                    val mergedText = group.joinToString(" ") { it.text }.trim()
                    if (mergedText.isEmpty()) continue
                    val unionRect = unionBoundingBoxes(group.mapNotNull { it.boundingBox }) ?: continue
                    val confValues = group.map { it.confidence }.filter { it in 0f..1f }
                    val avgConf = if (confValues.isNotEmpty()) confValues.average().toFloat() else 0.85f
                    counter++
                    regions.add(
                        createRegion(
                            ocrId = "p${pageIndex}_r${counter.toString().padStart(3, '0')}",
                            rawText = mergedText,
                            rect = unionRect,
                            confidence = avgConf,
                            imageWidth = imageWidth,
                            imageHeight = imageHeight,
                            pageIndex = pageIndex
                        )
                    )
                }
            }
        }

        return regions.sortedWith(compareBy({ it.box.y }, { it.box.x }))
    }

    private fun splitElementsByColumnGap(
        elements: List<Text.Element>,
        imageWidth: Int
    ): List<List<Text.Element>> {
        val sorted = elements
            .filter { it.boundingBox != null && it.text.isNotBlank() }
            .sortedBy { it.boundingBox!!.left }
        if (sorted.size <= 1) return if (sorted.isEmpty()) emptyList() else listOf(sorted)

        val totalChars = sorted.sumOf { it.text.length }.coerceAtLeast(1)
        val totalBoxWidth = sorted.sumOf { it.boundingBox!!.width() }.coerceAtLeast(1)
        val avgCharWidth = (totalBoxWidth.toFloat() / totalChars.toFloat()).coerceAtLeast(4f)
        val gapThreshold = max(imageWidth * 0.045f, avgCharWidth * 2.6f)

        val groups = mutableListOf<MutableList<Text.Element>>()
        var current = mutableListOf(sorted.first())
        for (i in 1 until sorted.size) {
            val prevBox = current.last().boundingBox!!
            val nextBox = sorted[i].boundingBox!!
            val gap = (nextBox.left - prevBox.right).toFloat()
            if (gap > gapThreshold) {
                groups.add(current)
                current = mutableListOf(sorted[i])
            } else {
                current.add(sorted[i])
            }
        }
        groups.add(current)
        return groups
    }

    private fun unionBoundingBoxes(rects: List<Rect>): Rect? {
        if (rects.isEmpty()) return null
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        for (r in rects) {
            left = min(left, r.left)
            top = min(top, r.top)
            right = max(right, r.right)
            bottom = max(bottom, r.bottom)
        }
        return if (right > left && bottom > top) Rect(left, top, right, bottom) else null
    }

    private fun createRegion(
        ocrId: String,
        rawText: String,
        rect: Rect,
        confidence: Float,
        imageWidth: Int,
        imageHeight: Int,
        pageIndex: Int
    ): OcrRegion {
        val w = imageWidth.toFloat()
        val h = imageHeight.toFloat()
        val left = (rect.left / w).coerceIn(0f, 1f)
        val top = (rect.top / h).coerceIn(0f, 1f)
        val right = (rect.right / w).coerceIn(left, 1f)
        val bottom = (rect.bottom / h).coerceIn(top, 1f)
        return OcrRegion(
            ocrId = ocrId,
            text = rawText,
            normalizedText = normalizeLabelText(rawText),
            box = NormalizedBox(
                x = left,
                y = top,
                width = (right - left).coerceAtLeast(0.002f),
                height = (bottom - top).coerceAtLeast(0.002f)
            ),
            confidence = confidence.coerceIn(0.4f, 1.0f),
            pageIndex = pageIndex,
            sourceWidth = imageWidth,
            sourceHeight = imageHeight
        )
    }
}
