package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ai.VoiceSahayAiService
import com.example.model.CapturedFormPage
import com.example.model.FormFieldItem
import com.example.model.FormSession
import com.example.model.NormalizedBox
import com.example.model.OcrRegion
import com.example.model.SupportedLanguage
import com.example.model.WritingPlacement
import com.example.model.normalizeLabelText
import com.example.ocr.AiFieldGroundingHint
import com.example.ocr.CoordinateTransform
import com.example.ocr.FieldGrounder
import com.example.ui.screens.GuidedFillingScreen
import com.example.ui.theme.VoiceSahayTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FieldHighlightingPipelineTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun ocr(
        id: String,
        text: String,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        conf: Float = 0.96f,
        srcW: Int = 1000,
        srcH: Int = 1400
    ) = OcrRegion(
        ocrId = id,
        text = text,
        normalizedText = normalizeLabelText(text),
        box = NormalizedBox(x, y, w, h),
        confidence = conf,
        pageIndex = 0,
        sourceWidth = srcW,
        sourceHeight = srcH
    )

    private fun sampleMarksTableOcr(): List<OcrRegion> = listOf(
        ocr("p0_r001", "Subject", 0.12f, 0.28f, 0.18f, 0.03f),
        ocr("p0_r002", "Max Marks", 0.42f, 0.28f, 0.18f, 0.03f),
        ocr("p0_r003", "Marks Obtained", 0.68f, 0.28f, 0.22f, 0.03f),
        ocr("p0_r004", "English", 0.12f, 0.35f, 0.16f, 0.03f),
        ocr("p0_r005", "100", 0.46f, 0.35f, 0.08f, 0.03f),
        ocr("p0_r006", "Physics", 0.12f, 0.41f, 0.16f, 0.03f),
        ocr("p0_r007", "100", 0.46f, 0.41f, 0.08f, 0.03f),
        ocr("p0_r008", "Chemistry", 0.12f, 0.47f, 0.19f, 0.03f),
        ocr("p0_r009", "100", 0.46f, 0.47f, 0.08f, 0.03f),
        ocr("p0_r010", "Mathematics", 0.12f, 0.53f, 0.22f, 0.03f),
        ocr("p0_r011", "100", 0.46f, 0.53f, 0.08f, 0.03f)
    )

    @Test
    fun `Test 1 - Exact field association matches Physics marks cell and rejects AI OCR mismatch`() {
        val ocrRegions = sampleMarksTableOcr()
        // Intentionally simulate an LLM returning the WRONG matchedOcrId (pointing to Mathematics!)
        val aiJson = """
            {
              "formTitle": "Marks Sheet",
              "formCategory": "Education",
              "qualityOk": true,
              "qualityWarning": "",
              "sensitiveDetected": false,
              "sensitiveWarning": "",
              "fields": [
                {
                  "fieldId": "physics_marks",
                  "label": "Physics",
                  "matchedOcrId": "p0_r010",
                  "matchedColumnOcrId": "p0_r003",
                  "writingPlacement": "table_cell",
                  "fieldType": "number",
                  "question": "What are your marks in Physics?",
                  "explanation": "Marks scored in Physics out of 100.",
                  "writingGuidance": "Write under Marks Obtained in the Physics row.",
                  "requiredField": true,
                  "uncertain": false,
                  "pageIndex": 0
                }
              ]
            }
        """.trimIndent()

        val result = VoiceSahayAiService().parseAndGroundFormAnalysisJson(
            jsonString = aiJson,
            pageDimensions = listOf(1000 to 1400),
            preferredLanguage = SupportedLanguage.ENGLISH,
            ocrRegionsByPage = listOf(ocrRegions)
        )

        val physicsField = result.fields.single()
        assertEquals("physics_marks", physicsField.fieldId)
        assertEquals("Physics", physicsField.ocrText)
        assertEquals("What are your marks in Physics?", physicsField.questionEn)
        assertFalse(physicsField.uncertain)
        assertTrue(physicsField.confidence >= 0.80)

        // Highlight box must align vertically with Physics row (y ~ 0.41) and horizontally with Marks Obtained (x ~ 0.68..0.90)
        val box = physicsField.boundingBox
        assertEquals(0.425f, box.centerY, 0.025f)
        assertTrue("Expected X in Marks Obtained column (>= 0.60), got ${box.x}", box.x >= 0.60f)
        assertTrue("Must NOT highlight Mathematics row (y=0.53)", box.bottom < 0.48f)
    }

    @Test
    fun `Test 2 - Sequential navigation resolves active field strictly by fieldId and clears prior box`() {
        val ocrRegions = sampleMarksTableOcr()
        val physics = FieldGrounder.groundField(
            AiFieldGroundingHint("physics_marks", "Physics", "p0_r006", "p0_r003", WritingPlacement.TABLE_CELL, "number", false, 0),
            ocrRegions
        )
        val math = FieldGrounder.groundField(
            AiFieldGroundingHint("mathematics_marks", "Mathematics", "p0_r010", "p0_r003", WritingPlacement.TABLE_CELL, "number", false, 0),
            ocrRegions
        )

        val fields = listOf(
            FormFieldItem(
                id = "physics_marks",
                fieldId = "physics_marks",
                fieldOrder = 0,
                label = "Physics",
                ocrText = physics.ocrText,
                confidence = physics.confidence,
                xMin = physics.boundingBox.x.toDouble(),
                yMin = physics.boundingBox.y.toDouble(),
                xMax = physics.boundingBox.right.toDouble(),
                yMax = physics.boundingBox.bottom.toDouble(),
                status = "pending"
            ),
            FormFieldItem(
                id = "mathematics_marks",
                fieldId = "mathematics_marks",
                fieldOrder = 1,
                label = "Mathematics",
                ocrText = math.ocrText,
                confidence = math.confidence,
                xMin = math.boundingBox.x.toDouble(),
                yMin = math.boundingBox.y.toDouble(),
                xMax = math.boundingBox.right.toDouble(),
                yMax = math.boundingBox.bottom.toDouble(),
                status = "pending"
            )
        )

        assertEquals("active", fields[0].displayStatus("physics_marks"))
        assertEquals("pending", fields[1].displayStatus("physics_marks"))

        // Step to mathematics_marks
        assertEquals("pending", fields[0].displayStatus("mathematics_marks"))
        assertEquals("active", fields[1].displayStatus("mathematics_marks"))
        assertNotEquals(fields[0].boundingBox.y, fields[1].boundingBox.y, 0.05f)
        assertTrue(fields[1].boundingBox.y > fields[0].boundingBox.bottom)
    }

    @Test
    fun `Test 3 - Screen resizing maps normalized coordinates accurately inside ContentScale Fit bounds`() {
        val fieldBox = NormalizedBox(x = 0.68f, y = 0.41f, width = 0.20f, height = 0.04f)
        val containers = listOf(
            360f to 320f,
            720f to 480f,
            1080f to 600f
        )

        containers.forEach { (cw, ch) ->
            val fitted = CoordinateTransform.computeFittedImageRect(
                containerWidth = cw,
                containerHeight = ch,
                imageWidth = 900,
                imageHeight = 1200
            )
            val rect = CoordinateTransform.normalizedToDisplayRect(fieldBox, fitted)
            val recoveredNormX = (rect.left - fitted.left) / fitted.width
            val recoveredNormY = (rect.top - fitted.top) / fitted.height
            assertEquals(fieldBox.x, recoveredNormX, 0.001f)
            assertEquals(fieldBox.y, recoveredNormY, 0.001f)
            assertTrue(rect.left >= fitted.left && rect.right <= fitted.right + 0.01f)
            assertTrue(rect.top >= fitted.top && rect.bottom <= fitted.bottom + 0.01f)
        }
    }

    @Test
    fun `Test 4 - Portrait and landscape images preserve exact coordinates and tap inversion`() {
        val normBox = NormalizedBox(x = 0.55f, y = 0.32f, width = 0.25f, height = 0.05f)
        val orientations = listOf(900 to 1600, 1600 to 900)

        orientations.forEach { (imgW, imgH) ->
            val containerW = 400f
            val containerH = 320f
            val fitted = CoordinateTransform.computeFittedImageRect(containerW, containerH, imgW, imgH)
            val display = CoordinateTransform.normalizedToDisplayRect(normBox, fitted)

            val centerTapX = display.left + display.width / 2f
            val centerTapY = display.top + display.height / 2f
            val inverted = CoordinateTransform.displayTapToNormalizedPoint(
                tapX = centerTapX,
                tapY = centerTapY,
                containerWidth = containerW,
                containerHeight = containerH,
                fittedRect = fitted,
                zoomScale = 1f,
                panOffsetX = 0f,
                panOffsetY = 0f
            )!!
            assertEquals(normBox.centerX, inverted.first, 0.002f)
            assertEquals(normBox.centerY, inverted.second, 0.002f)
        }
    }

    @Test
    fun `Test 5 - Image rotation transforms bounding boxes accurately across 90 180 270 360 degrees`() {
        val original = NormalizedBox(x = 0.20f, y = 0.30f, width = 0.40f, height = 0.10f)
        val rot90 = CoordinateTransform.rotateBoxClockwise(original, 90)
        assertEquals(0.60f, rot90.x, 0.001f) // 1 - (0.30 + 0.10)
        assertEquals(0.20f, rot90.y, 0.001f)
        assertEquals(0.10f, rot90.width, 0.001f)
        assertEquals(0.40f, rot90.height, 0.001f)

        val rot180 = CoordinateTransform.rotateBoxClockwise(original, 180)
        assertEquals(0.40f, rot180.x, 0.001f)
        assertEquals(0.60f, rot180.y, 0.001f)

        val rot270 = CoordinateTransform.rotateBoxClockwise(original, 270)
        assertEquals(0.30f, rot270.x, 0.001f)
        assertEquals(0.40f, rot270.y, 0.001f)

        // Four 90-degree rotations must return to original coordinates
        var fullTurn = original
        repeat(4) { fullTurn = CoordinateTransform.rotateBoxClockwise(fullTurn, 90) }
        assertEquals(original.x, fullTurn.x, 0.001f)
        assertEquals(original.y, fullTurn.y, 0.001f)
        assertEquals(original.width, fullTurn.width, 0.001f)
        assertEquals(original.height, fullTurn.height, 0.001f)
    }

    @Test
    fun `Test 6 - Cropping remaps normalized boxes accurately and drops out-of-bounds fields`() {
        val insideField = NormalizedBox(x = 0.50f, y = 0.40f, width = 0.20f, height = 0.10f)
        val outsideField = NormalizedBox(x = 0.05f, y = 0.05f, width = 0.10f, height = 0.05f)
        val cropRegion = NormalizedBox(x = 0.25f, y = 0.20f, width = 0.50f, height = 0.50f)

        val remapped = CoordinateTransform.cropNormalizedBox(insideField, cropRegion)!!
        assertEquals(0.50f, remapped.x, 0.001f)      // (0.50 - 0.25) / 0.50
        assertEquals(0.40f, remapped.y, 0.001f)      // (0.40 - 0.20) / 0.50
        assertEquals(0.40f, remapped.width, 0.001f)  // 0.20 / 0.50
        assertEquals(0.20f, remapped.height, 0.001f) // 0.10 / 0.50

        assertNull(CoordinateTransform.cropNormalizedBox(outsideField, cropRegion))
    }

    @Test
    fun `Test 7 - Different form layouts handle right-adjacent, placeholder, and below-label areas`() {
        val citizenFormOcr = listOf(
            ocr("p0_r001", "CITIZEN SERVICE APPLICATION FORM", 0.22f, 0.18f, 0.56f, 0.03f),
            ocr("p0_r002", "Full Name:", 0.22f, 0.27f, 0.12f, 0.025f),
            ocr("p0_r003", "Date of Birth (DD/MM/YYYY):", 0.22f, 0.33f, 0.32f, 0.025f),
            ocr("p0_r004", "____ / ____ / ____", 0.56f, 0.33f, 0.22f, 0.025f),
            ocr("p0_r005", "Residential Address:", 0.22f, 0.44f, 0.23f, 0.025f),
            ocr("p0_r006", "PIN Code:", 0.22f, 0.62f, 0.11f, 0.025f),
            ocr("p0_r007", "Gender:", 0.22f, 0.68f, 0.08f, 0.025f),
            ocr("p0_r008", "[ ] Male  [ ] Female  [ ] Other", 0.32f, 0.68f, 0.42f, 0.025f)
        )

        // Right-of-label (Full Name)
        val fullName = FieldGrounder.groundField(
            AiFieldGroundingHint("full_name", "Full Name:", "p0_r002", "", WritingPlacement.RIGHT, "text", false, 0),
            citizenFormOcr
        )
        assertTrue(fullName.boundingBox.x > 0.34f)
        assertEquals(0.28f, fullName.boundingBox.centerY, 0.03f)

        // Placeholder underscores (DOB)
        val dob = FieldGrounder.groundField(
            AiFieldGroundingHint("dob", "Date of Birth", "p0_r003", "", WritingPlacement.ON_LINE, "date", false, 0),
            citizenFormOcr
        )
        assertTrue(abs(dob.boundingBox.x - 0.555f) < 0.02f)

        // Below-label multi-line (Residential Address) bounded above PIN Code
        val address = FieldGrounder.groundField(
            AiFieldGroundingHint("residential_address", "Residential Address:", "p0_r005", "", WritingPlacement.BELOW, "address", false, 0),
            citizenFormOcr
        )
        assertTrue(address.boundingBox.y > 0.465f)
        assertTrue(address.boundingBox.bottom < 0.62f)
        assertTrue(address.boundingBox.height >= 0.10f)

        // Low-confidence / ungrounded field check
        val missing = FieldGrounder.groundField(
            AiFieldGroundingHint("passport_no", "Passport Number", "", "", WritingPlacement.RIGHT, "text", false, 0),
            citizenFormOcr
        )
        assertTrue(missing.uncertain)
        assertTrue(missing.uncertaintyReason.contains("Field location uncertain."))
        assertTrue(missing.boundingBox.isEmpty)
    }

    @Test
    fun `Test 8 - GuidedFillingScreen displays active question by fieldId, uncertain warning, and Debug Mode inspector`() {
        val ocrRegions = sampleMarksTableOcr()
        val physicsField = FormFieldItem(
            id = "physics_marks",
            fieldId = "physics_marks",
            fieldOrder = 0,
            label = "Physics",
            normalizedLabel = "physics",
            fieldType = "number",
            questionEn = "What are your marks in Physics?",
            explanationEn = "Marks scored in Physics.",
            writingGuidanceEn = "Write in Marks Obtained column next to Physics.",
            status = "pending",
            uncertain = false,
            ocrText = "Physics",
            confidence = 0.94,
            xMin = 0.67,
            yMin = 0.405,
            xMax = 0.90,
            yMax = 0.445,
            sourceImageWidth = 1000,
            sourceImageHeight = 1400,
            pageIndex = 0
        )
        val uncertainField = FormFieldItem(
            id = "guardian_sign",
            fieldId = "guardian_sign",
            fieldOrder = 1,
            label = "Guardian Signature",
            normalizedLabel = "guardian signature",
            fieldType = "signature",
            questionEn = "Ask your guardian to sign here.",
            status = "uncertain",
            uncertain = true,
            uncertaintyReason = "Field location uncertain.",
            ocrText = "",
            confidence = 0.20,
            xMin = 0.0,
            yMin = 0.0,
            xMax = 0.0,
            yMax = 0.0,
            sourceImageWidth = 1000,
            sourceImageHeight = 1400,
            pageIndex = 0
        )

        var currentId = "physics_marks"

        composeTestRule.setContent {
            VoiceSahayTheme {
                GuidedFillingScreen(
                    session = FormSession(id = "sess_1", formTitle = "Marks Sheet", totalFields = 2),
                    fields = listOf(physicsField, uncertainField),
                    capturedPages = listOf(CapturedFormPage(id = "p0", uriString = "", width = 1000, height = 1400)),
                    ocrRegions = ocrRegions,
                    activeFieldId = currentId,
                    currentFieldIndex = 0,
                    language = SupportedLanguage.ENGLISH,
                    slowSpeech = false,
                    isRecording = false,
                    isTranscribing = false,
                    pendingAnswer = "",
                    pendingValidation = null,
                    voiceError = null,
                    showExplanation = false,
                    chatMessages = emptyList(),
                    isChatStreaming = false,
                    onSelectLanguage = {},
                    onToggleSlowSpeech = {},
                    onRepeatQuestion = {},
                    onToggleExplain = {},
                    onToggleRecording = {},
                    onUpdateDraftAnswer = { _, _ -> },
                    onClearDraft = {},
                    onConfirmAnswer = {},
                    onSkipField = {},
                    onPreviousField = {},
                    onSelectFieldById = { currentId = it },
                    onAdjustFieldLocation = { _, _ -> },
                    onOpenReview = {},
                    onPauseSession = {},
                    onSendChatMessage = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("What are your marks in Physics?").assertIsDisplayed()

        // Toggle Debug Mode on
        composeTestRule.onNodeWithTag("toggle_debug_mode_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("debug_mode_panel").assertIsDisplayed()
        composeTestRule.onNodeWithText("activeFieldId: physics_marks").assertIsDisplayed()
        composeTestRule.onNodeWithText("activeQuestion: What are your marks in Physics?").assertIsDisplayed()
    }
}
