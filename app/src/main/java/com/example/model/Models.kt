package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.util.Locale

enum class SupportedLanguage(
    val code: String,
    val nativeLabel: String,
    val englishLabel: String,
    val locale: Locale,
    val sampleGreeting: String
) {
    KANNADA(
        code = "kn",
        nativeLabel = "ಕನ್ನಡ",
        englishLabel = "Kannada",
        locale = Locale.forLanguageTag("kn-IN"),
        sampleGreeting = "ನಮಸ್ಕಾರ, ನಾನು ವಾಯ್ಸ್‌ಸಹಾಯ್. ನಿಮ್ಮ ಫಾರ್ಮ್ ತುಂಬಲು ನಾನು ಸಹಾಯ ಮಾಡುತ್ತೇನೆ."
    ),
    HINDI(
        code = "hi",
        nativeLabel = "हिन्दी",
        englishLabel = "Hindi",
        locale = Locale.forLanguageTag("hi-IN"),
        sampleGreeting = "नमस्ते, मैं वॉइससहाय हूँ। मैं आपका फॉर्म भरने में मदद करूँगा।"
    ),
    ENGLISH(
        code = "en",
        nativeLabel = "English",
        englishLabel = "English",
        locale = Locale.forLanguageTag("en-IN"),
        sampleGreeting = "Hello, I am VoiceSahay. I will guide you step by step to fill your form."
    );

    companion object {
        fun fromCode(code: String?): SupportedLanguage {
            return entries.firstOrNull { it.code == code } ?: KANNADA
        }
    }
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class UserPreferences(
    @DocumentId val id: String = "",
    val uid: String = "",
    val userId: String = "",
    val email: String? = null,
    val displayName: String? = null,
    val preferredLanguage: String = "kn",
    val slowSpeech: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FormSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val formTitle: String = "",
    val formCategory: String = "General",
    val languageCode: String = "kn",
    val status: String = "in_progress",
    val sensitiveDetected: Boolean = false,
    val consentGranted: Boolean = true,
    val totalFields: Long = 0L,
    val completedFields: Long = 0L,
    val skippedFields: Long = 0L,
    val uncertainFields: Long = 0L,
    val currentFieldIndex: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FormFieldItem(
    @DocumentId val id: String = "",
    val fieldId: String = "",
    val fieldOrder: Long = 0L,
    val label: String = "",
    val normalizedLabel: String = "",
    val fieldType: String = "text",
    val questionEn: String = "",
    val questionHi: String = "",
    val questionKn: String = "",
    val explanationEn: String = "",
    val explanationHi: String = "",
    val explanationKn: String = "",
    val writingGuidanceEn: String = "",
    val writingGuidanceHi: String = "",
    val writingGuidanceKn: String = "",
    val status: String = "pending",
    val answerValue: String = "",
    val uncertain: Boolean = false,
    val requiredField: Boolean = true,
    val uncertaintyReason: String = "",
    val ocrText: String = "",
    val confidence: Double = 0.0,
    val xMin: Double = 0.0,
    val yMin: Double = 0.0,
    val xMax: Double = 0.0,
    val yMax: Double = 0.0,
    val sourceImageWidth: Long = 0L,
    val sourceImageHeight: Long = 0L,
    val pageIndex: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val effectiveFieldId: String
        get() = fieldId.ifBlank { id.ifBlank { "field_$fieldOrder" } }

    val pageNumber: Int
        get() = (pageIndex.toInt() + 1).coerceAtLeast(1)

    val boundingBox: NormalizedBox
        get() = NormalizedBox.fromBounds(xMin, yMin, xMax, yMax)

    fun effectiveNormalizedLabel(): String =
        normalizedLabel.ifBlank { normalizeLabelText(label) }

    fun displayStatus(activeFieldId: String?): String = when {
        status == "confirmed" || status == "skipped" -> status
        effectiveFieldId == activeFieldId -> "active"
        uncertain || status == "uncertain" -> "uncertain"
        else -> "pending"
    }

    fun hasReliableLocation(): Boolean {
        val box = boundingBox
        return !uncertain &&
            confidence >= MIN_CONFIDENT_FIELD_SCORE &&
            box.width > 0.005f &&
            box.height > 0.005f
    }

    fun questionFor(language: SupportedLanguage): String = when (language) {
        SupportedLanguage.KANNADA -> questionKn.ifBlank { questionEn }
        SupportedLanguage.HINDI -> questionHi.ifBlank { questionEn }
        SupportedLanguage.ENGLISH -> questionEn
    }

    fun explanationFor(language: SupportedLanguage): String = when (language) {
        SupportedLanguage.KANNADA -> explanationKn.ifBlank { explanationEn }
        SupportedLanguage.HINDI -> explanationHi.ifBlank { explanationEn }
        SupportedLanguage.ENGLISH -> explanationEn
    }

    fun writingGuidanceFor(language: SupportedLanguage): String = when (language) {
        SupportedLanguage.KANNADA -> writingGuidanceKn.ifBlank { writingGuidanceEn }
        SupportedLanguage.HINDI -> writingGuidanceHi.ifBlank { writingGuidanceEn }
        SupportedLanguage.ENGLISH -> writingGuidanceEn
    }
}

const val MIN_CONFIDENT_FIELD_SCORE = 0.60

data class NormalizedBox(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float
) {
    val right: Float get() = (x + width).coerceIn(0f, 1f)
    val bottom: Float get() = (y + height).coerceIn(0f, 1f)
    val centerX: Float get() = (x + width / 2f).coerceIn(0f, 1f)
    val centerY: Float get() = (y + height / 2f).coerceIn(0f, 1f)
    val isEmpty: Boolean get() = width <= 0.001f || height <= 0.001f

    companion object {
        val EMPTY = NormalizedBox(0f, 0f, 0f, 0f)

        fun fromBounds(xMin: Double, yMin: Double, xMax: Double, yMax: Double): NormalizedBox {
            val left = xMin.toFloat().coerceIn(0f, 1f)
            val top = yMin.toFloat().coerceIn(0f, 1f)
            val right = xMax.toFloat().coerceIn(left, 1f)
            val bottom = yMax.toFloat().coerceIn(top, 1f)
            return NormalizedBox(
                x = left,
                y = top,
                width = (right - left).coerceAtLeast(0f),
                height = (bottom - top).coerceAtLeast(0f)
            )
        }
    }
}

data class OcrRegion(
    val ocrId: String,
    val text: String,
    val normalizedText: String,
    val box: NormalizedBox,
    val confidence: Float,
    val pageIndex: Int,
    val sourceWidth: Int,
    val sourceHeight: Int
)

enum class WritingPlacement {
    RIGHT,
    BELOW,
    TABLE_CELL,
    ON_LINE,
    CHECKBOX;

    companion object {
        fun fromRaw(raw: String?): WritingPlacement {
            return when (raw?.trim()?.lowercase()) {
                "below", "under" -> BELOW
                "table_cell", "cell", "table" -> TABLE_CELL
                "on_line", "inline", "placeholder" -> ON_LINE
                "checkbox", "check" -> CHECKBOX
                else -> RIGHT
            }
        }
    }
}

data class DetectedFieldDraft(
    val fieldId: String,
    val fieldOrder: Int,
    val label: String,
    val normalizedLabel: String,
    val fieldType: String,
    val questionEn: String,
    val questionHi: String,
    val questionKn: String,
    val explanationEn: String,
    val explanationHi: String,
    val explanationKn: String,
    val writingGuidanceEn: String,
    val writingGuidanceHi: String,
    val writingGuidanceKn: String,
    val requiredField: Boolean,
    val uncertain: Boolean,
    val uncertaintyReason: String,
    val ocrText: String,
    val confidence: Double,
    val xMin: Double,
    val yMin: Double,
    val xMax: Double,
    val yMax: Double,
    val sourceImageWidth: Int,
    val sourceImageHeight: Int,
    val pageIndex: Int
) {
    val pageNumber: Int get() = pageIndex + 1
    val boundingBox: NormalizedBox get() = NormalizedBox.fromBounds(xMin, yMin, xMax, yMax)
}

data class FormAnalysisResult(
    val formTitle: String,
    val formCategory: String,
    val qualityOk: Boolean,
    val qualityWarning: String,
    val sensitiveDetected: Boolean,
    val sensitiveWarning: String,
    val fields: List<DetectedFieldDraft>,
    val ocrRegions: List<OcrRegion> = emptyList()
)

data class VoiceTranscriptionResult(
    val transcript: String,
    val extractedValue: String,
    val uncertain: Boolean,
    val clarificationPrompt: String
)

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String
)

data class CapturedFormPage(
    val id: String,
    val uriString: String,
    val isSample: Boolean = false,
    val width: Int = 0,
    val height: Int = 0
)

fun normalizeLabelText(raw: String): String {
    return raw
        .lowercase(Locale.ROOT)
        .replace(Regex("""[^a-z0-9\p{L}\s]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
}

fun sanitizeFieldId(raw: String, fallbackIndex: Int, usedIds: MutableSet<String>): String {
    val base = raw
        .lowercase(Locale.ROOT)
        .replace(Regex("""[^a-z0-9_]+"""), "_")
        .trim('_')
        .take(48)
        .ifBlank { "field_$fallbackIndex" }

    var candidate = base
    var suffix = 2
    while (candidate in usedIds) {
        candidate = "${base.take(42)}_$suffix"
        suffix++
    }
    usedIds.add(candidate)
    return candidate
}
