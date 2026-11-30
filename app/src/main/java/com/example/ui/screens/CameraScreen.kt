package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.example.model.NormalizedBox
import com.example.model.SupportedLanguage
import com.example.ocr.CoordinateTransform
import com.example.ui.strings.AppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private const val TAG = "CameraScreen"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(
    language: SupportedLanguage,
    onPhotoConfirmed: (Uri) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val strings = AppStrings.get(language)

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_AUTO) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var isTorchOn by remember { mutableStateOf(false) }
    var torchNotice by remember { mutableStateOf<String?>(null) }
    var isCapturing by remember { mutableStateOf(false) }
    var isRotating by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    var previewFile by remember { mutableStateOf<File?>(null) }
    var previewVersion by remember { mutableIntStateOf(0) }
    var lowLightWarning by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }

    LaunchedEffect(flashMode) {
        imageCapture.flashMode = flashMode
    }

    BackHandler {
        val currentPreview = previewFile
        if (currentPreview != null) {
            currentPreview.delete()
            previewFile = null
            lowLightWarning = false
        } else {
            boundCamera?.cameraControl?.enableTorch(false)
            isTorchOn = false
            onBack()
        }
    }

    // Evaluate brightness of captured preview image before user confirms
    LaunchedEffect(previewFile, previewVersion) {
        val file = previewFile
        if (file != null && file.exists()) {
            lowLightWarning = withContext(Dispatchers.IO) {
                estimateLowBrightness(file)
            }
        } else {
            lowLightWarning = false
        }
    }

    Scaffold(
        containerColor = if (previewFile == null) Color(0xFF0A1114) else MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (previewFile == null) strings.takePhoto else "Preview Form Photo",
                        color = if (previewFile == null) Color.White else MaterialTheme.colorScheme.onBackground
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (previewFile == null) Color(0xFF0A1114) else MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(
                        onClick = {
                            val currentPreview = previewFile
                            if (currentPreview != null) {
                                currentPreview.delete()
                                previewFile = null
                                lowLightWarning = false
                            } else {
                                boundCamera?.cameraControl?.enableTorch(false)
                                isTorchOn = false
                                onBack()
                            }
                        },
                        modifier = Modifier.testTag("camera_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = if (previewFile == null) Color.White else MaterialTheme.colorScheme.onBackground
                        )
                    }
                },
                actions = {
                    if (previewFile == null && hasCameraPermission) {
                        IconButton(
                            onClick = {
                                flashMode = when (flashMode) {
                                    ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                                    ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
                                    else -> ImageCapture.FLASH_MODE_AUTO
                                }
                            },
                            modifier = Modifier.testTag("camera_flash_button")
                        ) {
                            Icon(
                                imageVector = when (flashMode) {
                                    ImageCapture.FLASH_MODE_ON -> Icons.Filled.FlashOn
                                    ImageCapture.FLASH_MODE_OFF -> Icons.Filled.FlashOff
                                    else -> Icons.Filled.FlashAuto
                                },
                                contentDescription = "Toggle flash mode",
                                tint = Color.White
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.Center
        ) {
            val activePreview = previewFile
            if (activePreview != null) {
                // Stage B: Full Image Preview + Rotate & Crop Before Processing
                CapturedPhotoPreviewStage(
                    imageFile = activePreview,
                    previewVersion = previewVersion,
                    lowLightWarning = lowLightWarning,
                    isBusy = isRotating,
                    retakeLabel = strings.retakePhoto,
                    onRotate = {
                        if (!isRotating) {
                            isRotating = true
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    rotateJpeg90Degrees(activePreview)
                                }
                                previewVersion += 1
                                isRotating = false
                            }
                        }
                    },
                    onCrop = { cropBox ->
                        if (!isRotating) {
                            isRotating = true
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    cropJpegFile(activePreview, cropBox)
                                }
                                previewVersion += 1
                                isRotating = false
                            }
                        }
                    },
                    onRetake = {
                        activePreview.delete()
                        previewFile = null
                        lowLightWarning = false
                    },
                    onConfirm = {
                        onPhotoConfirmed(Uri.fromFile(activePreview))
                    }
                )
            } else if (!hasCameraPermission) {
                // Permission prompt
                Column(
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CameraAlt,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(64.dp)
                    )
                    Text(
                        text = strings.cameraPermissionNeeded,
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("camera_grant_permission_button")
                    ) {
                        Text(strings.grantCameraPermission)
                    }
                }
            } else {
                // Stage A: Live CameraX Viewfinder
                Box(modifier = Modifier.fillMaxSize()) {
                    val previewView = remember {
                        PreviewView(context).apply {
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        }
                    }

                    DisposableEffect(lifecycleOwner) {
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
                        val executor = ContextCompat.getMainExecutor(context)
                        var resolvedProvider: ProcessCameraProvider? = null
                        var isDisposed = false
                        cameraProviderFuture.addListener({
                            if (isDisposed) return@addListener
                            try {
                                val cameraProvider = cameraProviderFuture.get()
                                resolvedProvider = cameraProvider
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                cameraProvider.unbindAll()
                                val camera = cameraProvider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    imageCapture
                                )
                                boundCamera = camera
                                hasFlashUnit = camera.cameraInfo.hasFlashUnit()
                                if (hasFlashUnit) {
                                    camera.cameraControl.enableTorch(isTorchOn)
                                } else {
                                    isTorchOn = false
                                }
                                cameraError = null
                            } catch (e: Exception) {
                                Log.w(TAG, "CameraX bind failed: ${e.message}")
                                cameraError = "Camera unavailable on this device. Please go back and upload an image or try the sample form."
                            }
                        }, executor)

                        onDispose {
                            isDisposed = true
                            try {
                                boundCamera?.cameraControl?.enableTorch(false)
                                val provider = resolvedProvider ?: if (cameraProviderFuture.isDone) {
                                    cameraProviderFuture.get()
                                } else {
                                    null
                                }
                                provider?.unbindAll()
                            } catch (_: Exception) {}
                            boundCamera = null
                            isTorchOn = false
                        }
                    }

                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Precision L-corner document framing guide
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 88.dp)
                    ) {
                        val cornerLen = 28.dp.toPx()
                        val strokeW = 3.5.dp.toPx()
                        val bracketColor = Color.White.copy(alpha = 0.9f)

                        // Top-left
                        drawLine(bracketColor, Offset(0f, 0f), Offset(cornerLen, 0f), strokeW)
                        drawLine(bracketColor, Offset(0f, 0f), Offset(0f, cornerLen), strokeW)
                        // Top-right
                        drawLine(bracketColor, Offset(size.width, 0f), Offset(size.width - cornerLen, 0f), strokeW)
                        drawLine(bracketColor, Offset(size.width, 0f), Offset(size.width, cornerLen), strokeW)
                        // Bottom-left
                        drawLine(bracketColor, Offset(0f, size.height), Offset(cornerLen, size.height), strokeW)
                        drawLine(bracketColor, Offset(0f, size.height), Offset(0f, size.height - cornerLen), strokeW)
                        // Bottom-right
                        drawLine(bracketColor, Offset(size.width, size.height), Offset(size.width - cornerLen, size.height), strokeW)
                        drawLine(bracketColor, Offset(size.width, size.height), Offset(size.width, size.height - cornerLen), strokeW)
                    }

                    Surface(
                        color = Color(0xFF0A1114).copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 16.dp, start = 20.dp, end = 20.dp)
                    ) {
                        Text(
                            text = strings.captureSubtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }

                    if (!cameraError.isNullOrBlank()) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        ) {
                            Text(
                                text = cameraError!!,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }

                    if (!torchNotice.isNullOrBlank()) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.78f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 128.dp, start = 20.dp, end = 20.dp)
                        ) {
                            Text(
                                text = torchNotice!!,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }

                    // Bottom Shutter & Flashlight Control Bar
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0xFF0A1114).copy(alpha = 0.76f))
                            .padding(horizontal = 24.dp, vertical = 18.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                val cam = boundCamera
                                if (cam != null && hasFlashUnit) {
                                    val next = !isTorchOn
                                    isTorchOn = next
                                    torchNotice = null
                                    cam.cameraControl.enableTorch(next)
                                } else {
                                    torchNotice = "Flashlight hardware is unavailable on this device."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isTorchOn) MaterialTheme.colorScheme.secondary else Color.White.copy(alpha = 0.16f),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .height(52.dp)
                                .widthIn(min = 104.dp)
                                .testTag("camera_flashlight_button")
                        ) {
                            Icon(
                                imageVector = if (isTorchOn) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
                                contentDescription = if (isTorchOn) "Turn off flashlight" else "Turn on flashlight",
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isTorchOn) "Light On" else "Light",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        Button(
                            onClick = {
                                if (!isCapturing && cameraError == null) {
                                    isCapturing = true
                                    val dir = File(context.cacheDir, "voicesahay_forms").apply { mkdirs() }
                                    val outFile = File(dir, "form_${System.currentTimeMillis()}.jpg")
                                    val outputOptions = ImageCapture.OutputFileOptions.Builder(outFile).build()
                                    imageCapture.takePicture(
                                        outputOptions,
                                        ContextCompat.getMainExecutor(context),
                                        object : ImageCapture.OnImageSavedCallback {
                                            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                                boundCamera?.cameraControl?.enableTorch(false)
                                                isTorchOn = false
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        normalizeExifOrientation(outFile)
                                                    }
                                                    isCapturing = false
                                                    previewFile = outFile
                                                    previewVersion += 1
                                                }
                                            }

                                            override fun onError(exception: ImageCaptureException) {
                                                isCapturing = false
                                                cameraError = exception.localizedMessage ?: "Failed to capture image."
                                            }
                                        }
                                    )
                                }
                            },
                            enabled = !isCapturing && cameraError == null,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .size(76.dp)
                                .border(3.dp, Color.White, CircleShape)
                                .testTag("camera_shutter_button")
                        ) {
                            if (isCapturing) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    modifier = Modifier.size(28.dp),
                                    strokeWidth = 3.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.CameraAlt,
                                    contentDescription = strings.takePhoto,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(104.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun CapturedPhotoPreviewStage(
    imageFile: File,
    previewVersion: Int,
    lowLightWarning: Boolean,
    isBusy: Boolean,
    retakeLabel: String,
    onRotate: () -> Unit,
    onCrop: (NormalizedBox) -> Unit,
    onRetake: () -> Unit,
    onConfirm: () -> Unit
) {
    var scale by remember(imageFile.path, previewVersion) { mutableFloatStateOf(1f) }
    var offsetX by remember(imageFile.path, previewVersion) { mutableFloatStateOf(0f) }
    var offsetY by remember(imageFile.path, previewVersion) { mutableFloatStateOf(0f) }

    var cropMode by remember(imageFile.path, previewVersion) { mutableStateOf(false) }
    var cropXRange by remember(imageFile.path, previewVersion) { mutableStateOf(0.05f..0.95f) }
    var cropYRange by remember(imageFile.path, previewVersion) { mutableStateOf(0.05f..0.95f) }

    val imageDims = remember(imageFile.path, previewVersion) {
        readImageDimensions(imageFile)
    }

    Column(
        modifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (lowLightWarning) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "The captured photo appears dark. Retaking in brighter light improves field detection.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        Card(
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(imageFile.path, previewVersion, cropMode) {
                        if (!cropMode) {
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
                            scaleX = if (cropMode) 1f else scale,
                            scaleY = if (cropMode) 1f else scale,
                            translationX = if (cropMode) 0f else offsetX,
                            translationY = if (cropMode) 0f else offsetY
                        )
                ) {
                    AsyncImage(
                        model = "${imageFile.toURI()}?v=$previewVersion",
                        contentDescription = "Captured form preview before processing",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(18.dp))
                    )

                    if (cropMode) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val fitted = CoordinateTransform.computeFittedImageRect(
                                containerWidth = size.width,
                                containerHeight = size.height,
                                imageWidth = imageDims.first,
                                imageHeight = imageDims.second
                            )
                            val cropBox = NormalizedBox(
                                x = cropXRange.start,
                                y = cropYRange.start,
                                width = (cropXRange.endInclusive - cropXRange.start).coerceAtLeast(0.1f),
                                height = (cropYRange.endInclusive - cropYRange.start).coerceAtLeast(0.1f)
                            )
                            val displayRect = CoordinateTransform.normalizedToDisplayRect(cropBox, fitted)
                            drawRect(
                                color = Color(0xFF38BDF8).copy(alpha = 0.16f),
                                topLeft = Offset(displayRect.left, displayRect.top),
                                size = Size(displayRect.width, displayRect.height)
                            )
                            drawRect(
                                color = Color(0xFF38BDF8),
                                topLeft = Offset(displayRect.left, displayRect.top),
                                size = Size(displayRect.width, displayRect.height),
                                style = Stroke(width = 4f)
                            )
                        }
                    }
                }

                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                cropMode = !cropMode
                                scale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            },
                            enabled = !isBusy,
                            modifier = Modifier.testTag("camera_crop_toggle_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Crop,
                                contentDescription = "Toggle crop mode",
                                tint = if (cropMode) Color(0xFF38BDF8) else Color.White
                            )
                        }
                        IconButton(
                            onClick = onRotate,
                            enabled = !isBusy,
                            modifier = Modifier.testTag("camera_rotate_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.RotateRight,
                                contentDescription = "Rotate 90 degrees",
                                tint = Color.White
                            )
                        }
                        if (!cropMode && scale > 1f) {
                            IconButton(
                                onClick = {
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Reset zoom",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }

        if (cropMode) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Adjust Crop Frame", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    cropXRange = 0.05f..0.95f
                                    cropYRange = 0.05f..0.55f
                                },
                                label = { Text("Top") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = {
                                    cropXRange = 0.05f..0.95f
                                    cropYRange = 0.45f..0.95f
                                },
                                label = { Text("Bottom") }
                            )
                        }
                    }
                    Text("Horizontal", style = MaterialTheme.typography.labelSmall)
                    RangeSlider(
                        value = cropXRange,
                        onValueChange = { next ->
                            if (next.endInclusive - next.start >= 0.15f) cropXRange = next
                        },
                        valueRange = 0f..1f
                    )
                    Text("Vertical", style = MaterialTheme.typography.labelSmall)
                    RangeSlider(
                        value = cropYRange,
                        onValueChange = { next ->
                            if (next.endInclusive - next.start >= 0.15f) cropYRange = next
                        },
                        valueRange = 0f..1f
                    )
                    Button(
                        onClick = {
                            val box = NormalizedBox(
                                x = cropXRange.start,
                                y = cropYRange.start,
                                width = cropXRange.endInclusive - cropXRange.start,
                                height = cropYRange.endInclusive - cropYRange.start
                            )
                            cropMode = false
                            onCrop(box)
                        },
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("camera_apply_crop_button")
                    ) {
                        Text("Apply Crop")
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onRetake,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
                    .testTag("camera_retake_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(retakeLabel)
            }

            Button(
                onClick = onConfirm,
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
                    .testTag("camera_use_photo_button")
            ) {
                Icon(Icons.Filled.Check, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Use Photo")
            }
        }
    }
}

private fun readImageDimensions(file: File): Pair<Int, Int> {
    return try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        (opts.outWidth.coerceAtLeast(1)) to (opts.outHeight.coerceAtLeast(1))
    } catch (_: Exception) {
        1000 to 1333
    }
}

private fun cropJpegFile(file: File, cropBox: NormalizedBox) {
    try {
        val original = BitmapFactory.decodeFile(file.absolutePath) ?: return
        val x = (cropBox.x.coerceIn(0f, 0.9f) * original.width).toInt()
        val y = (cropBox.y.coerceIn(0f, 0.9f) * original.height).toInt()
        val w = (cropBox.width.coerceIn(0.1f, 1f - cropBox.x) * original.width).toInt()
            .coerceIn(1, original.width - x)
        val h = (cropBox.height.coerceIn(0.1f, 1f - cropBox.y) * original.height).toInt()
            .coerceIn(1, original.height - y)
        val cropped = Bitmap.createBitmap(original, x, y, w, h)
        FileOutputStream(file).use { out ->
            cropped.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        if (cropped !== original) original.recycle()
        cropped.recycle()
    } catch (e: Exception) {
        Log.w(TAG, "Failed to crop captured image: ${e.message}")
    }
}

private fun normalizeExifOrientation(file: File) {
    try {
        val exif = ExifInterface(file.absolutePath)
        val orientation = exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return
        val original = BitmapFactory.decodeFile(file.absolutePath) ?: return
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(
            original, 0, 0, original.width, original.height, matrix, true
        )
        FileOutputStream(file).use { out ->
            rotated.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        if (rotated !== original) {
            original.recycle()
        }
        rotated.recycle()
    } catch (e: Exception) {
        Log.w(TAG, "Failed to normalize EXIF orientation: ${e.message}")
    }
}

private fun rotateJpeg90Degrees(file: File) {
    try {
        val original = BitmapFactory.decodeFile(file.absolutePath) ?: return
        val matrix = Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(
            original, 0, 0, original.width, original.height, matrix, true
        )
        FileOutputStream(file).use { out ->
            rotated.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        if (rotated !== original) {
            original.recycle()
        }
        rotated.recycle()
    } catch (e: Exception) {
        Log.w(TAG, "Failed to rotate captured image: ${e.message}")
    }
}

private fun estimateLowBrightness(file: File): Boolean {
    return try {
        val options = BitmapFactory.Options().apply { inSampleSize = 8 }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, options) ?: return false
        var sumLuma = 0L
        var count = 0
        for (y in 0 until bmp.height step 2) {
            for (x in 0 until bmp.width step 2) {
                val px = bmp.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                sumLuma += (299 * r + 587 * g + 114 * b) / 1000
                count++
            }
        }
        bmp.recycle()
        count > 0 && (sumLuma / count) < 40
    } catch (_: Exception) {
        false
    }
}
