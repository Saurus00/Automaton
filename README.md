# Android Local LLM Automator

A minimal Android app (Kotlin + Jetpack Compose) that runs **on-device LLM inference** (via MediaPipe GenAI) and executes **device automations** (via `AccessibilityService` and `PackageManager`).

Built to stay **tiny**:
- Targets `arm64-v8a` only.
- Keeps LLM model weights outside the APK (pick a `.task` / `.bin` model from your phone's storage).
- Includes a **GitHub Actions** workflow so you can compile the APK in the cloud with **0 MB** of Android SDK installed on your PC.

## Build the APK with GitHub Actions (No Local SDK Needed)
1. Push this folder to a GitHub repository (`main` branch).
2. Open your repo on GitHub → **Actions** tab → **Build Android APK**.
3. Wait for the build to finish, then download the `app-debug` artifact (`app-debug.apk`).
4. Install `app-debug.apk` on your Android phone.

## Using the App
1. Open **Local Automator** and tap **Enable** on **Accessibility Control** → enable *Local Automator Control* in Android Settings.
2. *(Optional)* Tap **Pick Model** to load a quantized MediaPipe `.task` / `.bin` model (e.g. Gemma 2B / 1B int4) from your phone storage.
   - Without a model loaded, the app still works with direct fallback commands like `open Settings`, `tap Wi-Fi`, `scroll down`, `go back`, `go home`.
3. Enter a goal and tap **Run Automation**.
