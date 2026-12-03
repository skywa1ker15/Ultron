# PROJECT_STATE — Ultron Capture

Last updated: 2026-12-03 (redesign / upgrade build)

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
  - Room database v2 (migration `MIGRATION_1_2`; v1 schema is committed in `app/schemas`): entries with FTS4, categories, tags, tasks, links, chat, ai_usage and `activity_log`. New entry columns: `organizedContent`, `urls`, `archivedAt`.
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

## Redesign (this upgrade)

- **Navigation.** Five tabs: Home, Knowledge, Activity, Visuals, Settings, plus a floating quick-capture button. Pushed screens: entry, inbox ("Needs review"), trash ("Recently deleted"), category manager (`vault` route), connections graph, assistant, advanced search, export centre (`export/{scope}`: `all`, `cat:ID`, `sel`, `entry:ID`).
- **Organise flow.** `UltronViewModel.organise` → `VaultRepository.capture` saves the original first, then the on-device analysis. It also stores clean Markdown (`organizedContent`, same wording, built by `ContentStructurer`) and extracted links. Low-confidence results (<0.4) and duplicates go to Needs review instead of being filed silently. The input box is only cleared on success. AI refinement still runs afterwards in WorkManager, and an AI rewrite is accepted only if `Coverage.isFaithful` passes (no numbers, links or addresses lost).
- **Archive** = `archivedAt` set. Archived entries are hidden from the library, search, stats and graph (`VaultSnapshot.archived`). Trash = `deletedAt`, kept 30 days.
- **Activity log.** `VaultRepository.log(...)` writes to `activity_log`; the Activity tab reads it.
- **Statistics** come only from stored entries via `core/stats/Insights` and `VaultRepository.stats`. Nothing is hard-coded.
- **Export.** `core/export`: `ExportRenderer` (TXT, CSV, Markdown, subset, manifest) and `VaultArchive` (ZIP with category folders and a manifest). The app's `ExportService` builds the file in cache, verifies it (existence, size, and for JSON/ZIP a re-parse), and only then offers "Save to device" (SAF) or "Share" (FileProvider). Success is reported only after the copy is verified. CSV cells are neutralised against spreadsheet formula injection.
- **Theme.** `UltronColors` reads through getters (`light`, `accent`), and `UltronTheme(theme, accent, motion)` re-keys the tree on change. `LocalReducedMotion` disables shimmer, counters and aura movement.

## Testing

- `core/` (JVM): `./gradlew -p core test` locally.
- App tests need Android SDK: CI only. Check results with `gh api repos/skywa1ker15/ultron/actions/runs` and the check-run annotations.
- `MigrationAndFeaturesTest` builds a real v1 database from `app/schemas/.../1.json` and lets Room validate the migrated v2 file.

## Status

CI is green for the redesign (`d30ffdc`):
- core: 72 tests passed (locally and in CI);
- app unit tests (Robolectric), including the Room v1→v2 migration, archive/bulk/duplicate/activity, export in every format and review rules: passed;
- emulator (API 34): instrumented capture-and-search test passed;
- build targets compileSdk/targetSdk 36 (Android 16); `android.suppressUnsupportedCompileSdk=36` silences the AGP 8.7 notice.

The APK is published to the `capture-latest` release. Robolectric runtimes (Android 14 and 15) are resolved by Gradle and used offline, because Robolectric's own downloader failed on CI runners. Room schemas v1 and v2 are committed under `app/schemas`. Gradle's build cache restores KSP output without rewriting the schema dir. To regenerate a schema, run `kspDebugKotlin --rerun-tasks --no-build-cache` in CI.

## Outstanding / ideas

- Verify the emulator job on CI. If it is flaky, keep it non-blocking.
- Optional: R8 minification for release (rules are in `proguard-rules.pro`; currently off).
- Optional: home-screen widget for capture; voice capture.
- Not done: Compose UI test for the new Knowledge bulk-selection flow and the export screen (repository-level tests cover the logic). The Visuals map and charts have no automated visual tests.
- Not done: AI-enhanced duplicate/relationship suggestions beyond the existing on-device engine; the AI organised-content path is covered by core unit tests only (no live provider test).

## Icon + glass UI pass
- Launcher icon from user's red mask logo (adaptive fg/mono in drawable-nodpi, legacy mipmaps); notification small icon uses ic_launcher_mono.
- GlassCard: specular top highlight, press spring, highlight glow + sheen sweep; root AuraBackground behind transparent Scaffolds; glass nav bar; ParticleBurst available in Fx.kt (not yet wired to Organise success).
