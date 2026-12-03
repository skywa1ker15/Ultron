# ULTRON CAPTURE

An AI-powered personal knowledge organiser for Android. You can dump anything into it: thoughts, research, code, tasks, articles or links shared from other apps. Ultron then:

- files each capture into a category and subcategory;
- gives it a title and tags;
- extracts tasks and deadlines;
- tells facts apart from opinions and ideas;
- links it to related knowledge.

You can then search your vault by meaning, explore it as a graph, and ask an assistant that answers only from what you've captured.

**Local first.** Everything lives in an on-device SQLite database and works fully offline. AI is optional. You can use Gemini, Claude, OpenAI, a local model (Ollama or LM Studio) or your own relay. AI only improves the on-device result; it never replaces your original text.

## Install

1. **Get the APK.** Download `ultron-capture-release.apk` from the repository's **Releases → "Ultron Capture (latest build)"**. Alternatively, take it from the `ultron-capture-apk` artifact of the latest **Android build** workflow run.
2. **Allow the install.** On your phone (Android 8.0 or newer), allow your browser or file manager to install unknown apps.
3. **Open the APK and install.**
4. **Optional:** open **Settings** (gear icon on Home) to connect an AI provider. See [docs/AI_PROVIDERS.md](docs/AI_PROVIDERS.md).

Each CI build is signed with the CI's debug key unless a release keystore is configured (see [docs/BUILD.md](docs/BUILD.md)). Android only lets you update an installed app with an APK signed by the same key. If an update refuses to install, export a backup, uninstall, install the new APK, then restore.

## Using it

| Where | What |
|---|---|
| **Home** | Big capture box (paste, optional title). Shows stats, inbox status, tasks due soon, daily resurfaced entries and capture history. |
| **＋ button** | Quick capture from any screen. |
| **Share menu** | Share text from any app, or select text and choose **Ultron**, to capture it. |
| **Vault** | Categories and subcategories with counts, plus Inbox, Favourites, Tasks and Trash. The ⋮ menu lets you rename, add a subcategory, reorder, move, promote, merge or delete. Deleting a category never deletes entries. |
| **Search** | Keyword plus meaning-based search: "my laptop graphics card" finds "RTX 2050". Filter by category, tag, type, date and favourites. Sort by relevance, date or references. |
| **Connections** | Interactive knowledge graph. Pinch and drag to explore, tap a node, use **Focus** to show its neighbours, and filter by category. |
| **Assistant** | Ask questions about your knowledge. Answers cite entries as chips you can tap. Without AI it gives retrieval-only answers. |
| **Entry** | Summary, key points, tasks, dates and deadlines, opinions and speculation, tags, related entries with reasons, and the untouched original text. From here you can edit, move, merge, link, re-analyse, share as Markdown, favourite or delete (30-day trash). |
| **Inbox** | New captures wait here for approval. Turn on **Organise automatically** to skip this step. |
| **Settings** | AI provider, organisation toggles, daily review notification, backup and restore, export (JSON, Markdown), bulk import of .txt, .md and .json files, the AI usage log, and statistics. |

## Documentation

- [docs/AI_PROVIDERS.md](docs/AI_PROVIDERS.md): connecting Gemini, Claude, OpenAI, local models, or the relay that keeps keys off your phone.
- [docs/DATABASE.md](docs/DATABASE.md): database schema and data guarantees.
- [docs/BACKUP.md](docs/BACKUP.md): backup, restore, export and import.
- [docs/BUILD.md](docs/BUILD.md): building from source, CI, tests and release signing.
- [relay/](relay/): the optional key-holding relay server.

## Project layout

```
core/    Pure-Kotlin engine (no Android): analysis, taxonomy, date/task extraction,
         search (BM25 + concept expansion + local embeddings), graph, AI providers,
         AI validation, assistant, export formats. Fully unit-tested on the JVM.
app/     Android app: Room database, repository, WorkManager jobs, Compose UI,
         share intake, backup. Robolectric + Compose UI tests; emulator test.
relay/   Optional Python (stdlib) relay that holds your provider key server-side.
```
