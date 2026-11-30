package com.example.audio

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import java.io.File

private const val TAG = "AudioCaptureManager"

class AudioCaptureManager(context: Context) {

    private val appContext = context.applicationContext
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null

    fun startRecording(): Boolean {
        stopAndDiscard()
        return try {
            val tempDir = File(appContext.cacheDir, "voicesahay_audio").apply { mkdirs() }
            val outFile = File(tempDir, "answer_${System.currentTimeMillis()}.m4a")
            val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appContext)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16000)
                setAudioEncodingBitRate(32000)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            recorder = mediaRecorder
            currentFile = outFile
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start audio recording", e)
            stopAndDiscard()
            false
        }
    }

    fun stopAndReadBytes(): ByteArray? {
        val file = currentFile
        try {
            recorder?.apply {
                stop()
                release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping recorder cleanly: ${e.message}")
            try {
                recorder?.release()
            } catch (_: Exception) {}
        } finally {
            recorder = null
        }

        return try {
            val bytes = if (file != null && file.exists() && file.length() > 0L) {
                file.readBytes()
            } else {
                null
            }
            file?.delete()
            currentFile = null
            bytes
        } catch (e: Exception) {
            Log.e(TAG, "Failed reading recorded audio bytes", e)
            file?.delete()
            currentFile = null
            null
        }
    }

    fun stopAndDiscard() {
        try {
            recorder?.apply {
                stop()
                release()
            }
        } catch (_: Exception) {
            try {
                recorder?.release()
            } catch (_: Exception) {}
        } finally {
            recorder = null
            currentFile?.delete()
            currentFile = null
        }
    }

    fun clearAllCachedAudio() {
        stopAndDiscard()
        val tempDir = File(appContext.cacheDir, "voicesahay_audio")
        if (tempDir.exists()) {
            tempDir.deleteRecursively()
        }
    }
}
