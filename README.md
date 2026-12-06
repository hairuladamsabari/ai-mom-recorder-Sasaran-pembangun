# AI MoM Recorder

Native Android Kotlin application for recording meetings and preparing editable Minutes of Meeting.

## Current implementation
- Android app shell with Malay and English language selection.
- Start/stop microphone recording; original audio is saved in app-private storage.
- Live speech recognition through the Android speech recognition service.
- Offline preference and online mode selection (actual offline availability depends on the device speech provider and installed language packs).
- Editable transcript area.
- GitHub Actions workflow to build a debug APK and publish it as a workflow artifact.

## Online + offline behaviour
- Recording is local and does not require internet.
- Offline recognition is requested using Android's offline preference; it is only available if the device speech service supports the selected language and has the required language data installed.
- Online recognition uses the device's network-backed speech service when available.
- The app keeps the original audio file so transcription can be retried later.

## Planned next development
- Persistent meeting history and metadata.
- Reliable long-meeting transcription pipeline and transcript/audio synchronisation.
- Structured MoM generation (agenda, discussion, decisions, action items, owner and due date).
- DOCX and PDF export.
- Permission, storage, lifecycle and device testing.

## Build
GitHub Actions: open the repository Actions tab and run Android APK (or wait for a push-triggered build). Download the ai-mom-recorder-debug-apk artifact from a successful workflow run.
