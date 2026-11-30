package com.example.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.ai.AnswerFormatValidator
import com.example.ai.VoiceSahayAiService
import com.example.audio.AudioCaptureManager
import com.example.audio.SpeechEngine
import com.example.data.FirestoreSessionRepository
import com.example.model.CapturedFormPage
import com.example.model.ChatMessage
import com.example.model.FormAnalysisResult
import com.example.model.FormFieldItem
import com.example.model.FormSession
import com.example.model.NormalizedBox
import com.example.model.OcrRegion
import com.example.model.SupportedLanguage
import com.example.model.UiState
import com.example.ocr.FormOcrEngine
import com.example.ocr.MlKitFormOcrEngine
import com.google.firebase.ai.Chat
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private const val TAG = "VoiceSahayVM"

class VoiceSahayViewModel(
    private val repository: FirestoreSessionRepository,
    private val aiService: VoiceSahayAiService,
    private val speechEngine: SpeechEngine,
    private val audioCaptureManager: AudioCaptureManager,
    private val currentUserId: String,
    private val userEmail: String?,
    private val userDisplayName: String?,
    private val ocrEngine: FormOcrEngine = MlKitFormOcrEngine()
) : ViewModel() {

    private val _selectedLanguage = MutableStateFlow(SupportedLanguage.KANNADA)
    val selectedLanguage: StateFlow<SupportedLanguage> = _selectedLanguage.asStateFlow()

    private val _slowSpeech = MutableStateFlow(false)
    val slowSpeech: StateFlow<Boolean> = _slowSpeech.asStateFlow()

    val isSpeaking: StateFlow<Boolean> = speechEngine.isSpeaking

    val sessionsState: StateFlow<UiState<List<FormSession>>> = repository.observeSessions(currentUserId)
        .map<List<FormSession>, UiState<List<FormSession>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing sessions", rootError)
            emit(UiState.Error(rootError.message ?: "Failed to load sessions"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeSession: StateFlow<FormSession?> = _activeSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null)
            else repository.observeSession(currentUserId, sid).catch { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed observing active session $sid", e)
                emit(null)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeFields: StateFlow<List<FormFieldItem>> = _activeSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(emptyList())
            else repository.observeFields(currentUserId, sid).catch { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed observing fields for $sid", e)
                emit(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _capturedPages = MutableStateFlow<List<CapturedFormPage>>(emptyList())
    val capturedPages: StateFlow<List<CapturedFormPage>> = _capturedPages.asStateFlow()

    private val _ocrRegions = MutableStateFlow<List<OcrRegion>>(emptyList())
    val ocrRegions: StateFlow<List<OcrRegion>> = _ocrRegions.asStateFlow()

    private val _analysisState = MutableStateFlow<UiState<FormAnalysisResult>>(UiState.Loading)
    val analysisState: StateFlow<UiState<FormAnalysisResult>> = _analysisState.asStateFlow()

    private val _currentFieldIndex = MutableStateFlow(0)
    val currentFieldIndex: StateFlow<Int> = _currentFieldIndex.asStateFlow()

    private val _activeFieldId = MutableStateFlow<String?>(null)
    val activeFieldId: StateFlow<String?> = _activeFieldId.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isTranscribing = MutableStateFlow(false)
    val isTranscribing: StateFlow<Boolean> = _isTranscribing.asStateFlow()

    private val _pendingAnswer = MutableStateFlow("")
    val pendingAnswer: StateFlow<String> = _pendingAnswer.asStateFlow()

    private val _pendingValidation = MutableStateFlow<AnswerFormatValidator.ValidationFeedback?>(null)
    val pendingValidation: StateFlow<AnswerFormatValidator.ValidationFeedback?> = _pendingValidation.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    private val _showExplanationCard = MutableStateFlow(false)
    val showExplanationCard: StateFlow<Boolean> = _showExplanationCard.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages.asStateFlow()

    private val _isChatStreaming = MutableStateFlow(false)
    val isChatStreaming: StateFlow<Boolean> = _isChatStreaming.asStateFlow()

    private val _deletionCompleted = MutableStateFlow(false)
    val deletionCompleted: StateFlow<Boolean> = _deletionCompleted.asStateFlow()

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    private var activeChat: Chat? = null
    private var lastAnalyzedBitmaps: List<Bitmap> = emptyList()

    init {
        viewModelScope.launch {
            repository.ensureUserProfile(currentUserId, userEmail, userDisplayName)
        }
        viewModelScope.launch {
            repository.observePreferences(currentUserId)
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "Preferences stream warning", e)
                }
                .collect { prefs ->
                    if (prefs != null) {
                        _selectedLanguage.value = SupportedLanguage.fromCode(prefs.preferredLanguage)
                        _slowSpeech.value = prefs.slowSpeech
                    }
                }
        }
        viewModelScope.launch {
            activeFields.collect { fields ->
                if (fields.isNotEmpty()) {
                    val currentId = _activeFieldId.value
                    val matched = currentId?.let { id -> fields.indexOfFirst { it.effectiveFieldId == id } } ?: -1
                    if (matched >= 0) {
                        _currentFieldIndex.value = matched
                    } else {
                        val fallbackIdx = _currentFieldIndex.value.coerceIn(0, fields.lastIndex)
                        _currentFieldIndex.value = fallbackIdx
                        _activeFieldId.value = fields[fallbackIdx].effectiveFieldId
                    }
                }
            }
        }
    }

    private fun resolveActiveField(): FormFieldItem? {
        val fields = activeFields.value
        val activeId = _activeFieldId.value
        if (!activeId.isNullOrBlank()) {
            val byId = fields.firstOrNull { it.effectiveFieldId == activeId }
            if (byId != null) return byId
        }
        return fields.getOrNull(_currentFieldIndex.value)
    }

    fun selectLanguage(language: SupportedLanguage, speakGreeting: Boolean = true) {
        _selectedLanguage.value = language
        if (speakGreeting) {
            speechEngine.speak(language.sampleGreeting, language, _slowSpeech.value)
        }
        viewModelScope.launch {
            repository.savePreferences(currentUserId, language, _slowSpeech.value, userEmail, userDisplayName)
            val sid = _activeSessionId.value
            val session = activeSession.value
            if (sid != null && session != null && session.status != "completed") {
                repository.updateSessionProgress(
                    userId = currentUserId,
                    sessionId = sid,
                    language = language,
                    status = session.status,
                    completedFields = session.completedFields.toInt(),
                    skippedFields = session.skippedFields.toInt(),
                    uncertainFields = session.uncertainFields.toInt(),
                    currentFieldIndex = _currentFieldIndex.value
                )
            }
        }
    }

    fun toggleSlowSpeech() {
        val next = !_slowSpeech.value
        _slowSpeech.value = next
        viewModelScope.launch {
            repository.savePreferences(currentUserId, _selectedLanguage.value, next, userEmail, userDisplayName)
        }
    }

    fun speakText(text: String) {
        speechEngine.speak(text, _selectedLanguage.value, _slowSpeech.value)
    }

    fun stopSpeaking() {
        speechEngine.stop()
    }

    fun addCapturedPage(uri: Uri) {
        val current = _capturedPages.value
        if (current.size >= 4) return
        _capturedPages.value = current + CapturedFormPage(
            id = UUID.randomUUID().toString(),
            uriString = uri.toString(),
            isSample = false
        )
    }

    fun addSampleFormPage(context: Context) {
        viewModelScope.launch {
            val fileUri = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "voicesahay_forms").apply { mkdirs() }
                val outFile = File(dir, "sample_form_${System.currentTimeMillis()}.jpg")
                val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.img_sample_form)
                FileOutputStream(outFile).use { fos ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                }
                Uri.fromFile(outFile)
            }
            if (_capturedPages.value.size < 4) {
                _capturedPages.value = _capturedPages.value + CapturedFormPage(
                    id = UUID.randomUUID().toString(),
                    uriString = fileUri.toString(),
                    isSample = true
                )
            }
        }
    }

    fun removeLastCapturedPage() {
        val list = _capturedPages.value
        if (list.isNotEmpty()) {
            _capturedPages.value = list.dropLast(1)
        }
    }

    fun clearCapturedPages(context: Context) {
        _capturedPages.value = emptyList()
        _ocrRegions.value = emptyList()
        lastAnalyzedBitmaps = emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            File(context.cacheDir, "voicesahay_forms").deleteRecursively()
        }
    }

    fun startFormAnalysis(context: Context, onSessionReady: () -> Unit) {
        viewModelScope.launch {
            _analysisState.value = UiState.Loading
            _deletionCompleted.value = false
            _ocrRegions.value = emptyList()
            try {
                val pages = _capturedPages.value
                if (pages.isEmpty()) {
                    _analysisState.value = UiState.Error("No form pages selected.")
                    return@launch
                }

                // Decode EXIF-normalized canonical JPEG copies so OCR, AI, and Guided preview
                // share identical orientation and exact pixel aspect ratio.
                val preparedPages = withContext(Dispatchers.IO) {
                    pages.mapIndexedNotNull { idx, page ->
                        prepareOrientedPage(context, page, idx)
                    }
                }
                if (preparedPages.isEmpty()) {
                    _analysisState.value = UiState.Error("Could not decode the selected form image.")
                    return@launch
                }

                _capturedPages.value = preparedPages.map { it.page }
                val ocrBitmaps = preparedPages.map { it.bitmap }
                lastAnalyzedBitmaps = ocrBitmaps

                val ocrRegionsByPage = ocrBitmaps.mapIndexed { idx, bmp ->
                    ocrEngine.extractRegions(bmp, idx)
                }
                _ocrRegions.value = ocrRegionsByPage.flatten()

                val result = aiService.analyzeFormImages(
                    bitmaps = ocrBitmaps,
                    preferredLanguage = _selectedLanguage.value,
                    ocrRegionsByPage = ocrRegionsByPage
                )
                Log.d(
                    TAG,
                    "Form analysis complete: title=${result.formTitle}, qualityOk=${result.qualityOk}, " +
                        "fields=${result.fields.size}, ocrRegions=${_ocrRegions.value.size}"
                )

                if (result.fields.isEmpty()) {
                    _analysisState.value = UiState.Error(
                        result.qualityWarning.ifBlank {
                            "Could not detect fillable form fields in this image. Please ensure the paper form fills the frame in bright light and try again."
                        }
                    )
                } else {
                    _analysisState.value = UiState.Success(result)
                    if (result.qualityOk) {
                        persistAnalyzedSession(context, result, onSessionReady)
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Form analysis timed out", e)
                _analysisState.value = UiState.Error("Analysis timed out after 60 seconds. Please check internet and retry.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Form analysis failed", e)
                _analysisState.value = UiState.Error(e.localizedMessage ?: "Failed to analyze form image.")
            }
        }
    }

    fun proceedWithAnalyzedResult(context: Context, onSessionReady: () -> Unit) {
        val state = _analysisState.value
        if (state is UiState.Success) {
            viewModelScope.launch {
                persistAnalyzedSession(context, state.data, onSessionReady)
            }
        }
    }

    private suspend fun persistAnalyzedSession(
        context: Context,
        result: FormAnalysisResult,
        onSessionReady: () -> Unit
    ) {
        if (result.fields.isEmpty()) {
            _analysisState.value = UiState.Error("No readable fields were detected on this image. Please retake in clearer lighting.")
            return
        }
        val createResult = repository.createSessionWithFields(
            userId = currentUserId,
            formTitle = result.formTitle,
            formCategory = result.formCategory,
            language = _selectedLanguage.value,
            sensitiveDetected = result.sensitiveDetected,
            fields = result.fields
        )
        createResult.onSuccess { sessionId ->
            saveSessionPagesLocally(context, sessionId)
            _activeSessionId.value = sessionId
            _currentFieldIndex.value = 0
            _activeFieldId.value = result.fields.firstOrNull()?.fieldId
            _pendingAnswer.value = ""
            _pendingValidation.value = null
            _voiceError.value = null
            _showExplanationCard.value = false
            activeChat = null
            _chatMessages.value = emptyList()
            onSessionReady()
        }.onFailure { err ->
            _analysisState.value = UiState.Error(err.localizedMessage ?: "Failed to create form session.")
        }
    }

    fun resumeExistingSession(context: Context, session: FormSession, onReady: () -> Unit) {
        _activeSessionId.value = session.id
        _currentFieldIndex.value = session.currentFieldIndex.toInt().coerceAtLeast(0)
        _activeFieldId.value = null
        _selectedLanguage.value = SupportedLanguage.fromCode(session.languageCode)
        _pendingAnswer.value = ""
        _pendingValidation.value = null
        _voiceError.value = null
        _ocrRegions.value = emptyList()
        _deletionCompleted.value = false
        activeChat = null
        _chatMessages.value = emptyList()
        viewModelScope.launch {
            val loadedPages = withContext(Dispatchers.IO) { loadSessionPagesLocally(context, session.id) }
            _capturedPages.value = loadedPages
            if (loadedPages.isNotEmpty()) {
                val regions = withContext(Dispatchers.IO) {
                    loadedPages.mapIndexed { idx, page ->
                        val bmp = decodeSampledBitmap(context, Uri.parse(page.uriString), maxDimension = 1600)
                        if (bmp != null) {
                            val extracted = ocrEngine.extractRegions(bmp, idx)
                            bmp.recycle()
                            extracted
                        } else emptyList()
                    }.flatten()
                }
                _ocrRegions.value = regions
            }
            onReady()
        }
    }

    fun speakCurrentQuestion() {
        val field = resolveActiveField() ?: return
        val lang = _selectedLanguage.value
        val spoken = if (field.status == "confirmed" && field.writingGuidanceFor(lang).isNotBlank()) {
            "${field.questionFor(lang)}. ${field.writingGuidanceFor(lang)}"
        } else {
            field.questionFor(lang)
        }
        speakText(spoken)
    }

    fun toggleExplainField() {
        val next = !_showExplanationCard.value
        _showExplanationCard.value = next
        if (next) {
            val field = resolveActiveField() ?: return
            speakText(field.explanationFor(_selectedLanguage.value))
        }
    }

    fun toggleRecording() {
        if (_isRecording.value) {
            stopRecordingAndTranscribe()
        } else {
            speechEngine.stop()
            _voiceError.value = null
            val started = audioCaptureManager.startRecording()
            if (started) {
                _isRecording.value = true
            } else {
                _voiceError.value = "Could not start microphone recording. You can type your answer below."
            }
        }
    }

    private fun stopRecordingAndTranscribe() {
        _isRecording.value = false
        val activeField = resolveActiveField() ?: return
        viewModelScope.launch {
            _isTranscribing.value = true
            try {
                val bytes = withContext(Dispatchers.IO) { audioCaptureManager.stopAndReadBytes() }
                if (bytes == null || bytes.size < 256) {
                    _voiceError.value = "No clear speech detected. Please tap the mic and speak clearly, or type below."
                    return@launch
                }
                val result = aiService.transcribeAnswerAudio(
                    audioBytes = bytes,
                    mimeType = "audio/mp4",
                    activeField = activeField,
                    language = _selectedLanguage.value
                )
                if (result.uncertain || result.extractedValue.isBlank()) {
                    val prompt = result.clarificationPrompt.ifBlank {
                        "I could not hear that clearly. Please speak again slowly or type your answer."
                    }
                    _voiceError.value = prompt
                    speakText(prompt)
                    if (result.extractedValue.isNotBlank()) {
                        updateDraftAnswer(result.extractedValue, activeField.fieldType)
                    }
                } else {
                    updateDraftAnswer(result.extractedValue, activeField.fieldType)
                    val readBack = when (_selectedLanguage.value) {
                        SupportedLanguage.KANNADA -> "ನೀವು ಹೇಳಿದ್ದು: ${result.extractedValue}. ಇದು ಸರಿ ಇದೆಯೇ?"
                        SupportedLanguage.HINDI -> "आपने कहा: ${result.extractedValue}। क्या यह सही है?"
                        SupportedLanguage.ENGLISH -> "I heard: ${result.extractedValue}. Is this correct?"
                    }
                    speakText(readBack)
                }
            } catch (e: TimeoutCancellationException) {
                _voiceError.value = "Voice transcription timed out. Please retry or type below."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Transcription failed", e)
                _voiceError.value = e.localizedMessage ?: "Speech recognition failed. Please try typing."
            } finally {
                _isTranscribing.value = false
            }
        }
    }

    fun updateDraftAnswer(text: String, fieldType: String) {
        _pendingAnswer.value = text
        _voiceError.value = null
        _pendingValidation.value = if (text.isNotBlank()) {
            AnswerFormatValidator.validate(fieldType, text)
        } else {
            null
        }
    }

    fun clearDraftAnswer() {
        _pendingAnswer.value = ""
        _pendingValidation.value = null
        _voiceError.value = null
    }

    fun updateActiveFieldLocation(normCenterX: Float, normCenterY: Float) {
        val sid = _activeSessionId.value ?: return
        val field = resolveActiveField() ?: return
        val existingBox = field.boundingBox
        val targetW = if (existingBox.width >= 0.06f) existingBox.width else 0.30f
        val targetH = if (existingBox.height >= 0.025f) existingBox.height else 0.045f
        val newLeft = (normCenterX - targetW / 2f).coerceIn(0f, 1f - targetW)
        val newTop = (normCenterY - targetH / 2f).coerceIn(0f, 1f - targetH)

        viewModelScope.launch {
            val res = repository.updateFieldBoundingBox(
                userId = currentUserId,
                sessionId = sid,
                fieldId = field.effectiveFieldId,
                xMin = newLeft.toDouble(),
                yMin = newTop.toDouble(),
                xMax = (newLeft + targetW).toDouble(),
                yMax = (newTop + targetH).toDouble(),
                currentStatus = field.status
            )
            res.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Failed to update field position."
            }
        }
    }

    fun confirmCurrentAnswer(onAllDone: () -> Unit) {
        val sid = _activeSessionId.value ?: return
        val fields = activeFields.value
        val field = resolveActiveField() ?: return
        val idx = fields.indexOfFirst { it.effectiveFieldId == field.effectiveFieldId }
            .takeIf { it >= 0 } ?: _currentFieldIndex.value
        val raw = _pendingAnswer.value.trim()
        if (raw.isEmpty()) {
            _voiceError.value = "Please speak or type an answer before confirming."
            return
        }
        val validation = AnswerFormatValidator.validate(field.fieldType, raw)
        val finalAnswer = validation.normalizedValue

        viewModelScope.launch {
            val res = repository.updateFieldAnswer(
                userId = currentUserId,
                sessionId = sid,
                fieldId = field.effectiveFieldId,
                status = "confirmed",
                answerValue = finalAnswer,
                uncertain = field.uncertain,
                uncertaintyReason = field.uncertaintyReason
            )
            res.onSuccess {
                val lang = _selectedLanguage.value
                val guidance = field.writingGuidanceFor(lang)
                if (guidance.isNotBlank()) {
                    speakText(guidance)
                }
                val updatedList = fields.map {
                    if (it.effectiveFieldId == field.effectiveFieldId) {
                        it.copy(status = "confirmed", answerValue = finalAnswer)
                    } else it
                }
                advanceOrReview(sid, updatedList, idx, onAllDone)
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Failed to save answer."
            }
        }
    }

    fun skipCurrentField(onAllDone: () -> Unit) {
        val sid = _activeSessionId.value ?: return
        val fields = activeFields.value
        val field = resolveActiveField() ?: return
        val idx = fields.indexOfFirst { it.effectiveFieldId == field.effectiveFieldId }
            .takeIf { it >= 0 } ?: _currentFieldIndex.value

        viewModelScope.launch {
            val res = repository.updateFieldAnswer(
                userId = currentUserId,
                sessionId = sid,
                fieldId = field.effectiveFieldId,
                status = "skipped",
                answerValue = field.answerValue,
                uncertain = field.uncertain,
                uncertaintyReason = field.uncertaintyReason
            )
            res.onSuccess {
                val updatedList = fields.map {
                    if (it.effectiveFieldId == field.effectiveFieldId) it.copy(status = "skipped") else it
                }
                advanceOrReview(sid, updatedList, idx, onAllDone)
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Failed to skip field."
            }
        }
    }

    fun goToPreviousField() {
        val fields = activeFields.value
        val active = resolveActiveField()
        val currentIdx = if (active != null) {
            fields.indexOfFirst { it.effectiveFieldId == active.effectiveFieldId }
                .takeIf { it >= 0 } ?: _currentFieldIndex.value
        } else _currentFieldIndex.value
        val prev = (currentIdx - 1).coerceAtLeast(0)
        selectFieldIndex(prev)
    }

    fun selectFieldById(fieldId: String) {
        val fields = activeFields.value
        val idx = fields.indexOfFirst { it.effectiveFieldId == fieldId }
        if (idx >= 0) {
            selectFieldIndex(idx)
        }
    }

    fun selectFieldIndex(index: Int) {
        val fields = activeFields.value
        if (fields.isEmpty()) return
        val clamped = index.coerceIn(0, fields.lastIndex)
        val target = fields[clamped]
        _currentFieldIndex.value = clamped
        _activeFieldId.value = target.effectiveFieldId
        _pendingAnswer.value = target.answerValue
        _pendingValidation.value = if (target.answerValue.isNotBlank()) {
            AnswerFormatValidator.validate(target.fieldType, target.answerValue)
        } else null
        _voiceError.value = null
        _showExplanationCard.value = false

        val sid = _activeSessionId.value ?: return
        viewModelScope.launch {
            syncSessionCounts(sid, fields, "in_progress", clamped)
        }
    }

    private suspend fun advanceOrReview(
        sessionId: String,
        updatedFields: List<FormFieldItem>,
        currentIndex: Int,
        onAllDone: () -> Unit
    ) {
        _pendingAnswer.value = ""
        _pendingValidation.value = null
        _voiceError.value = null
        _showExplanationCard.value = false

        if (currentIndex + 1 < updatedFields.size) {
            val nextIdx = currentIndex + 1
            val nextField = updatedFields[nextIdx]
            _currentFieldIndex.value = nextIdx
            _activeFieldId.value = nextField.effectiveFieldId
            _pendingAnswer.value = nextField.answerValue
            syncSessionCounts(sessionId, updatedFields, "in_progress", nextIdx)
        } else {
            syncSessionCounts(sessionId, updatedFields, "reviewing", currentIndex)
            onAllDone()
        }
    }

    private suspend fun syncSessionCounts(
        sessionId: String,
        fields: List<FormFieldItem>,
        status: String,
        currentIndex: Int
    ) {
        val completed = fields.count { it.status == "confirmed" }
        val skipped = fields.count { it.status == "skipped" }
        val uncertain = fields.count { it.uncertain || it.status == "uncertain" }
        repository.updateSessionProgress(
            userId = currentUserId,
            sessionId = sessionId,
            language = _selectedLanguage.value,
            status = status,
            completedFields = completed,
            skippedFields = skipped,
            uncertainFields = uncertain,
            currentFieldIndex = currentIndex
        )
    }

    fun pauseActiveSession(onPaused: () -> Unit) {
        val sid = _activeSessionId.value ?: run { onPaused(); return }
        val fields = activeFields.value
        speechEngine.stop()
        viewModelScope.launch {
            syncSessionCounts(sid, fields, "paused", _currentFieldIndex.value)
            onPaused()
        }
    }

    fun openReviewScreen(onNavigate: () -> Unit) {
        val sid = _activeSessionId.value ?: return
        val fields = activeFields.value
        viewModelScope.launch {
            syncSessionCounts(sid, fields, "reviewing", _currentFieldIndex.value)
            onNavigate()
        }
    }

    fun finishActiveSession(onCompleted: () -> Unit) {
        val sid = _activeSessionId.value ?: return
        val fields = activeFields.value
        speechEngine.stop()
        viewModelScope.launch {
            val res = repository.updateSessionProgress(
                userId = currentUserId,
                sessionId = sid,
                language = _selectedLanguage.value,
                status = "completed",
                completedFields = fields.count { it.status == "confirmed" },
                skippedFields = fields.count { it.status == "skipped" },
                uncertainFields = fields.count { it.uncertain || it.status == "uncertain" },
                currentFieldIndex = _currentFieldIndex.value
            )
            res.onSuccess { onCompleted() }
                .onFailure { err -> _actionError.value = err.localizedMessage ?: "Failed to finish session." }
        }
    }

    fun deleteSessionAndLocalData(context: Context, sessionId: String? = _activeSessionId.value) {
        val targetId = sessionId ?: return
        speechEngine.stop()
        audioCaptureManager.clearAllCachedAudio()
        clearCapturedPages(context)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                File(context.filesDir, "session_pages/$targetId").deleteRecursively()
            }
            val res = repository.deleteSession(currentUserId, targetId)
            res.onSuccess {
                if (_activeSessionId.value == targetId) {
                    _activeSessionId.value = null
                    _currentFieldIndex.value = 0
                    _activeFieldId.value = null
                    _pendingAnswer.value = ""
                    _chatMessages.value = emptyList()
                    activeChat = null
                    _deletionCompleted.value = true
                }
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Failed to delete session."
            }
        }
    }

    fun sendChatMessage(message: String) {
        val trimmed = message.trim()
        if (trimmed.isEmpty() || _isChatStreaming.value) return
        val session = activeSession.value
        val fields = activeFields.value
        val lang = _selectedLanguage.value
        val activeField = resolveActiveField()

        val chat = activeChat ?: aiService.createFormChatSession(
            formTitle = session?.formTitle ?: "Physical Form",
            fields = fields,
            language = lang
        ).also { activeChat = it }

        val userMsg = ChatMessage(id = UUID.randomUUID().toString(), isUser = true, text = trimmed)
        val botMsgId = UUID.randomUUID().toString()
        _chatMessages.value = _chatMessages.value + userMsg + ChatMessage(id = botMsgId, isUser = false, text = "...")

        viewModelScope.launch {
            _isChatStreaming.value = true
            try {
                aiService.sendChatMessageStream(chat, trimmed, activeField, lang).collect { partial ->
                    _chatMessages.value = _chatMessages.value.map {
                        if (it.id == botMsgId) it.copy(text = partial) else it
                    }
                }
                val finalBotText = _chatMessages.value.firstOrNull { it.id == botMsgId }?.text.orEmpty()
                if (finalBotText.isNotBlank() && finalBotText != "...") {
                    speakText(finalBotText)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat response failed", e)
                _chatMessages.value = _chatMessages.value.map {
                    if (it.id == botMsgId) {
                        it.copy(text = e.localizedMessage ?: "Unable to respond right now. Please try again.")
                    } else it
                }
            } finally {
                _isChatStreaming.value = false
            }
        }
    }

    fun clearActionError() {
        _actionError.value = null
    }

    fun resetDeletionBanner() {
        _deletionCompleted.value = false
    }

    private data class PreparedPage(
        val page: CapturedFormPage,
        val bitmap: Bitmap
    )

    private fun prepareOrientedPage(
        context: Context,
        page: CapturedFormPage,
        pageIndex: Int
    ): PreparedPage? {
        val bitmap = decodeSampledBitmap(context, Uri.parse(page.uriString), maxDimension = 1600)
            ?: return null
        val dir = File(context.cacheDir, "voicesahay_forms").apply { mkdirs() }
        val canonicalFile = File(dir, "canonical_p${pageIndex}_${System.currentTimeMillis()}.jpg")
        FileOutputStream(canonicalFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, fos)
        }
        return PreparedPage(
            page = page.copy(
                uriString = Uri.fromFile(canonicalFile).toString(),
                width = bitmap.width,
                height = bitmap.height
            ),
            bitmap = bitmap
        )
    }

    private fun saveSessionPagesLocally(context: Context, sessionId: String) {
        try {
            val sessionDir = File(context.filesDir, "session_pages/$sessionId").apply { mkdirs() }
            _capturedPages.value.forEachIndexed { idx, page ->
                val uri = Uri.parse(page.uriString)
                val dest = File(sessionDir, "page_$idx.jpg")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cache session page copies locally: ${e.message}")
        }
    }

    private fun loadSessionPagesLocally(context: Context, sessionId: String): List<CapturedFormPage> {
        val sessionDir = File(context.filesDir, "session_pages/$sessionId")
        if (!sessionDir.exists()) return emptyList()
        val files = sessionDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }
            ?.sortedBy { it.name }
            .orEmpty()
        return files.mapIndexed { idx, file ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            CapturedFormPage(
                id = "${sessionId}_page_$idx",
                uriString = Uri.fromFile(file).toString(),
                isSample = false,
                width = opts.outWidth.coerceAtLeast(0),
                height = opts.outHeight.coerceAtLeast(0)
            )
        }
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        return try {
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOptions)
            }
            var inSampleSize = 1
            val rawWidth = boundsOptions.outWidth
            val rawHeight = boundsOptions.outHeight
            if (rawWidth > maxDimension || rawHeight > maxDimension) {
                val halfWidth = rawWidth / 2
                val halfHeight = rawHeight / 2
                while ((halfWidth / inSampleSize) >= maxDimension && (halfHeight / inSampleSize) >= maxDimension) {
                    inSampleSize *= 2
                }
            }
            val decodeOptions = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return null

            val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL

            val rotationDegrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }

            if (rotationDegrees == 0f) {
                decoded
            } else {
                val matrix = Matrix().apply { postRotate(rotationDegrees) }
                val rotated = Bitmap.createBitmap(
                    decoded, 0, 0, decoded.width, decoded.height, matrix, true
                )
                if (rotated !== decoded) {
                    decoded.recycle()
                }
                rotated
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode sampled bitmap for $uri", e)
            null
        }
    }

    override fun onCleared() {
        super.onCleared()
        speechEngine.shutdown()
        audioCaptureManager.stopAndDiscard()
    }
}
