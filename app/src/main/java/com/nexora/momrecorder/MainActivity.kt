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
import org.json.JSONArray
import org.json.JSONObject

private data class MeetingRecord(
    val id: String, val title: String, val date: String, val attendees: String,
    val agenda: String, val transcript: String, val minutes: String, val audioPath: String
)

class MainActivity : ComponentActivity() {
    private var recorder: MediaRecorder? = null
    private var speech: SpeechRecognizer? = null
    private var audioFile: File? = null
    private val transcript = mutableStateOf("")
    private val status = mutableStateOf("Ready")
    private val recording = mutableStateOf(false)
    private val mode = mutableStateOf("Offline")
    private val language = mutableStateOf("ms-MY")
    private val meetingTitle = mutableStateOf("Minutes of Meeting")
    private val attendees = mutableStateOf("")
    private val agenda = mutableStateOf("")
    private val momDraft = mutableStateOf("")
    private val history = mutableStateListOf<MeetingRecord>()
    private var currentMeetingId = ""

    private val docxLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
    ) { uri ->
        if (uri != null) try {
            contentResolver.openOutputStream(uri)?.use { MoMExporter.writeDocx(it, meetingTitle.value, momDraft.value) }
            status.value = "Word document exported."
        } catch (e: Exception) { status.value = "Word export failed: ${e.localizedMessage}" }
    }
    private val pdfLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) try {
            contentResolver.openOutputStream(uri)?.use { MoMExporter.writePdf(it, meetingTitle.value, momDraft.value) }
            status.value = "PDF document exported."
        } catch (e: Exception) { status.value = "PDF export failed: ${e.localizedMessage}" }
    }

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startMeeting() else status.value = "Microphone permission is required."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        history.addAll(readMeetingHistory())
        setContent { MoMScreen() }
    }

    private fun startMeeting() {
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            currentMeetingId = stamp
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
            override fun onError(error: Int) {
                status.value = "Audio is still recording. Speech recognition paused (code $error)."
                if (recording.value) android.os.Handler(mainLooper).postDelayed({ if (recording.value) listenAgain() }, 900)
            }
            override fun onResults(results: Bundle?) {
                val lines = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (lines.isNotEmpty()) transcript.value = (transcript.value + " " + lines.first()).trim()
                if (recording.value) listenAgain()
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val lines = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (lines.isNotEmpty()) status.value = "Live recognition: ${lines.first()}"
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
        try { speech?.startListening(intent) } catch (_: Exception) {
            status.value = "Recording continues; speech service unavailable."
        }
    }

    private fun stopMeeting() {
        recording.value = false
        try { speech?.stopListening(); speech?.destroy() } catch (_: Exception) {}
        speech = null
        try { recorder?.stop() } catch (_: Exception) {}
        recorder?.release()
        recorder = null
        saveCurrentMeeting()
        status.value = "Recording and meeting saved: ${audioFile?.name ?: "unknown"}"
    }


    private fun readMeetingHistory(): List<MeetingRecord> {
        return try {
            val raw = getSharedPreferences("mom_history", MODE_PRIVATE).getString("records", "[]") ?: "[]"
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                MeetingRecord(o.optString("id"), o.optString("title"), o.optString("date"),
                    o.optString("attendees"), o.optString("agenda"), o.optString("transcript"),
                    o.optString("minutes"), o.optString("audioPath"))
            }.sortedByDescending { it.id }
        } catch (_: Exception) { emptyList() }
    }

    private fun persistMeetingHistory() {
        val array = JSONArray()
        history.forEach { r ->
            array.put(JSONObject().apply {
                put("id", r.id); put("title", r.title); put("date", r.date)
                put("attendees", r.attendees); put("agenda", r.agenda)
                put("transcript", r.transcript); put("minutes", r.minutes)
                put("audioPath", r.audioPath)
            })
        }
        getSharedPreferences("mom_history", MODE_PRIVATE).edit().putString("records", array.toString()).apply()
    }

    private fun saveCurrentMeeting() {
        if (currentMeetingId.isBlank()) currentMeetingId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val date = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date())
        val record = MeetingRecord(currentMeetingId, meetingTitle.value.ifBlank { "Minutes of Meeting" },
            date, attendees.value, agenda.value, transcript.value, momDraft.value, audioFile?.absolutePath ?: "")
        val index = history.indexOfFirst { it.id == record.id }
        if (index >= 0) history[index] = record else history.add(0, record)
        persistMeetingHistory()
    }

    private fun openMeeting(record: MeetingRecord) {
        currentMeetingId = record.id
        meetingTitle.value = record.title
        attendees.value = record.attendees
        agenda.value = record.agenda
        transcript.value = record.transcript
        momDraft.value = record.minutes
        audioFile = if (record.audioPath.isNotBlank()) File(record.audioPath) else null
        status.value = if (audioFile?.exists() == true) "Loaded meeting. Original audio is available on this device." else "Loaded meeting. Original audio file is unavailable."
    }

    private fun deleteMeeting(record: MeetingRecord) {
        history.removeAll { it.id == record.id }
        persistMeetingHistory()
        status.value = "Meeting removed from history."
    }

    private fun generateMoM() {
        val date = SimpleDateFormat("dd MMMM yyyy, HH:mm", Locale.getDefault()).format(Date())
        val raw = transcript.value.trim()
        val sentences = raw.split(Regex("(?<=[.!?])\\s+|\\n+")).map { it.trim() }.filter { it.isNotBlank() }
        val decisionWords = listOf("decided", "decision", "agreed", "diputuskan", "bersetuju", "keputusan")
        val actionWords = listOf("action", "will ", "shall ", "perlu", "akan ", "tindakan", "follow up")
        val decisions = sentences.filter { s -> decisionWords.any { s.contains(it, true) } }
        val actions = sentences.filter { s -> actionWords.any { s.contains(it, true) } }
        momDraft.value = buildString {
            appendLine("Date: $date")
            appendLine("Attendees: ${attendees.value.ifBlank { "To be completed" }}")
            appendLine("Agenda: ${agenda.value.ifBlank { "To be completed" }}")
            appendLine()
            appendLine("1. DISCUSSION")
            appendLine(if (sentences.isEmpty()) "Transcript is empty. Add meeting notes manually." else sentences.joinToString("\n") { "• $it" })
            appendLine()
            appendLine("2. DECISIONS")
            appendLine(if (decisions.isEmpty()) "To be confirmed by meeting owner." else decisions.joinToString("\n") { "• $it" })
            appendLine()
            appendLine("3. ACTION ITEMS")
            appendLine(if (actions.isEmpty()) "No action items detected. Please review and add owners/due dates." else actions.joinToString("\n") { "• $it — Owner: ______ — Due: ______" })
            appendLine()
            appendLine("4. NEXT MEETING")
            appendLine("Date / time: ____________________")
        }
        status.value = "MoM draft generated. Review and edit before sharing."
        saveCurrentMeeting()
    }

    @Composable
    private fun MoMScreen() {
        MaterialTheme {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("AI MoM Recorder", style = MaterialTheme.typography.headlineMedium)
                Text("Record meetings, review the transcript and prepare editable minutes.")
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
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (recording.value) "Stop meeting" else "Start recording")
                }
                Text(status.value, style = MaterialTheme.typography.bodyMedium)
                Text("Transcript", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    value = transcript.value, onValueChange = { transcript.value = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
                    placeholder = { Text("Recognized speech appears here. You can edit it.") }
                )
                Divider()
                Text("Meeting details", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(value = meetingTitle.value, onValueChange = { meetingTitle.value = it }, label = { Text("Meeting title") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = attendees.value, onValueChange = { attendees.value = it }, label = { Text("Attendees") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = agenda.value, onValueChange = { agenda.value = it }, label = { Text("Agenda") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { generateMoM() }, modifier = Modifier.fillMaxWidth()) { Text("Generate MoM draft") }
                OutlinedButton(onClick = { saveCurrentMeeting() }, modifier = Modifier.fillMaxWidth()) { Text("Save meeting") }
                if (momDraft.value.isNotBlank()) {
                    Text("Minutes of Meeting — editable draft", style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(value = momDraft.value, onValueChange = { momDraft.value = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { docxLauncher.launch("Meeting_Minutes.docx") }, modifier = Modifier.weight(1f)) { Text("Export Word") }
                        OutlinedButton(onClick = { pdfLauncher.launch("Meeting_Minutes.pdf") }, modifier = Modifier.weight(1f)) { Text("Export PDF") }
                    }
                }
                Divider()
                Text("Meeting history", style = MaterialTheme.typography.titleLarge)
                if (history.isEmpty()) {
                    Text("No saved meetings yet.", style = MaterialTheme.typography.bodySmall)
                } else {
                    history.forEach { item ->
                        Card(modifier = Modifier.fillMaxWidth(), onClick = { openMeeting(item) }) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium)
                                Text(item.date, style = MaterialTheme.typography.bodySmall)
                                Text("Transcript: ${if (item.transcript.isBlank()) "Empty" else "${item.transcript.length} characters"} · Audio: ${if (item.audioPath.isNotBlank() && File(item.audioPath).exists()) "Available" else "Unavailable"}", style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { openMeeting(item) }) { Text("Open") }
                                    TextButton(onClick = { deleteMeeting(item) }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
                Text(
                    "Audio is saved locally. Offline recognition depends on Android's speech provider and installed language packs. Generated minutes are a draft: verify decisions, owners and due dates.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }

    override fun onDestroy() {
        if (recording.value) stopMeeting()
        super.onDestroy()
    }
}
