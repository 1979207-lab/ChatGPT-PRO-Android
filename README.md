# ChatGPT PRO for Android

Native Android application built with Kotlin and Jetpack Compose.

## Current status
The first UI foundation is committed: chat screen, free/OpenAI mode selector, light/dark theme toggle, settings dialog, and GitHub Actions debug APK workflow.

## Planned integrations
- Free third-party model provider (for example Groq, subject to its current free quota and terms).
- Optional OpenAI API connection (requires a separately billed API key).
- Conversation history, projects, attachments and image analysis, voice, image generation and web search.

The two provider modes are distinct. Free third-party models are not OpenAI models. The app must never silently fall back to a paid provider.

## Build APK
Open **Actions → Build ChatGPT PRO APK → Run workflow**. When the workflow succeeds, download the `ChatGPT-PRO-debug` artifact.

## Security
Never commit API keys or passwords. A production version should route provider calls through a protected backend; do not put secret keys in the APK.

## Android
- Minimum Android: 8.0 (API 26)
- Package: `com.lab.chatgptpro`
- Build: GitHub Actions; Android Studio is not required.
