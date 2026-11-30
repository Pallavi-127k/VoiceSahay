package com.example.ocr

import com.example.model.MIN_CONFIDENT_FIELD_SCORE
import com.example.model.NormalizedBox
import com.example.model.OcrRegion
import com.example.model.WritingPlacement
import com.example.model.normalizeLabelText
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class AiFieldGroundingHint(
    val fieldId: String,
    val label: String,
    val matchedOcrId: String,
    val matchedColumnOcrId: String,
    val writingPlacement: WritingPlacement,
    val fieldType: String,
    val aiUncertain: Boolean,
    val pageIndex: Int
)

data class GroundedFieldLocation(
    val boundingBox: NormalizedBox,
    val ocrText: String,
    val matchedOcrId: String,
    val confidence: Double,
    val uncertain: Boolean,
    val uncertaintyReason: String
)

/**
 * Deterministic OCR field grounder.
 * Associates an AI-extracted semantic field only with verified OCR text regions and computes
 * the answer-writing area from real OCR geometry (row/column intersection or adjacent blank space),
 * preventing LLM coordinate drift or mismatched highlights.
 */
object FieldGrounder {

    private val PLACEHOLDER_REGEX = Regex("""^[_\.\-\[\]\(\)\/\s|]+$""")
    private val CHECKBOX_HINT_REGEX = Regex("""(\[\s*\]|\(\s*\)|☐)""")

    fun groundField(
        hint: AiFieldGroundingHint,
        pageOcrRegions: List<OcrRegion>
    ): GroundedFieldLocation {
        if (pageOcrRegions.isEmpty()) {
            return GroundedFieldLocation(
                boundingBox = NormalizedBox.EMPTY,
                ocrText = "",
                matchedOcrId = "",
                confidence = 0.0,
                uncertain = true,
                uncertaintyReason = "Field location uncertain. Tap on the form to mark where to write."
            )
        }

        val normalizedLabel = normalizeLabelText(hint.label)
        val ocrById = pageOcrRegions.associateBy { it.ocrId }

        // 1. Validate AI-suggested OCR ID against actual text similarity; re-search if mismatched
        val suggested = ocrById[hint.matchedOcrId]
        val suggestedScore = if (suggested != null) {
            labelSimilarity(normalizedLabel, suggested.normalizedText)
        } else 0f

        val (labelRegion, textScore) = if (suggested != null && suggestedScore >= 0.45f) {
            suggested to suggestedScore
        } else {
            val best = pageOcrRegions
                .filter { !isPlaceholderOnly(it.text) }
                .map { it to labelSimilarity(normalizedLabel, it.normalizedText) }
                .maxByOrNull { it.second }
            if (best != null && best.second >= 0.45f) {
                best.first to best.second
            } else {
                null to (best?.second ?: 0f)
            }
        }

        if (labelRegion == null) {
            return GroundedFieldLocation(
                boundingBox = NormalizedBox.EMPTY,
                ocrText = "",
                matchedOcrId = "",
                confidence = textScore.toDouble().coerceIn(0.0, 0.45),
                uncertain = true,
                uncertaintyReason = "Field location uncertain. Tap on the form to mark where to write."
            )
        }

        // 2. Estimate document content horizontal span from real OCR elements
        val docLeft = pageOcrRegions.minOf { it.box.x }.coerceIn(0.02f, 0.45f)
        val docRight = max(
            pageOcrRegions.maxOf { it.box.right },
            (labelRegion.box.right + 0.18f).coerceAtMost(0.92f)
        ).coerceIn(docLeft + 0.15f, 0.96f)

        // 3. Resolve optional table column region
        val columnRegion = hint.matchedColumnOcrId
            .takeIf { it.isNotBlank() }
            ?.let { ocrById[it] }

        // 4. Compute writing box from geometry
        val (answerBox, placementClarity) = computeAnswerWritingBox(
            labelRegion = labelRegion,
            columnRegion = columnRegion,
            placement = hint.writingPlacement,
            fieldType = hint.fieldType,
            pageOcrRegions = pageOcrRegions,
            docLeft = docLeft,
            docRight = docRight
        )

        val baseConfidence = (labelRegion.confidence.coerceIn(0.4f, 1.0f) *
            (0.65f * textScore + 0.35f * placementClarity)).toDouble()
        val finalConfidence = if (hint.aiUncertain) min(baseConfidence, 0.55) else baseConfidence
        val isUncertain = hint.aiUncertain ||
            finalConfidence < MIN_CONFIDENT_FIELD_SCORE ||
            answerBox.isEmpty

        return GroundedFieldLocation(
            boundingBox = answerBox,
            ocrText = labelRegion.text,
            matchedOcrId = labelRegion.ocrId,
            confidence = finalConfidence.coerceIn(0.0, 1.0),
            uncertain = isUncertain,
            uncertaintyReason = if (isUncertain) {
                "Field location uncertain. Tap on the form to adjust or retake photo."
            } else {
                ""
            }
        )
    }

    private fun computeAnswerWritingBox(
        labelRegion: OcrRegion,
        columnRegion: OcrRegion?,
        placement: WritingPlacement,
        fieldType: String,
        pageOcrRegions: List<OcrRegion>,
        docLeft: Float,
        docRight: Float
    ): Pair<NormalizedBox, Float> {
        val labelBox = labelRegion.box
        val rowHeight = labelBox.height.coerceIn(0.018f, 0.065f)

        // Case A: Table intersection (e.g. row="Physics", column="Marks Obtained")
        if (columnRegion != null && (placement == WritingPlacement.TABLE_CELL || columnRegion.ocrId != labelRegion.ocrId)) {
            val colBox = columnRegion.box
            // Find neighboring columns on the column header row to bound cell width cleanly
            val headerRowSiblings = pageOcrRegions.filter { other ->
                other.ocrId != columnRegion.ocrId &&
                    verticalOverlapRatio(colBox, other.box) >= 0.35f
            }
            val leftColBound = headerRowSiblings
                .filter { it.box.right <= colBox.centerX }
                .maxOfOrNull { it.box.right }
                ?.let { (it + colBox.x) / 2f }
                ?: max(labelBox.right + 0.015f, colBox.x - 0.02f)

            val rightColBound = headerRowSiblings
                .filter { it.box.x >= colBox.centerX }
                .minOfOrNull { it.box.x }
                ?.let { (it + colBox.right) / 2f }
                ?: min(docRight + 0.02f, colBox.right + 0.03f)

            val cellX = leftColBound.coerceIn(0.01f, 0.94f)
            val cellRight = max(cellX + 0.04f, rightColBound).coerceIn(cellX + 0.03f, 0.98f)
            val cellY = (labelBox.y - rowHeight * 0.2f).coerceIn(0f, 0.97f)
            val cellH = (rowHeight * 1.45f).coerceIn(0.025f, 1f - cellY)

            return NormalizedBox(
                x = cellX,
                y = cellY,
                width = (cellRight - cellX).coerceAtLeast(0.03f),
                height = cellH
            ) to 0.96f
        }

        // Horizontal neighbors on the same row as labelBox
        val sameRowRightNeighbors = pageOcrRegions
            .filter { other ->
                other.ocrId != labelRegion.ocrId &&
                    verticalOverlapRatio(labelBox, other.box) >= 0.35f &&
                    other.box.x > labelBox.right - 0.015f
            }
            .sortedBy { it.box.x }

        val firstNeighborRight = sameRowRightNeighbors.firstOrNull()

        // Case B: Checkbox option
        if (placement == WritingPlacement.CHECKBOX || fieldType == "checkbox") {
            val placeholderRight = sameRowRightNeighbors.firstOrNull {
                CHECKBOX_HINT_REGEX.containsMatchIn(it.text) || isPlaceholderOnly(it.text)
            }
            if (placeholderRight != null) {
                val endX = sameRowRightNeighbors.lastOrNull()?.box?.right ?: placeholderRight.box.right
                val boxX = placeholderRight.box.x.coerceIn(0f, 0.95f)
                val boxY = (labelBox.y - rowHeight * 0.15f).coerceIn(0f, 0.97f)
                return NormalizedBox(
                    x = boxX,
                    y = boxY,
                    width = (endX - boxX).coerceIn(0.04f, 0.98f - boxX),
                    height = (rowHeight * 1.35f).coerceIn(0.025f, 1f - boxY)
                ) to 0.90f
            }
            // Highlight immediately to the right of label (or left margin if label sits at right)
            val checkWidth = (rowHeight * 1.4f).coerceIn(0.035f, 0.07f)
            val spaceRight = (firstNeighborRight?.box?.x ?: docRight) - labelBox.right
            val boxX = if (spaceRight >= checkWidth + 0.01f) {
                (labelBox.right + 0.008f).coerceIn(0f, 1f - checkWidth)
            } else {
                (labelBox.x - checkWidth - 0.01f).coerceIn(0f, 1f - checkWidth)
            }
            val boxY = (labelBox.y - rowHeight * 0.15f).coerceIn(0f, 0.97f)
            return NormalizedBox(
                x = boxX,
                y = boxY,
                width = checkWidth,
                height = (rowHeight * 1.3f).coerceIn(0.025f, 1f - boxY)
            ) to 0.80f
        }

        // Check if the immediate neighbor on the right is a blank placeholder line (e.g., "____ / ____ / ____")
        if (firstNeighborRight != null && isPlaceholderOnly(firstNeighborRight.text)) {
            val lastContiguousPlaceholder = sameRowRightNeighbors
                .takeWhile { isPlaceholderOnly(it.text) }
                .lastOrNull() ?: firstNeighborRight
            val boxX = (firstNeighborRight.box.x - 0.005f).coerceIn(0f, 0.95f)
            val boxY = (min(labelBox.y, firstNeighborRight.box.y) - rowHeight * 0.25f).coerceIn(0f, 0.97f)
            val boxRight = (lastContiguousPlaceholder.box.right + 0.01f).coerceIn(boxX + 0.04f, 0.98f)
            val boxH = (max(labelBox.height, firstNeighborRight.box.height) * 1.6f)
                .coerceIn(0.028f, min(0.08f, 1f - boxY))
            return NormalizedBox(
                x = boxX,
                y = boxY,
                width = boxRight - boxX,
                height = boxH
            ) to 0.95f
        }

        // Case C: Writing box to the RIGHT of label
        val nextRealLabelOnRow = sameRowRightNeighbors.firstOrNull { !isPlaceholderOnly(it.text) }
        val availableRightEdge = nextRealLabelOnRow?.box?.x?.minus(0.015f)
            ?: min(0.95f, docRight + 0.02f)
        val availableRightWidth = availableRightEdge - (labelBox.right + 0.012f)

        val preferBelow = placement == WritingPlacement.BELOW ||
            fieldType == "address" ||
            availableRightWidth < 0.08f

        if (!preferBelow && availableRightWidth >= 0.08f) {
            val targetMaxWidth = when (fieldType) {
                "pincode" -> 0.22f
                "date" -> 0.28f
                "phone" -> 0.42f
                else -> 0.56f
            }
            val startX = (labelBox.right + 0.012f).coerceIn(0f, 0.94f)
            val width = min(availableRightWidth, targetMaxWidth).coerceIn(0.05f, 0.98f - startX)
            val boxY = (labelBox.y - rowHeight * 0.22f).coerceIn(0f, 0.97f)
            val boxH = (rowHeight * 1.48f).coerceIn(0.028f, min(0.075f, 1f - boxY))
            return NormalizedBox(
                x = startX,
                y = boxY,
                width = width,
                height = boxH
            ) to 0.90f
        }

        // Case D: Writing box directly BELOW label (e.g., Residential Address or multi-column form)
        val belowRegions = pageOcrRegions
            .filter { other ->
                other.ocrId != labelRegion.ocrId &&
                    other.box.y > labelBox.bottom + 0.005f &&
                    horizontalOverlap(labelBox.x - 0.03f, docRight, other.box.x, other.box.right)
            }
            .sortedBy { it.box.y }

        val firstBelowPlaceholder = belowRegions.firstOrNull { isPlaceholderOnly(it.text) }
        if (firstBelowPlaceholder != null && firstBelowPlaceholder.box.y - labelBox.bottom < 0.09f) {
            val boxX = min(labelBox.x, firstBelowPlaceholder.box.x).coerceIn(0f, 0.92f)
            val boxY = firstBelowPlaceholder.box.y.coerceIn(0f, 0.96f)
            val boxW = max(labelBox.width, firstBelowPlaceholder.box.width).coerceIn(0.10f, 0.98f - boxX)
            val boxH = (firstBelowPlaceholder.box.height * 1.5f).coerceIn(0.03f, 0.14f)
            return NormalizedBox(boxX, boxY, boxW, boxH) to 0.92f
        }

        val nextBelowReal = belowRegions.firstOrNull { !isPlaceholderOnly(it.text) }
        val startY = (labelBox.bottom + 0.008f).coerceIn(0f, 0.96f)
        val maxBottom = nextBelowReal?.box?.y?.minus(0.01f) ?: (startY + 0.12f)
        val availableVertical = (maxBottom - startY).coerceAtLeast(0.03f)
        val targetH = if (fieldType == "address") {
            min(availableVertical, 0.16f).coerceAtLeast(0.035f)
        } else {
            min(availableVertical, rowHeight * 1.8f).coerceAtLeast(0.028f)
        }
        val boxX = max(docLeft, labelBox.x).coerceIn(0f, 0.90f)
        val maxSpanRight = nextRealLabelOnRow?.box?.x?.minus(0.015f) ?: docRight
        val boxW = (maxSpanRight - boxX).coerceIn(0.15f, 0.98f - boxX)

        return NormalizedBox(
            x = boxX,
            y = startY,
            width = boxW,
            height = targetH.coerceAtMost(1f - startY)
        ) to if (availableVertical >= 0.03f) 0.85f else 0.65f
    }

    fun isPlaceholderOnly(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return true
        return PLACEHOLDER_REGEX.matches(trimmed)
    }

    /**
     * Computes similarity in [0..1] between two normalized strings using exact match,
     * containment, token Jaccard/recall, and character bigram overlap.
     */
    fun labelSimilarity(expectedNormalized: String, candidateNormalized: String): Float {
        if (expectedNormalized.isBlank() || candidateNormalized.isBlank()) return 0f
        if (expectedNormalized == candidateNormalized) return 1.0f
        if (candidateNormalized.contains(expectedNormalized) || expectedNormalized.contains(candidateNormalized)) {
            val minLen = min(expectedNormalized.length, candidateNormalized.length).toFloat()
            val maxLen = max(expectedNormalized.length, candidateNormalized.length).toFloat()
            return (0.75f + 0.25f * (minLen / maxLen)).coerceIn(0.75f, 0.98f)
        }

        val stopWords = setOf("of", "in", "the", "enter", "your", "write", "no", "marks", "field")
        val expectedTokens = expectedNormalized.split(' ').filter { it.isNotBlank() && it !in stopWords }.toSet()
            .ifEmpty { expectedNormalized.split(' ').filter { it.isNotBlank() }.toSet() }
        val candidateTokens = candidateNormalized.split(' ').filter { it.isNotBlank() && it !in stopWords }.toSet()
            .ifEmpty { candidateNormalized.split(' ').filter { it.isNotBlank() }.toSet() }

        if (expectedTokens.isEmpty() || candidateTokens.isEmpty()) return 0f

        val exactTokenHits = expectedTokens.count { exp ->
            candidateTokens.any { cand ->
                cand == exp || (exp.length >= 4 && cand.length >= 4 && levenshteinDistance(exp, cand) <= 1)
            }
        }
        val tokenRecall = exactTokenHits.toFloat() / expectedTokens.size.toFloat()
        val tokenUnion = (expectedTokens + candidateTokens).size.toFloat()
        val tokenJaccard = exactTokenHits.toFloat() / tokenUnion

        val bigramScore = diceBigramSimilarity(expectedNormalized, candidateNormalized)
        return max(0.7f * tokenRecall + 0.3f * tokenJaccard, bigramScore * 0.85f).coerceIn(0f, 1f)
    }

    private fun verticalOverlapRatio(a: NormalizedBox, b: NormalizedBox): Float {
        val top = max(a.y, b.y)
        val bottom = min(a.bottom, b.bottom)
        val overlap = max(0f, bottom - top)
        val minH = min(a.height, b.height).coerceAtLeast(0.001f)
        return overlap / minH
    }

    private fun horizontalOverlap(aLeft: Float, aRight: Float, bLeft: Float, bRight: Float): Boolean {
        return min(aRight, bRight) > max(aLeft, bLeft)
    }

    private fun diceBigramSimilarity(a: String, b: String): Float {
        if (a.length < 2 || b.length < 2) return if (a == b) 1f else 0f
        val aBigrams = a.windowed(2).toSet()
        val bBigrams = b.windowed(2).toSet()
        val overlap = aBigrams.intersect(bBigrams).size
        return (2f * overlap) / (aBigrams.size + bBigrams.size).toFloat()
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        if (abs(a.length - b.length) > 3) return abs(a.length - b.length)
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                dp[j] = if (a[i - 1] == b[j - 1]) prev
                else 1 + min(min(dp[j - 1], dp[j]), prev)
                prev = temp
            }
        }
        return dp[b.length]
    }
}
