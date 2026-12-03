# PROJECT_STATE — Ultron Capture

Last updated: 2026-12-03

## Architecture (summary)

- **`core/`.** A standalone Kotlin/JVM Gradle build, included with `includeBuild`. It holds:
  - analysis: LocalAnalyzer, DateExtractor, TaskExtractor and the DefaultTaxonomy;
  - search: BM25, ConceptExpander and 384-dimension LocalEmbedder;
  - the ConnectionEngine and GraphLayout;
  - AI providers (OpenAI-compatible, Anthropic, Gemini) with EndpointPolicy and key redaction;
  - AiAnalyzer, which validates AI output;
  - the Assistant (RetrievalPlanner, AssistantEngine, OfflineAssistant);
  - Export (VaultCodec, MarkdownExporter, VaultArchive, ImportSplitter) and Resurfacer.
- **`app/` data layer.**
  - Room database v1: entries with FTS4, categories, tags, tasks, links, chat, ai_usage.
  - `VaultRepository` is the single write path, guarded by a mutex and transactions, and exposes a `snapshot` StateFlow.
  - `SettingsStore` uses prefs for settings and `KeystoreSecretStore` for keys.
  - `AiService` tracks usage; `BackupManager` handles backup and restore.
  - WorkManager runs `ProcessEntryWorker` (4 attempts) and `DailyDigestWorker`.
- **`app/` UI.** Compose with a single `UltronViewModel` and manual DI (`AppContainer`; tests use `UltronApp.replaceContainer`). The screens live in `ui/screens/`. `ShareCaptureActivity` handles SEND and PROCESS_TEXT.
- **`relay/`.** A stdlib Python OpenAI-compatible relay that keeps provider keys server-side.

## Key decisions

- **Capture flow.** The original is saved first, then the on-device analysis is applied immediately. AI runs afterwards in WorkManager and is validated before it is applied. An AI failure keeps the local result.
- **API keys** are encrypted with the Android Keystore and never exported. HTTP is allowed only for private/LAN/Tailscale hosts. There is no vendor backend; RELAY mode is optional.
- **Toolchain.** Kotlin 2.0.21 / KSP 2.0.21-1.0.28 was chosen for Room 2.6.1 compatibility.
- **Build environment.** The dev container cannot reach `dl.google.com`, and the user declined a network change. Android compilation and tests therefore run only in GitHub Actions (`.github/workflows/android.yml`). Check results with `gh api repos/skywa1ker15/ultron/actions/runs` and the check-run annotations. APKs are published to the `capture-latest` prerelease.

## Status

The CI run for HEAD is green:
- core: 56 tests passed;
- app unit tests (Robolectric): 23 passed;
- emulator (API 34): instrumented capture-and-search test passed;
- relay: 7 tests, run locally.

The APK is published to the `capture-latest` release. CI builds and publishes it before running the tests.

## Outstanding / ideas

- Verify the emulator job on CI. If it is flaky, keep it non-blocking.
- Optional: R8 minification for release (rules are in `proguard-rules.pro`; currently off).
- Optional: home-screen widget for capture; voice capture.
