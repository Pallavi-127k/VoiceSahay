package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.model.DetectedFieldDraft
import com.example.model.FormAnalysisResult
import com.example.model.FormFieldItem
import com.example.model.OcrRegion
import com.example.model.SupportedLanguage
import com.example.model.VoiceTranscriptionResult
import com.example.model.WritingPlacement
import com.example.model.normalizeLabelText
import com.example.model.sanitizeFieldId
import com.example.ocr.AiFieldGroundingHint
import com.example.ocr.FieldGrounder
import com.google.firebase.Firebase
import com.google.firebase.ai.Chat
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.Locale

private const val TAG = "VoiceSahayAI"

class VoiceSahayAiService {

    private val formAnalysisSchema = Schema.obj(
        properties = mapOf(
            "formTitle" to Schema.string(description = "Title or purpose of the physical form"),
            "formCategory" to Schema.string(description = "One of: Government, Banking, Hospital, Education, General"),
            "qualityOk" to Schema.boolean(description = "True if any form fields are readable"),
            "qualityWarning" to Schema.string(description = "Short warning if dark/blurry, or empty string"),
            "sensitiveDetected" to Schema.boolean(description = "True if form asks for Aadhaar, PAN, bank account, or medical IDs"),
            "sensitiveWarning" to Schema.string(description = "Short sensitive data notice, or empty string"),
            "fields" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "fieldId" to Schema.string(description = "Unique snake_case semantic ID (e.g. physics_marks, full_name)"),
                        "label" to Schema.string(description = "Exact printed field label on the form"),
                        "matchedOcrId" to Schema.string(description = "Exact ocrId from provided OCR inventory matching this label, or empty string"),
                        "matchedColumnOcrId" to Schema.string(description = "If in a table, exact ocrId of target answer column header, else empty string"),
                        "writingPlacement" to Schema.string(description = "One of: right, below, table_cell, on_line, checkbox"),
                        "fieldType" to Schema.string(description = "One of: text, date, phone, pincode, checkbox, signature, number, address"),
                        "question" to Schema.string(description = "Short friendly question in requested language (max 12 words)"),
                        "explanation" to Schema.string(description = "Brief plain explanation in requested language (max 12 words)"),
                        "writingGuidance" to Schema.string(description = "Where/how to write on paper in requested language (max 12 words)"),
                        "requiredField" to Schema.boolean(description = "Whether field appears required"),
                        "uncertain" to Schema.boolean(description = "True if label or answer area is unclear"),
                        "pageIndex" to Schema.integer(description = "Zero-based page index")
                    )
                ),
                description = "Up to 18 fillable form fields in top-to-bottom order"
            )
        )
    )

    private val transcriptionSchema = Schema.obj(
        properties = mapOf(
            "transcript" to Schema.string(description = "Verbatim speech transcript in the spoken language"),
            "extractedValue" to Schema.string(description = "Clean formatted value ready to write in the form field"),
            "uncertain" to Schema.boolean(description = "True if speech was noisy, incomplete, or ambiguous"),
            "clarificationPrompt" to Schema.string(description = "Polite short clarification request if uncertain; empty otherwise")
        )
    )

    private val formAnalyzerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = formAnalysisSchema
                temperature = 0.1f
            },
            systemInstruction = content {
                text(
                    "You are VoiceSahay, a document intelligence assistant for physical paper forms. " +
                        "Extract visible fillable fields accurately without inventing unseen fields. " +
                        "You are given the form image(s) AND a numbered OCR inventory with exact ocrId keys and normalized boxes. " +
                        "Link each field strictly to its matching label's `matchedOcrId` (and `matchedColumnOcrId` when filling a table cell). " +
                        "Choose `writingPlacement` accurately (`right`, `below`, `table_cell`, `on_line`, or `checkbox`). " +
                        "Set qualityOk=true whenever at least one form field is legible."
                )
            }
        )
    }

    private val transcriptionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = transcriptionSchema
                temperature = 0.1f
            }
        )
    }

    private val chatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            systemInstruction = content {
                text(
                    "You are VoiceSahay, a patient, warm civic-form assistant helping citizens understand physical paper forms. " +
                        "Answer in simple, respectful, everyday language without bureaucratic jargon. " +
                        "Never fabricate personal information, never make legal or eligibility promises, and remind users they are in control of what they write on paper."
                )
            }
        )
    }

    suspend fun analyzeFormImages(
        bitmaps: List<Bitmap>,
        preferredLanguage: SupportedLanguage,
        ocrRegionsByPage: List<List<OcrRegion>> = emptyList()
    ): FormAnalysisResult {
        require(bitmaps.isNotEmpty()) { "At least one form image is required." }
        val boundedBitmaps = bitmaps.take(4)
        val scaledBitmaps = withContext(Dispatchers.Default) {
            boundedBitmaps.map { scaleDownBitmap(it, maxDimension = 896) }
        }

        val ocrPromptSummary = buildString {
            boundedBitmaps.indices.forEach { pageIdx ->
                val regions = ocrRegionsByPage.getOrNull(pageIdx).orEmpty()
                appendLine("=== OCR Regions for Page $pageIdx (${boundedBitmaps[pageIdx].width}x${boundedBitmaps[pageIdx].height}) ===")
                if (regions.isEmpty()) {
                    appendLine("(No OCR text blocks recognized on this page; set uncertain=true if location cannot be confirmed.)")
                } else {
                    regions.take(90).forEach { r ->
                        appendLine(
                            String.format(
                                Locale.US,
                                "[%s] \"%s\" @ (x=%.3f, y=%.3f, w=%.3f, h=%.3f)",
                                r.ocrId,
                                r.text.replace("\"", "'"),
                                r.box.x,
                                r.box.y,
                                r.box.width,
                                r.box.height
                            )
                        )
                    }
                }
            }
        }

        val promptText = buildString {
            appendLine("Analyze the ${scaledBitmaps.size} physical form page image(s) together with their OCR regions below.")
            appendLine("Write `question`, `explanation`, and `writingGuidance` in ${preferredLanguage.englishLabel} (${preferredLanguage.code}), each concise (max 12 words).")
            appendLine("Assign each field a unique snake_case `fieldId`, exact `matchedOcrId` from the list below, optional `matchedColumnOcrId` for tables, and accurate `writingPlacement`.")
            appendLine("Extract up to 18 fillable fields in top-to-bottom order. Never request OTPs, PINs, or passwords.")
            appendLine()
            append(ocrPromptSummary)
        }

        Log.d(
            TAG,
            "Starting grounded form analysis: pages=${scaledBitmaps.size}, ocrRegions=${ocrRegionsByPage.sumOf { it.size }}, lang=${preferredLanguage.code}"
        )
        val response = withContext(Dispatchers.IO) {
            withTimeout(60_000L) {
                formAnalyzerModel.generateContent(
                    content {
                        text(promptText)
                        scaledBitmaps.forEach { bmp -> image(bmp) }
                    }
                )
            }
        }
        Log.d(TAG, "Form analysis model responded successfully")

        val rawText = response.text?.trim().orEmpty()
        if (rawText.isEmpty()) {
            throw IllegalStateException("AI service returned an empty response while analyzing the form.")
        }

        val jsonText = extractJsonObject(rawText)
        val pageDimensions = boundedBitmaps.map { it.width to it.height }
        return parseAndGroundFormAnalysisJson(
            jsonString = jsonText,
            pageDimensions = pageDimensions,
            preferredLanguage = preferredLanguage,
            ocrRegionsByPage = ocrRegionsByPage
        )
    }

    private fun extractJsonObject(raw: String): String {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        return if (start >= 0 && end > start) raw.substring(start, end + 1) else raw
    }

    suspend fun transcribeAnswerAudio(
        audioBytes: ByteArray,
        mimeType: String,
        activeField: FormFieldItem,
        language: SupportedLanguage
    ): VoiceTranscriptionResult {
        val prompt = """
            Listen carefully to the user's spoken answer for the form field "${activeField.label}" (field type: ${activeField.fieldType}).
            Expected language: ${language.englishLabel} (${language.code}), though the user may mix English digits or names.
            Transcribe verbatim into `transcript`.
            Format the clean value for writing on the form into `extractedValue` (for dates use DD/MM/YYYY if clear; for phone numbers extract 10 digits; for PIN codes extract 6 digits; for names use clean capitalization).
            If the audio is silent, noisy, cut off, or ambiguous, set `uncertain` to true and provide a gentle `clarificationPrompt` in ${language.englishLabel}.
            Never invent personal data that was not spoken.
        """.trimIndent()

        val response = withTimeout(45_000L) {
            transcriptionModel.generateContent(
                content {
                    inlineData(audioBytes, mimeType)
                    text(prompt)
                }
            )
        }

        val jsonText = response.text
            ?: throw IllegalStateException("AI service returned an empty transcription.")

        val json = JSONObject(jsonText)
        return VoiceTranscriptionResult(
            transcript = json.optString("transcript", "").trim(),
            extractedValue = json.optString("extractedValue", "").trim(),
            uncertain = json.optBoolean("uncertain", false),
            clarificationPrompt = json.optString("clarificationPrompt", "").trim()
        )
    }

    fun createFormChatSession(
        formTitle: String,
        fields: List<FormFieldItem>,
        language: SupportedLanguage
    ): Chat {
        val fieldSummary = fields.joinToString("\n") { field ->
            "- ${field.label} (${field.fieldType}): ${field.explanationFor(language)}"
        }
        return chatModel.startChat(
            history = listOf(
                content("user") {
                    text(
                        "I am filling out a physical form titled \"$formTitle\". " +
                            "My preferred language is ${language.englishLabel} (${language.nativeLabel}). " +
                            "Here are the detected fields:\n$fieldSummary"
                    )
                },
                content("model") {
                    text(language.sampleGreeting)
                }
            )
        )
    }

    fun sendChatMessageStream(
        chat: Chat,
        userMessage: String,
        activeField: FormFieldItem?,
        language: SupportedLanguage
    ): Flow<String> = flow {
        val contextPrefix = if (activeField != null) {
            "[Active field: ${activeField.label} | Type: ${activeField.fieldType} | Language: ${language.englishLabel}] "
        } else {
            "[Language: ${language.englishLabel}] "
        }
        val accumulated = StringBuilder()
        try {
            withTimeout(45_000L) {
                chat.sendMessageStream(contextPrefix + userMessage).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    if (piece.isNotEmpty()) {
                        accumulated.append(piece)
                        emit(accumulated.toString())
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Chat stream timed out", e)
            throw e
        } catch (e: CancellationException) {
            throw e
        }
    }

    internal fun parseAndGroundFormAnalysisJson(
        jsonString: String,
        pageDimensions: List<Pair<Int, Int>>,
        preferredLanguage: SupportedLanguage,
        ocrRegionsByPage: List<List<OcrRegion>>
    ): FormAnalysisResult {
        val root = JSONObject(jsonString)
        val formTitle = root.optString("formTitle", "Physical Application Form")
            .trim()
            .take(160)
            .ifBlank { "Physical Application Form" }
        val rawCategory = root.optString("formCategory", "General")
        val formCategory = if (rawCategory in setOf("Government", "Banking", "Hospital", "Education", "General")) {
            rawCategory
        } else {
            "General"
        }
        val qualityOk = root.optBoolean("qualityOk", true)
        val qualityWarning = root.optString("qualityWarning", "").trim()
        val sensitiveDetected = root.optBoolean("sensitiveDetected", false)
        val sensitiveWarning = root.optString("sensitiveWarning", "").trim()

        val pageCount = pageDimensions.size.coerceAtLeast(1)
        val fieldsArray = root.optJSONArray("fields")
        val drafts = mutableListOf<DetectedFieldDraft>()
        val usedFieldIds = mutableSetOf<String>()

        if (fieldsArray != null) {
            val count = minOf(fieldsArray.length(), 40)
            for (i in 0 until count) {
                val obj = fieldsArray.optJSONObject(i) ?: continue
                val rawType = obj.optString("fieldType", "text").lowercase().trim()
                val safeType = if (rawType in setOf("text", "date", "phone", "pincode", "checkbox", "signature", "number", "address")) {
                    rawType
                } else {
                    "text"
                }

                val label = obj.optString("label", "Field ${i + 1}").trim().take(160).ifBlank { "Field ${i + 1}" }
                val normalizedLabel = normalizeLabelText(label)
                val rawFieldId = obj.optString("fieldId", "").trim()
                    .ifBlank { normalizedLabel.replace(' ', '_') }
                val fieldId = sanitizeFieldId(rawFieldId, i, usedFieldIds)

                val pageIdx = obj.optInt("pageIndex", 0).coerceIn(0, pageCount - 1)
                val pageRegions = ocrRegionsByPage.getOrNull(pageIdx).orEmpty()
                val (srcW, srcH) = pageDimensions.getOrNull(pageIdx)
                    ?: (pageRegions.firstOrNull()?.let { it.sourceWidth to it.sourceHeight } ?: (0 to 0))

                val matchedOcrId = obj.optString("matchedOcrId", "").trim()
                val matchedColumnOcrId = obj.optString("matchedColumnOcrId", "").trim()
                val placement = WritingPlacement.fromRaw(obj.optString("writingPlacement", "right"))
                val aiUncertain = obj.optBoolean("uncertain", false)

                val grounded = FieldGrounder.groundField(
                    hint = AiFieldGroundingHint(
                        fieldId = fieldId,
                        label = label,
                        matchedOcrId = matchedOcrId,
                        matchedColumnOcrId = matchedColumnOcrId,
                        writingPlacement = placement,
                        fieldType = safeType,
                        aiUncertain = aiUncertain,
                        pageIndex = pageIdx
                    ),
                    pageOcrRegions = pageRegions
                )

                val question = obj.optString("question", "").trim().take(400).ifBlank { label }
                val explanation = obj.optString("explanation", "").trim().take(600)
                val writingGuidance = obj.optString("writingGuidance", "").trim().take(400)

                drafts.add(
                    DetectedFieldDraft(
                        fieldId = fieldId,
                        fieldOrder = i,
                        label = label,
                        normalizedLabel = normalizedLabel,
                        fieldType = safeType,
                        questionEn = if (preferredLanguage == SupportedLanguage.ENGLISH) question else label,
                        questionHi = if (preferredLanguage == SupportedLanguage.HINDI) question else "",
                        questionKn = if (preferredLanguage == SupportedLanguage.KANNADA) question else "",
                        explanationEn = if (preferredLanguage == SupportedLanguage.ENGLISH) explanation else explanation,
                        explanationHi = if (preferredLanguage == SupportedLanguage.HINDI) explanation else "",
                        explanationKn = if (preferredLanguage == SupportedLanguage.KANNADA) explanation else "",
                        writingGuidanceEn = if (preferredLanguage == SupportedLanguage.ENGLISH) writingGuidance else writingGuidance,
                        writingGuidanceHi = if (preferredLanguage == SupportedLanguage.HINDI) writingGuidance else "",
                        writingGuidanceKn = if (preferredLanguage == SupportedLanguage.KANNADA) writingGuidance else "",
                        requiredField = obj.optBoolean("requiredField", true),
                        uncertain = grounded.uncertain,
                        uncertaintyReason = grounded.uncertaintyReason,
                        ocrText = grounded.ocrText,
                        confidence = grounded.confidence,
                        xMin = grounded.boundingBox.x.toDouble(),
                        yMin = grounded.boundingBox.y.toDouble(),
                        xMax = grounded.boundingBox.right.toDouble(),
                        yMax = grounded.boundingBox.bottom.toDouble(),
                        sourceImageWidth = srcW,
                        sourceImageHeight = srcH,
                        pageIndex = pageIdx
                    )
                )
            }
        }

        return FormAnalysisResult(
            formTitle = formTitle,
            formCategory = formCategory,
            qualityOk = qualityOk,
            qualityWarning = qualityWarning,
            sensitiveDetected = sensitiveDetected,
            sensitiveWarning = sensitiveWarning,
            fields = drafts,
            ocrRegions = ocrRegionsByPage.flatten()
        )
    }

    private fun scaleDownBitmap(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= maxDimension && height <= maxDimension) return bitmap
        val ratio = width.toFloat() / height.toFloat()
        val targetWidth: Int
        val targetHeight: Int
        if (width >= height) {
            targetWidth = maxDimension
            targetHeight = (maxDimension / ratio).toInt().coerceAtLeast(1)
        } else {
            targetHeight = maxDimension
            targetWidth = (maxDimension * ratio).toInt().coerceAtLeast(1)
        }
        return Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
    }
}

object AnswerFormatValidator {

    data class ValidationFeedback(
        val valid: Boolean,
        val normalizedValue: String,
        val messageEn: String,
        val messageHi: String,
        val messageKn: String
    ) {
        fun messageFor(language: SupportedLanguage): String = when (language) {
            SupportedLanguage.KANNADA -> messageKn
            SupportedLanguage.HINDI -> messageHi
            SupportedLanguage.ENGLISH -> messageEn
        }
    }

    fun validate(fieldType: String, rawValue: String): ValidationFeedback {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty()) {
            return ValidationFeedback(
                valid = false,
                normalizedValue = "",
                messageEn = "Please speak or type an answer before confirming.",
                messageHi = "पुष्टि करने से पहले कृपया उत्तर बोलें या टाइप करें।",
                messageKn = "ದೃಢೀಕರಿಸುವ ಮೊದಲು ದಯವಿಟ್ಟು ಉತ್ತರವನ್ನು ಹೇಳಿ ಅಥವಾ ಟೈಪ್ ಮಾಡಿ."
            )
        }

        return when (fieldType) {
            "phone" -> {
                val digits = trimmed.filter { it.isDigit() }.let {
                    if (it.length == 12 && it.startsWith("91")) it.drop(2)
                    else if (it.length == 11 && it.startsWith("0")) it.drop(1)
                    else it
                }
                if (digits.length == 10 && digits.first() in '6'..'9') {
                    ValidationFeedback(true, digits, "", "", "")
                } else {
                    ValidationFeedback(
                        valid = false,
                        normalizedValue = trimmed,
                        messageEn = "Phone number should be 10 digits (starting with 6-9). You can correct it or confirm anyway.",
                        messageHi = "फ़ोन नंबर 10 अंकों का होना चाहिए (6-9 से शुरू)। आप इसे सुधार सकते हैं।",
                        messageKn = "ಮೊಬೈಲ್ ಸಂಖ್ಯೆ 10 ಅಂಕಿಗಳಿರಬೇಕು (6-9 ರಿಂದ ಪ್ರಾರಂಭ). ನೀವು ಸರಿಪಡಿಸಬಹುದು."
                    )
                }
            }

            "pincode" -> {
                val digits = trimmed.filter { it.isDigit() }
                if (digits.length == 6 && digits.first() != '0') {
                    ValidationFeedback(true, digits, "", "", "")
                } else {
                    ValidationFeedback(
                        valid = false,
                        normalizedValue = trimmed,
                        messageEn = "PIN code should be 6 digits (e.g., 560001). Please double-check.",
                        messageHi = "पिन कोड 6 अंकों का होना चाहिए (जैसे 110001)। कृपया जांचें।",
                        messageKn = "ಪಿನ್ ಕೋಡ್ 6 ಅಂಕಿಗಳಿರಬೇಕು (ಉದಾ: 560001). ದಯವಿಟ್ಟು ಪರಿಶೀಲಿಸಿ."
                    )
                }
            }

            "date" -> {
                val dateRegex = Regex("""^\d{1,2}[/\-.]\d{1,2}[/\-.]\d{2,4}$""")
                if (dateRegex.matches(trimmed)) {
                    val normalized = trimmed.replace('-', '/').replace('.', '/')
                    ValidationFeedback(true, normalized, "", "", "")
                } else {
                    ValidationFeedback(
                        valid = false,
                        normalizedValue = trimmed,
                        messageEn = "Date usually follows DD/MM/YYYY format (e.g., 15/08/1995). You can edit if needed.",
                        messageHi = "तारीख आमतौर पर DD/MM/YYYY प्रारूप में होती है (जैसे 15/08/1995)।",
                        messageKn = "ದಿನಾಂಕವು ಸಾಮಾನ್ಯವಾಗಿ DD/MM/YYYY ರೂಪದಲ್ಲಿರುತ್ತದೆ (ಉದಾ: 15/08/1995)."
                    )
                }
            }

            else -> ValidationFeedback(true, trimmed, "", "", "")
        }
    }
}
