# Alternative Secure Backend: Firebase AI Logic + App Check

By default, LiveTranslator routes audio chunks over HTTPS to the included Express backend (`POST /api/translate-audio`), which keeps `GEMINI_API_KEY` strictly on the server.

If you prefer a serverless Firebase setup using **Firebase AI Logic** with **Firebase App Check**, follow these steps:

## 1. Firebase Console Setup
1. Create a project at https://console.firebase.google.com/ and register an Android app with package name `com.livetranslator.app`.
2. Download `google-services.json` and place it into `app/google-services.json`.
3. Enable **Firebase AI Logic** (Gemini Developer API backend) in the Firebase Console.
4. Enable **Firebase App Check** and register your Android app with **Play Integrity** (for production) or the Debug provider (for local testing).

## 2. Gradle Dependencies (`app/build.gradle.kts`)
Add the Google Services plugin and Firebase BOM + AI Logic + App Check dependencies:

```kotlin
plugins {
    id("com.google.gms.google-services")
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.10.0"))
    implementation("com.google.firebase:firebase-ai")
    implementation("com.google.firebase:firebase-appcheck-playintegrity")
}
```

## 3. Replace `TranslationApiClient.translateAudioChunk`
Initialize Firebase App Check in an `Application` subclass, then call `Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel("gemini-2.5-flash")` passing `inlineData(wavAudioBytes, "audio/wav")` alongside the structured JSON translation prompt. No Gemini API key is ever hardcoded into the APK.
