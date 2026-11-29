# LiveTranslator — Native Android App (Kotlin + Jetpack Compose)

LiveTranslator captures internal playback audio from YouTube, Reels, and other supported Android apps (Android 10 / API 29+), transcribes speech, translates it into your chosen language, and displays draggable subtitles in a floating overlay.

## Requirements

- **Android Studio Ladybug (2024.2+) or newer**
- **JDK 17** (bundled with Android Studio)
- **A real Android phone running Android 10 (API 29) or newer** with USB Debugging enabled (Android emulators often do not output real app playback audio cleanly)

---

## Step-by-Step Beginner Guide (4 Stages)

### Stage 1: Open & Verify the User Interface
1. Download and unzip `LiveTranslator-Android.zip`.
2. Open **Android Studio** → **Open** → select the unzipped `LiveTranslator` folder.
3. Wait for **Gradle Sync** to finish automatically (no manual file edits needed).
4. Connect your Android phone via USB and click **Run ▶**.
5. **Test Stage 1**:
   - Confirm the dark Material 3 UI opens showing **LiveTranslator**, **Status: Ready**, **Source Language (Auto Detect)**, **Target Subtitle Language (Hindi)**, **Start Translation**, **Stop Translation**, and **Subtitle Preview**.
   - Tap the **Settings** gear icon, adjust font size, background opacity, and text color, and verify the preview updates immediately.

### Stage 2: Test Real Playback Audio Capture
1. On the Home screen, tap **Start Translation**.
2. Approve **Notifications** (Android 13+), **Record Audio**, and the Android **"Start recording or casting?"** (`MediaProjection`) prompt.
3. **Test Stage 2**:
   - Confirm the status changes to **Listening** and the persistent foreground notification appears with a **Stop Translation** button.
   - Open **YouTube** and play an English video with volume turned up.
   - If you open a DRM-protected app (such as Netflix or Spotify) that blocks `AudioPlaybackCapture`, LiveTranslator will detect digital silence and show an honest warning rather than pretending audio was captured.
   - Tap **Stop Translation** from the notification or app to confirm capture stops cleanly and never reuses an expired `MediaProjection` token.

### Stage 3: Test Real Speech Recognition & Translation
1. Open **Settings** → **Secure Translation Backend** and tap **Test Server**.
2. Confirm you receive a real **Connected (gemini-3.5-transcribe + gemini-4-hydrogen)** response from the backend proxy (zero API keys are embedded inside the APK).
3. Return to the Home screen, select **Auto Detect → Hindi** (or Spanish, French, etc.), and tap **Start Translation**.
4. Play an English YouTube video and expand **Transcript Log** to inspect both the original recognized text and translated subtitles with real API latency.

### Stage 4: Test the Floating Subtitle Overlay
1. Tap **Enable** on the **Floating subtitles permission** card (or **Settings → Display Over Other Apps**).
2. Enable **Allow display over other apps** for LiveTranslator, then return to the app.
3. Tap **Start Translation** and switch to **YouTube** or **Instagram Reels**.
4. **Test Stage 4**:
   - Confirm translated subtitles float above the video without blocking taps to the video player.
   - Drag the subtitle bar anywhere on screen using its drag handle.
   - Tap the red **×** icon on the overlay (or **Stop Translation** in the notification) and verify both the overlay and audio capture stop immediately.

---

## Security & Privacy Architecture

- **No hardcoded secrets**: `GEMINI_API_KEY` is never placed in the APK or `BuildConfig`.
- **Two supported secure backends**:
  1. **Included HTTPS Backend Proxy** (configured by default in `app/build.gradle.kts`, overridable in `local.properties` or the in-app Settings screen).
  2. **Firebase AI Logic + App Check** (see `FIREBASE_AI_LOGIC_SETUP.md` in this folder).
- **Audio privacy**: Only internal playback audio (`USAGE_MEDIA`, `USAGE_GAME`, `USAGE_UNKNOWN`) is read in memory while active. LiveTranslator never records microphone conversations or saves audio files to device storage.
