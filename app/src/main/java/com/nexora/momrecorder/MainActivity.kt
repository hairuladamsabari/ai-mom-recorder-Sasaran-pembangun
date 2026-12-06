package com.nexora.momrecorder

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var recorder: MediaRecorder? = null
    private var speech: SpeechRecognizer? = null
    private var audioFile: File? = null
    private val transcript = mutableStateOf("")
    private val status = mutableStateOf("Ready")
    private val recording = mutableStateOf(false)
    private val mode = mutableStateOf("Offline")
    private val language = mutableStateOf("ms-MY")

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startMeeting() else status.value = "Microphone permission is required."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MoMScreen() }
    }

    private fun startMeeting() {
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            audioFile = File(getExternalFilesDir(null), "Meeting_$stamp.m4a")
            recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            recorder?.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOutputFile(audioFile!!.absolutePath)
                prepare()
                start()
            }
            recording.value = true
            status.value = "Recording audio locally…"
            startTranscription()
        } catch (e: Exception) {
            status.value = "Could not start recording: ${e.localizedMessage}"
            recording.value = false
            recorder?.release()
            recorder = null
        }
    }

    private fun startTranscription() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.value = "Audio is recording. Speech recognition is unavailable on this device."
            return
        }
        speech = SpeechRecognizer.createSpeechRecognizer(this)
        speech?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { status.value = "Listening and recording…" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) { status.value = "Audio saved. Transcription paused (code $error)." }
            override fun onResults(results: Bundle?) {
                val lines = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (lines.isNotEmpty()) transcript.value = (transcript.value + " " + lines.first()).trim()
                if (recording.value) listenAgain()
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val lines = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (lines.isNotEmpty()) status.value = "Live: ${lines.first()}"
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        listenAgain()
    }

    private fun listenAgain() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.value)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, mode.value == "Offline")
        }
        try { speech?.startListening(intent) } catch (_: Exception) { status.value = "Recording continues; speech service unavailable." }
    }

    private fun stopMeeting() {
        recording.value = false
        try { speech?.stopListening(); speech?.destroy() } catch (_: Exception) {}
        speech = null
        try { recorder?.stop() } catch (_: Exception) {}
        recorder?.release()
        recorder = null
        status.value = "Saved audio: ${audioFile?.name ?: "unknown"}"
    }

    @Composable
    private fun MoMScreen() {
        MaterialTheme {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("AI MoM Recorder", style = MaterialTheme.typography.headlineMedium)
                Text("Record first. Keep the original audio safely on this device.")
                Text("Transcription mode", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode.value == "Offline", onClick = { mode.value = "Offline" }, label = { Text("Offline") })
                    FilterChip(selected = mode.value == "Online", onClick = { mode.value = "Online" }, label = { Text("Online") })
                }
                Text("Language")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = language.value == "ms-MY", onClick = { language.value = "ms-MY" }, label = { Text("Malay") })
                    FilterChip(selected = language.value == "en-US", onClick = { language.value = "en-US" }, label = { Text("English") })
                }
                Button(onClick = {
                    if (recording.value) stopMeeting()
                    else if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startMeeting()
                    else permissionRequest.launch(Manifest.permission.RECORD_AUDIO)
                }, modifier = Modifier.fillMaxWidth()) { Text(if (recording.value) "Stop meeting" else "Start recording") }
                Text(status.value, style = MaterialTheme.typography.bodyMedium)
                Text("Transcript", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(value = transcript.value, onValueChange = { transcript.value = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp), placeholder = { Text("Recognized speech will appear here. You can edit it.") })
                Text("Meeting audio is stored locally in the app's private files. Android speech services and downloaded language packs determine whether offline recognition is available.")
            }
        }
    }

    override fun onDestroy() {
        if (recording.value) stopMeeting()
        super.onDestroy()
    }
}
