package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.example.ai.AnswerFormatValidator
import com.example.model.CapturedFormPage
import com.example.model.ChatMessage
import com.example.model.FormFieldItem
import com.example.model.FormSession
import com.example.model.OcrRegion
import com.example.model.SupportedLanguage
import com.example.ocr.CoordinateTransform
import com.example.ui.strings.AppStrings
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GuidedFillingScreen(
    session: FormSession?,
    fields: List<FormFieldItem>,
    capturedPages: List<CapturedFormPage>,
    ocrRegions: List<OcrRegion>,
    activeFieldId: String?,
    currentFieldIndex: Int,
    language: SupportedLanguage,
    slowSpeech: Boolean,
    isRecording: Boolean,
    isTranscribing: Boolean,
    pendingAnswer: String,
    pendingValidation: AnswerFormatValidator.ValidationFeedback?,
    voiceError: String?,
    showExplanation: Boolean,
    chatMessages: List<ChatMessage>,
    isChatStreaming: Boolean,
    onSelectLanguage: (SupportedLanguage) -> Unit,
    onToggleSlowSpeech: () -> Unit,
    onRepeatQuestion: () -> Unit,
    onToggleExplain: () -> Unit,
    onToggleRecording: () -> Unit,
    onUpdateDraftAnswer: (String, String) -> Unit,
    onClearDraft: () -> Unit,
    onConfirmAnswer: () -> Unit,
    onSkipField: () -> Unit,
    onPreviousField: () -> Unit,
    onSelectFieldById: (String) -> Unit,
    onAdjustFieldLocation: (Float, Float) -> Unit,
    onOpenReview: () -> Unit,
    onPauseSession: () -> Unit,
    onSendChatMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val strings = AppStrings.get(language)
    val activeField = remember(fields, activeFieldId, currentFieldIndex) {
        activeFieldId?.let { id -> fields.firstOrNull { it.effectiveFieldId == id } }
            ?: fields.getOrNull(currentFieldIndex)
    }
    val resolvedIndex = remember(fields, activeField, currentFieldIndex) {
        if (activeField != null) {
            fields.indexOfFirst { it.effectiveFieldId == activeField.effectiveFieldId }
                .takeIf { it >= 0 } ?: currentFieldIndex
        } else currentFieldIndex
    }

    var showTypeInput by remember { mutableStateOf(false) }
    var showChatSheet by remember { mutableStateOf(false) }
    var chatInput by remember { mutableStateOf("") }
    var debugMode by remember { mutableStateOf(false) }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            onToggleRecording()
        }
    }

    BackHandler {
        onPauseSession()
    }

    LaunchedEffect(activeField?.effectiveFieldId) {
        if (activeField != null) {
            onRepeatQuestion()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text(
                            text = session?.formTitle ?: strings.guidedTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1
                        )
                        if (fields.isNotEmpty()) {
                            Text(
                                text = "${strings.fieldProgressLabel} ${resolvedIndex + 1} / ${fields.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { debugMode = !debugMode },
                        modifier = Modifier.testTag("toggle_debug_mode_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BugReport,
                            contentDescription = "Toggle debug overlay",
                            tint = if (debugMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = onOpenReview,
                        modifier = Modifier.testTag("open_review_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.reviewForm)
                    }
                    IconButton(
                        onClick = onPauseSession,
                        modifier = Modifier.testTag("pause_session_button")
                    ) {
                        Icon(Icons.Filled.Pause, contentDescription = strings.pauseSession)
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Progress + live language switcher row
                if (fields.isNotEmpty()) {
                    val progress = (fields.count { it.status == "confirmed" }.toFloat() / fields.size.toFloat())
                        .coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { progress },
                        color = MaterialTheme.colorScheme.tertiary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SupportedLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = lang == language,
                            onClick = { onSelectLanguage(lang) },
                            label = { Text(lang.nativeLabel) },
                            modifier = Modifier.testTag("guided_lang_${lang.code}")
                        )
                    }
                }

                // Visual Form Highlighter (Exact ContentScale.Fit Mapping + OCR Grounded Highlight + Debug Mode)
                if (activeField != null) {
                    val pageIdx = activeField.pageIndex.toInt()
                    val matchedPage = capturedPages.getOrNull(pageIdx) ?: capturedPages.firstOrNull()
                    val pageOcrRegions = remember(ocrRegions, pageIdx) {
                        ocrRegions.filter { it.pageIndex == pageIdx }
                    }
                    key(activeField.effectiveFieldId) {
                        FormHighlightPreviewCard(
                            page = matchedPage,
                            activeField = activeField,
                            allFields = fields,
                            pageOcrRegions = pageOcrRegions,
                            language = language,
                            debugMode = debugMode,
                            uncertainWarningText = strings.uncertainLocationWarning,
                            whereToWriteTitle = strings.whereToWriteTitle,
                            onSelectFieldById = onSelectFieldById,
                            onAdjustFieldLocation = onAdjustFieldLocation
                        )
                    }

                    // One-Question-at-a-Time Card
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = activeField.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                                val displayStatus = activeField.displayStatus(activeField.effectiveFieldId)
                                Surface(
                                    color = when (displayStatus) {
                                        "confirmed" -> MaterialTheme.colorScheme.tertiaryContainer
                                        "skipped" -> MaterialTheme.colorScheme.surfaceVariant
                                        "uncertain" -> MaterialTheme.colorScheme.secondaryContainer
                                        "active" -> MaterialTheme.colorScheme.primaryContainer
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = displayStatus.uppercase(),
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Text(
                                text = activeField.questionFor(language),
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            // Voice & Explanation Controls
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AssistChip(
                                    onClick = onRepeatQuestion,
                                    label = { Text(strings.repeatQuestion) },
                                    leadingIcon = { Icon(Icons.Filled.Replay, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    modifier = Modifier.testTag("repeat_question_button")
                                )
                                AssistChip(
                                    onClick = onToggleSlowSpeech,
                                    label = { Text(if (slowSpeech) strings.normalSpeed else strings.speakSlower) },
                                    leadingIcon = { Icon(Icons.Filled.SlowMotionVideo, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    modifier = Modifier.testTag("slow_speech_button")
                                )
                                AssistChip(
                                    onClick = onToggleExplain,
                                    label = { Text(strings.explainField) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    modifier = Modifier.testTag("explain_field_button")
                                )
                                AssistChip(
                                    onClick = { showChatSheet = true },
                                    label = { Text(strings.askSahayChat) },
                                    leadingIcon = { Icon(Icons.Filled.Forum, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    modifier = Modifier.testTag("open_chat_button")
                                )
                            }

                            AnimatedVisibility(visible = showExplanation) {
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = activeField.explanationFor(language),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(14.dp)
                                    )
                                }
                            }

                            // Big Accessible Voice Recording Button
                            Button(
                                onClick = {
                                    if (!hasMicPermission) {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    } else {
                                        onToggleRecording()
                                    }
                                },
                                enabled = !isTranscribing,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(64.dp)
                                    .testTag("voice_record_button")
                            ) {
                                when {
                                    isTranscribing -> {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            color = Color.White,
                                            strokeWidth = 2.5.dp
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(strings.transcribingVoice, style = MaterialTheme.typography.labelLarge)
                                    }

                                    isRecording -> {
                                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(26.dp))
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(strings.tapToStop, style = MaterialTheme.typography.labelLarge)
                                    }

                                    else -> {
                                        Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(26.dp))
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(strings.tapToSpeak, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }

                            if (!hasMicPermission) {
                                TextButton(
                                    onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                    modifier = Modifier.testTag("grant_mic_button")
                                ) {
                                    Text(strings.grantMicPermission)
                                }
                            }

                            TextButton(
                                onClick = { showTypeInput = !showTypeInput },
                                modifier = Modifier.testTag("toggle_type_input_button")
                            ) {
                                Icon(Icons.Filled.Keyboard, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.typeInstead)
                            }

                            AnimatedVisibility(visible = showTypeInput || pendingAnswer.isNotBlank()) {
                                OutlinedTextField(
                                    value = pendingAnswer,
                                    onValueChange = { onUpdateDraftAnswer(it, activeField.fieldType) },
                                    label = { Text(strings.typeYourAnswerHint) },
                                    singleLine = activeField.fieldType != "address",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("typed_answer_input")
                                )
                            }

                            if (!voiceError.isNullOrBlank()) {
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = voiceError,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }

                            // Answer Confirmation Banner
                            if (pendingAnswer.isNotBlank()) {
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                                    ),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = strings.heardAnswerTitle,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                        Text(
                                            text = pendingAnswer,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                        if (pendingValidation != null && !pendingValidation.valid) {
                                            Text(
                                                text = pendingValidation.messageFor(language),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Button(
                                                onClick = onConfirmAnswer,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                                ),
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(50.dp)
                                                    .testTag("confirm_answer_button")
                                            ) {
                                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(strings.confirmCorrect)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    showTypeInput = true
                                                    onClearDraft()
                                                },
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(50.dp)
                                                    .testTag("edit_retry_answer_button")
                                            ) {
                                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(strings.correctAnswer)
                                            }
                                        }
                                    }
                                }
                            }

                            // Navigation Row: Back / Skip
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                OutlinedButton(
                                    onClick = onPreviousField,
                                    enabled = resolvedIndex > 0,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("previous_field_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(strings.previousField)
                                }

                                OutlinedButton(
                                    onClick = onSkipField,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("skip_field_button")
                                ) {
                                    Text(strings.skipField)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showChatSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showChatSheet = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "${strings.askSahayChat} — ${activeField?.label ?: "VoiceSahay"}",
                    style = MaterialTheme.typography.titleLarge
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (chatMessages.isEmpty()) {
                        item {
                            Text(
                                text = strings.chatPlaceholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(chatMessages, key = { it.id }) { msg ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                            ) {
                                Surface(
                                    color = if (msg.isUser) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.widthIn(max = 300.dp)
                                ) {
                                    Text(
                                        text = msg.text,
                                        color = if (msg.isUser) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = chatInput,
                        onValueChange = { chatInput = it },
                        placeholder = { Text(strings.chatPlaceholder) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_input_field")
                    )
                    IconButton(
                        onClick = {
                            val text = chatInput
                            chatInput = ""
                            onSendChatMessage(text)
                        },
                        enabled = chatInput.isNotBlank() && !isChatStreaming,
                        modifier = Modifier
                            .size(52.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                            .testTag("send_chat_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = strings.send,
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun FormHighlightPreviewCard(
    page: CapturedFormPage?,
    activeField: FormFieldItem,
    allFields: List<FormFieldItem>,
    pageOcrRegions: List<OcrRegion>,
    language: SupportedLanguage,
    debugMode: Boolean,
    uncertainWarningText: String,
    whereToWriteTitle: String,
    onSelectFieldById: (String) -> Unit,
    onAdjustFieldLocation: (Float, Float) -> Unit
) {
    val activeFieldId = activeField.effectiveFieldId
    var scale by remember(activeFieldId) { mutableFloatStateOf(1f) }
    var offsetX by remember(activeFieldId) { mutableFloatStateOf(0f) }
    var offsetY by remember(activeFieldId) { mutableFloatStateOf(0f) }
    var tapToPlaceMode by remember(activeFieldId) { mutableStateOf(false) }

    var intrinsicWidth by remember(page?.uriString) {
        mutableIntStateOf(
            when {
                (page?.width ?: 0) > 0 -> page!!.width
                activeField.sourceImageWidth > 0 -> activeField.sourceImageWidth.toInt()
                else -> 0
            }
        )
    }
    var intrinsicHeight by remember(page?.uriString) {
        mutableIntStateOf(
            when {
                (page?.height ?: 0) > 0 -> page!!.height
                activeField.sourceImageHeight > 0 -> activeField.sourceImageHeight.toInt()
                else -> 0
            }
        )
    }

    val isConfidentLocation = activeField.hasReliableLocation()
    val highlightColor = if (isConfidentLocation) Color(0xFFE06D1F) else Color(0xFFF59E0B)

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ZoomIn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = whereToWriteTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { tapToPlaceMode = !tapToPlaceMode },
                        modifier = Modifier.testTag("adjust_highlight_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.EditLocationAlt,
                            contentDescription = "Tap form to adjust field box",
                            tint = if (tapToPlaceMode) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        },
                        modifier = Modifier.testTag("reset_zoom_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reset zoom")
                    }
                }
            }

            if (tapToPlaceMode) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tap directly on the form where you write \"${activeField.label}\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            var lastFittedWidth by remember { mutableFloatStateOf(0f) }
            var lastFittedHeight by remember { mutableFloatStateOf(0f) }
            var lastFittedLeft by remember { mutableFloatStateOf(0f) }
            var lastFittedTop by remember { mutableFloatStateOf(0f) }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 250.dp, max = 360.dp)
                    .height(320.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF14181D))
                    .pointerInput(activeFieldId, tapToPlaceMode) {
                        if (tapToPlaceMode) {
                            detectTapGestures { tapOffset ->
                                val fitted = CoordinateTransform.computeFittedImageRect(
                                    containerWidth = size.width.toFloat(),
                                    containerHeight = size.height.toFloat(),
                                    imageWidth = intrinsicWidth,
                                    imageHeight = intrinsicHeight
                                )
                                val normPoint = CoordinateTransform.displayTapToNormalizedPoint(
                                    tapX = tapOffset.x,
                                    tapY = tapOffset.y,
                                    containerWidth = size.width.toFloat(),
                                    containerHeight = size.height.toFloat(),
                                    fittedRect = fitted,
                                    zoomScale = scale,
                                    panOffsetX = offsetX,
                                    panOffsetY = offsetY
                                )
                                if (normPoint != null) {
                                    tapToPlaceMode = false
                                    onAdjustFieldLocation(normPoint.first, normPoint.second)
                                }
                            }
                        } else {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 3.5f)
                                if (scale > 1f) {
                                    offsetX += pan.x
                                    offsetY += pan.y
                                } else {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY
                        )
                ) {
                    if (page?.uriString != null) {
                        AsyncImage(
                            model = page.uriString,
                            contentDescription = "Photographed form with highlighted field ${activeField.label}",
                            contentScale = ContentScale.Fit,
                            onSuccess = { success ->
                                val drawable = success.result.drawable
                                if (drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
                                    intrinsicWidth = drawable.intrinsicWidth
                                    intrinsicHeight = drawable.intrinsicHeight
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("form_highlight_canvas")
                    ) {
                        val fitted = CoordinateTransform.computeFittedImageRect(
                            containerWidth = size.width,
                            containerHeight = size.height,
                            imageWidth = intrinsicWidth,
                            imageHeight = intrinsicHeight
                        )
                        lastFittedLeft = fitted.left
                        lastFittedTop = fitted.top
                        lastFittedWidth = fitted.width
                        lastFittedHeight = fitted.height

                        // Debug Mode: render all OCR-detected boxes in cyan
                        if (debugMode) {
                            pageOcrRegions.forEach { ocr ->
                                val ocrRect = CoordinateTransform.normalizedToDisplayRect(ocr.box, fitted)
                                drawRect(
                                    color = Color(0xFF06B6D4).copy(alpha = 0.8f),
                                    topLeft = Offset(ocrRect.left, ocrRect.top),
                                    size = Size(ocrRect.width.coerceAtLeast(2f), ocrRect.height.coerceAtLeast(2f)),
                                    style = Stroke(width = 2f)
                                )
                            }
                        }

                        // Highlight ONLY the active field when confidence & bounds are reliable
                        val box = activeField.boundingBox
                        if (!box.isEmpty && isConfidentLocation) {
                            val displayRect = CoordinateTransform.normalizedToDisplayRect(box, fitted)
                            val boxW = displayRect.width.coerceAtLeast(14f)
                            val boxH = displayRect.height.coerceAtLeast(12f)
                            drawRect(
                                color = highlightColor.copy(alpha = 0.24f),
                                topLeft = Offset(displayRect.left, displayRect.top),
                                size = Size(boxW, boxH)
                            )
                            drawRect(
                                color = highlightColor,
                                topLeft = Offset(displayRect.left, displayRect.top),
                                size = Size(boxW, boxH),
                                style = Stroke(width = 5f)
                            )
                        } else if (!box.isEmpty && debugMode) {
                            // In Debug Mode only, show low-confidence box with dashed amber outline
                            val displayRect = CoordinateTransform.normalizedToDisplayRect(box, fitted)
                            drawRect(
                                color = Color(0xFFF59E0B),
                                topLeft = Offset(displayRect.left, displayRect.top),
                                size = Size(displayRect.width.coerceAtLeast(10f), displayRect.height.coerceAtLeast(10f)),
                                style = Stroke(
                                    width = 3f,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                                )
                            )
                        }
                    }
                }
            }

            if (!isConfidentLocation) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("uncertain_field_location_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Field location uncertain.",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = activeField.uncertaintyReason.ifBlank { uncertainWarningText },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        TextButton(onClick = { tapToPlaceMode = true }) {
                            Text("Mark")
                        }
                    }
                }
            }

            val guidance = activeField.writingGuidanceFor(language)
            if (guidance.isNotBlank()) {
                Text(
                    text = guidance,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (debugMode) {
                val box = activeField.boundingBox
                Surface(
                    color = Color(0xFF0F172A),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("debug_mode_panel")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "DEBUG INSPECTOR",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF38BDF8),
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "activeFieldId: ${activeField.effectiveFieldId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "activeQuestion: ${activeField.questionFor(language)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFE2E8F0),
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "ocrText: \"${activeField.ocrText.ifBlank { "none" }}\" | conf=${String.format(Locale.US, "%.2f", activeField.confidence)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFE2E8F0),
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "normBox: x=%.3f, y=%.3f, w=%.3f, h=%.3f",
                                box.x, box.y, box.width, box.height
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFCD34D),
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "srcImg: ${intrinsicWidth}x${intrinsicHeight} | fitted: ${lastFittedWidth.toInt()}x${lastFittedHeight.toInt()} @ (${lastFittedLeft.toInt()},${lastFittedTop.toInt()}) | zoom=${String.format(Locale.US, "%.2f", scale)}x",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8),
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "allFieldIds (${allFields.size}): ${allFields.joinToString(", ") { it.effectiveFieldId }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1),
                            fontFamily = FontFamily.Monospace
                        )
                        if (pageOcrRegions.isNotEmpty()) {
                            Text(
                                text = "ocrLines (${pageOcrRegions.size}): " +
                                    pageOcrRegions.take(8).joinToString(" | ") {
                                        String.format(Locale.US, "[%s] \"%s\" (%.2f,%.2f)", it.ocrId, it.text, it.box.x, it.box.y)
                                    },
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF67E8F9),
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            allFields.take(4).forEach { candidate ->
                                FilterChip(
                                    selected = candidate.effectiveFieldId == activeFieldId,
                                    onClick = { onSelectFieldById(candidate.effectiveFieldId) },
                                    label = { Text(candidate.effectiveFieldId) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
