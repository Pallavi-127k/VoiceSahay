package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ai.VoiceSahayAiService
import com.example.audio.AudioCaptureManager
import com.example.audio.SpeechEngine
import com.example.auth.signOutUser
import com.example.data.FirestoreSessionRepository
import com.example.firebase.configureAppCheck
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.CameraScreen
import com.example.ui.screens.CaptureFormScreen
import com.example.ui.screens.CompletionScreen
import com.example.ui.screens.FinalReviewScreen
import com.example.ui.screens.FormAnalysisScreen
import com.example.ui.screens.GuidedFillingScreen
import com.example.ui.screens.LanguageSelectionScreen
import com.example.ui.screens.PrivacyConsentScreen
import com.example.ui.screens.WelcomeHomeScreen
import com.example.ui.theme.VoiceSahayTheme
import com.example.viewmodel.VoiceSahayViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

object Routes {
    const val WELCOME = "welcome"
    const val LANGUAGE = "language"
    const val CAPTURE = "capture"
    const val CAMERA = "camera"
    const val PRIVACY = "privacy"
    const val ANALYSIS = "analysis"
    const val GUIDED = "guided"
    const val REVIEW = "review"
    const val COMPLETION = "completion"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any Compose UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            VoiceSahayTheme {
                AppContent()
            }
        }
    }
}

@Composable
fun AppContent() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(
            onAuthSuccess = {
                currentUser = Firebase.auth.currentUser
            }
        )
    } else {
        key(user.uid) {
            VoiceSahayAuthenticatedApp(
                currentUserId = user.uid,
                userEmail = user.email,
                userDisplayName = user.displayName
            )
        }
    }
}

@Composable
private fun VoiceSahayAuthenticatedApp(
    currentUserId: String,
    userEmail: String?,
    userDisplayName: String?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: VoiceSahayViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                VoiceSahayViewModel(
                    repository = FirestoreSessionRepository(db),
                    aiService = VoiceSahayAiService(),
                    speechEngine = SpeechEngine(app),
                    audioCaptureManager = AudioCaptureManager(app),
                    currentUserId = currentUserId,
                    userEmail = userEmail,
                    userDisplayName = userDisplayName
                )
            }
        }
    )

    val navController = rememberNavController()

    val selectedLanguage by viewModel.selectedLanguage.collectAsStateWithLifecycle()
    val slowSpeech by viewModel.slowSpeech.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val sessionsState by viewModel.sessionsState.collectAsStateWithLifecycle()
    val activeSession by viewModel.activeSession.collectAsStateWithLifecycle()
    val activeFields by viewModel.activeFields.collectAsStateWithLifecycle()
    val capturedPages by viewModel.capturedPages.collectAsStateWithLifecycle()
    val ocrRegions by viewModel.ocrRegions.collectAsStateWithLifecycle()
    val analysisState by viewModel.analysisState.collectAsStateWithLifecycle()
    val activeFieldId by viewModel.activeFieldId.collectAsStateWithLifecycle()
    val currentFieldIndex by viewModel.currentFieldIndex.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val isTranscribing by viewModel.isTranscribing.collectAsStateWithLifecycle()
    val pendingAnswer by viewModel.pendingAnswer.collectAsStateWithLifecycle()
    val pendingValidation by viewModel.pendingValidation.collectAsStateWithLifecycle()
    val voiceError by viewModel.voiceError.collectAsStateWithLifecycle()
    val showExplanation by viewModel.showExplanationCard.collectAsStateWithLifecycle()
    val chatMessages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val isChatStreaming by viewModel.isChatStreaming.collectAsStateWithLifecycle()
    val deletionCompleted by viewModel.deletionCompleted.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()

    if (!actionError.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = { viewModel.clearActionError() },
            title = { Text("Notice") },
            text = { Text(actionError!!) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearActionError() }) {
                    Text("OK")
                }
            }
        )
    }

    NavHost(
        navController = navController,
        startDestination = Routes.WELCOME
    ) {
        composable(Routes.WELCOME) {
            WelcomeHomeScreen(
                userDisplayName = userDisplayName,
                userEmail = userEmail,
                selectedLanguage = selectedLanguage,
                sessionsState = sessionsState,
                deletionBannerVisible = deletionCompleted,
                onSelectLanguage = { lang -> viewModel.selectLanguage(lang, speakGreeting = true) },
                onOpenLanguageScreen = { navController.navigate(Routes.LANGUAGE) },
                onStartNewForm = {
                    viewModel.resetDeletionBanner()
                    viewModel.clearCapturedPages(context)
                    navController.navigate(Routes.CAPTURE)
                },
                onResumeSession = { session ->
                    viewModel.resumeExistingSession(context, session) {
                        navController.navigate(Routes.GUIDED)
                    }
                },
                onDeleteSession = { session ->
                    viewModel.deleteSessionAndLocalData(context, session.id)
                },
                onSignOut = {
                    viewModel.stopSpeaking()
                    signOutUser(credentialManager, scope)
                },
                onDismissDeletionBanner = { viewModel.resetDeletionBanner() }
            )
        }

        composable(Routes.LANGUAGE) {
            LanguageSelectionScreen(
                selectedLanguage = selectedLanguage,
                slowSpeech = slowSpeech,
                isSpeaking = isSpeaking,
                onSelectLanguage = { lang -> viewModel.selectLanguage(lang, speakGreeting = true) },
                onToggleSlowSpeech = { viewModel.toggleSlowSpeech() },
                onReplayGreeting = { lang -> viewModel.selectLanguage(lang, speakGreeting = true) },
                onNavigateToCapture = {
                    viewModel.resetDeletionBanner()
                    viewModel.clearCapturedPages(context)
                    navController.navigate(Routes.CAPTURE)
                },
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Routes.CAPTURE) {
            CaptureFormScreen(
                language = selectedLanguage,
                capturedPages = capturedPages,
                onOpenCamera = { navController.navigate(Routes.CAMERA) },
                onAddPageUri = { uri -> viewModel.addCapturedPage(uri) },
                onUseSampleForm = { viewModel.addSampleFormPage(context) },
                onRemoveLastPage = { viewModel.removeLastCapturedPage() },
                onBack = { navController.popBackStack() },
                onContinueToPrivacy = { navController.navigate(Routes.PRIVACY) }
            )
        }

        composable(Routes.CAMERA) {
            CameraScreen(
                language = selectedLanguage,
                onPhotoConfirmed = { uri ->
                    viewModel.addCapturedPage(uri)
                    navController.popBackStack()
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.PRIVACY) {
            PrivacyConsentScreen(
                language = selectedLanguage,
                pageCount = capturedPages.size,
                onConsentAndAnalyze = {
                    navController.navigate(Routes.ANALYSIS)
                    viewModel.startFormAnalysis(context) {
                        navController.navigate(Routes.GUIDED) {
                            popUpTo(Routes.WELCOME)
                        }
                    }
                },
                onCancelAndClear = {
                    viewModel.clearCapturedPages(context)
                    navController.popBackStack(Routes.WELCOME, inclusive = false)
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.ANALYSIS) {
            FormAnalysisScreen(
                language = selectedLanguage,
                analysisState = analysisState,
                onRetry = {
                    viewModel.startFormAnalysis(context) {
                        navController.navigate(Routes.GUIDED) {
                            popUpTo(Routes.WELCOME)
                        }
                    }
                },
                onRetakePhoto = {
                    navController.popBackStack(Routes.CAPTURE, inclusive = false)
                },
                onContinueAnyway = {
                    viewModel.proceedWithAnalyzedResult(context) {
                        navController.navigate(Routes.GUIDED) {
                            popUpTo(Routes.WELCOME)
                        }
                    }
                }
            )
        }

        composable(Routes.GUIDED) {
            GuidedFillingScreen(
                session = activeSession,
                fields = activeFields,
                capturedPages = capturedPages,
                ocrRegions = ocrRegions,
                activeFieldId = activeFieldId,
                currentFieldIndex = currentFieldIndex,
                language = selectedLanguage,
                slowSpeech = slowSpeech,
                isRecording = isRecording,
                isTranscribing = isTranscribing,
                pendingAnswer = pendingAnswer,
                pendingValidation = pendingValidation,
                voiceError = voiceError,
                showExplanation = showExplanation,
                chatMessages = chatMessages,
                isChatStreaming = isChatStreaming,
                onSelectLanguage = { lang -> viewModel.selectLanguage(lang, speakGreeting = false) },
                onToggleSlowSpeech = { viewModel.toggleSlowSpeech() },
                onRepeatQuestion = { viewModel.speakCurrentQuestion() },
                onToggleExplain = { viewModel.toggleExplainField() },
                onToggleRecording = { viewModel.toggleRecording() },
                onUpdateDraftAnswer = { text, type -> viewModel.updateDraftAnswer(text, type) },
                onClearDraft = { viewModel.clearDraftAnswer() },
                onConfirmAnswer = {
                    viewModel.confirmCurrentAnswer {
                        navController.navigate(Routes.REVIEW)
                    }
                },
                onSkipField = {
                    viewModel.skipCurrentField {
                        navController.navigate(Routes.REVIEW)
                    }
                },
                onPreviousField = { viewModel.goToPreviousField() },
                onSelectFieldById = { fieldId -> viewModel.selectFieldById(fieldId) },
                onAdjustFieldLocation = { normX, normY -> viewModel.updateActiveFieldLocation(normX, normY) },
                onOpenReview = {
                    viewModel.openReviewScreen {
                        navController.navigate(Routes.REVIEW)
                    }
                },
                onPauseSession = {
                    viewModel.pauseActiveSession {
                        navController.popBackStack(Routes.WELCOME, inclusive = false)
                    }
                },
                onSendChatMessage = { msg -> viewModel.sendChatMessage(msg) }
            )
        }

        composable(Routes.REVIEW) {
            FinalReviewScreen(
                language = selectedLanguage,
                fields = activeFields,
                onEditField = { idx ->
                    viewModel.selectFieldIndex(idx)
                    navController.popBackStack(Routes.GUIDED, inclusive = false)
                },
                onBackToGuided = { navController.popBackStack() },
                onFinishSession = {
                    viewModel.finishActiveSession {
                        navController.navigate(Routes.COMPLETION)
                    }
                }
            )
        }

        composable(Routes.COMPLETION) {
            CompletionScreen(
                language = selectedLanguage,
                deletionCompleted = deletionCompleted,
                onDeleteSession = {
                    viewModel.deleteSessionAndLocalData(context)
                },
                onBackToHome = {
                    viewModel.clearCapturedPages(context)
                    navController.popBackStack(Routes.WELCOME, inclusive = false)
                }
            )
        }
    }
}
