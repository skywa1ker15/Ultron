# Backup, restore, export and import

Backup, restore, export and import are all under **Settings → Your data**. Files are saved and opened through Android's file picker, so you can store them on the device, an SD card, Google Drive, or any other document provider.

## Full backup (.zip)

A full backup is the recommended option. The archive contains:

- `vault.json`: the complete portable vault (see below);
- `markdown/…`: one Markdown file per entry;
- `database/ultron.db`: a checkpointed copy of the SQLite database, for forensic recovery.

API keys are **never** included.

## Restore

**Settings → Restore backup** accepts a `.zip` backup or a `.json` export.

1. **Safety backup.** Before replacing anything, Ultron writes a backup of the current vault to app storage under `safety-backups/`. It keeps the latest five.
2. **Validation.** The file is checked: it must have format `ultron-capture-vault` and a supported version, and its references must be consistent.
3. **Replace.** The vault is replaced in a single transaction. If anything fails, the old vault stays as it was.

## Export formats

- **JSON** (`ultron-vault-*.json`). This is the documented, versioned format `ultron-capture-vault` v1. It contains categories, entries (original text and organised fields), tags, tasks and links. Any tool can read it.
- **Markdown** (`ultron-markdown-*.zip`). This export suits Obsidian and other Markdown tools. It has one `.md` file per entry, grouped in category folders, with:
  - YAML front matter (title, category, tags, type, dates);
  - the summary and key points;
  - tasks as checkboxes;
  - related entries as `[[wikilinks]]`;
  - the full original text.
- **Single entry.** On an entry's screen, choose **⋮ → Share as Markdown**.

## Bulk import

**Settings → Bulk import text files** takes one or more text, Markdown or JSON files, up to 5 MB each.

- **Splitting.** A file is split into separate captures on separator lines made of `---`, `===` or `***`. YAML front matter at the top of a file is skipped. A file with no separators becomes a single capture, titled after the file name.
- **File types.** Binary files are rejected. JSON files are captured as text: to load an Ultron export, use **Restore backup**.

Imported captures go through the normal pipeline: on-device analysis, the inbox, and AI if it is configured.

## Android system backup

If Android backup is enabled, the database and non-secret settings can be included. The encrypted key file is excluded, because its Keystore key cannot be moved to another device. After a device transfer, re-enter your API key.
