# Building and testing

## Requirements

- JDK 17
- Android SDK with platform 35 (Android Studio Ladybug or newer, or the command-line tools)
- Network access to Google Maven (`dl.google.com`) and Maven Central

Toolchain: Gradle 8.14.3 (wrapper), AGP 8.7.3, Kotlin 2.0.21, KSP, Compose BOM 2024.12, Room 2.6.1 and WorkManager 2.9.1. compileSdk and targetSdk are 35; minSdk is 26.

## Commands

```bash
./gradlew -p core test                  # pure-Kotlin engine tests (no Android SDK needed)
./gradlew :app:testDebugUnitTest        # Robolectric: Room/FTS, repository, AI pipeline, backup, Compose UI flows
./gradlew :app:assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease          # app/build/outputs/apk/release/app-release.apk
./gradlew :app:connectedDebugAndroidTest   # instrumented test on a connected device or emulator
python3 -m unittest relay/test_relay.py    # relay server
```

`core/` is a standalone Gradle build that the app pulls in with `includeBuild("core")`. It depends only on Kotlin, kotlinx.serialization, coroutines and OkHttp, so the intelligence engine can be built and tested without the Android SDK.

## Continuous integration

`.github/workflows/android.yml` runs on every push. The **build** job does the following:

1. Runs the core tests, then the app unit tests.
2. Builds the debug and release APKs.
3. On failure, annotates the run with compiler errors and the failing test names.
4. Uploads test reports and the APKs as artifacts.
5. On push, publishes the APKs to the **`capture-latest`** prerelease.

The **emulator** job then boots an API 34 emulator and runs the instrumented capture → search test.

## Release signing

Without configuration, release APKs are signed with the debug key, so CI output can be installed directly. To sign with your own key, set these environment variables (as CI secrets, for example):

| Variable | Value |
|---|---|
| `ULTRON_KEYSTORE` | path to the `.jks` file |
| `ULTRON_KEYSTORE_PASSWORD` | keystore password |
| `ULTRON_KEY_ALIAS` | key alias |
| `ULTRON_KEY_PASSWORD` | key password |

Never commit keystores: `*.jks` and `*.keystore` are git-ignored.

## Test coverage

| Area | Where |
|---|---|
| Text processing, taxonomy, categorisation, title/summary, date and task extraction, knowledge types | `core/src/test/.../AnalysisTest.kt` |
| BM25 + semantic search ("my laptop graphics card" → RTX 2050), filters, sorting, duplicates, graph layout | `core/src/test/.../SearchAndGraphTest.kt` |
| Provider wire formats (OpenAI, Anthropic, Gemini) against a mock server, error mapping, key redaction, endpoint policy, AI output validation (invented dates, ids and categories are dropped), assistant citations | `core/src/test/.../AiTest.kt` |
| Export, import and archive round trips | `core/src/test/.../ExportTest.kt` |
| Room/FTS, capture pipeline, AI success/failure/garbage, edits, merge, trash, category operations, tasks, links, assistant, stats | `app/src/test/.../RepositoryTest.kt` |
| Backup ZIP round trip; exports never contain keys | `app/src/test/.../BackupTest.kt` |
| Real MainActivity UI: capture → history → inbox approve, quick-capture sheet → entry → semantic search, all tabs | `app/src/test/.../CaptureFlowUiTest.kt` |
| On-device end-to-end | `app/src/androidTest/.../CaptureInstrumentedTest.kt` |
