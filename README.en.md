# LeafBook

A small open-source e-book reader for Android. Offline first: no account, no ads, no telemetry.
Your books stay on your phone (or on your own WebDAV server, if you let sync carry them), and the assistant can use your own API key.

> Status: 0.1 (MVP). The modules carry 433 unit tests (JVM and Robolectric) and
> both the debug and the R8-shrunk release APK build, but the app **has not been run on a real
> device or emulator yet**. Treat it as a readable, hackable base rather than a polished product.

## What it does

- **Formats**: EPUB 2/3 (navigation, covers, popup footnotes, SVG fallback), TXT (BOM, automatic
  GB18030/Big5/Shift_JIS/EUC-KR/Cyrillic/Western detection, hard-wrap reflow, chapter detection),
  FB2 (including `.fb2.zip`, notes bodies), Markdown (headings as chapters, setext, links, code),
  CBZ (comics: natural file-name order, one chapter per page, first page as cover).
- **Reading**: paginated or continuous scroll; five paper themes; five sizes, with the line
  height, paragraph spacing, first-line indent and margins worked out from the width of the screen
  and the script of the book (the numbers are still there when the reader wants them); five
  page-turn animations; tap/swipe/volume-key paging; keep screen on; screen dimming.
- **Marks**: long-press selects a whole sentence; eight colours, three styles; notes; bookmarks;
  table of contents; full-text search; EPUB/FB2 footnotes as a popup over the page.
- **Reading aloud**: the system TTS engine reads sentence by sentence, the page follows the
  spoken sentence. Nothing is downloaded.
- **Statistics**: today, this week, all time; streaks; daily goal; what is being read.
- **Shelf**: covers (a generated cloth cover when the file has none), progress, grid, five
  sorts, groups, archive, search, batch delete; imports are de-duplicated by content hash.
- **Sync**: your own WebDAV. Progress, highlights, notes, bookmarks and reading settings travel, and
  so do the book files and covers (you can turn that off): deduplicated by content hash, and a
  device downloads only the books it is missing.
- **AI (BYOK)**: any OpenAI-compatible endpoint, used to summarise, explain or translate the
  selected passage, streamed as it is written. Confirmation before every request is on by default;
  the key is sealed with the Android Keystore.
- **Privacy**: no analytics, no crash reporting, no account. The app connects to the network only
  when you have configured and triggered WebDAV sync or an AI request.

Not yet: PDF/MOBI, background read-aloud, export/backup, a full-text index, hosted services,
store billing. See [docs/roadmap.md](docs/roadmap.md).

## Build

JDK 21 and the Android SDK (compileSdk 35); no emulator needed.

```bash
export JAVA_HOME=/path/to/jdk-21
./gradlew assembleDebug
# app/build/outputs/apk/debug/app-debug.apk
```

Tests:

```bash
./gradlew testDebugUnitTest :core:model:test :core:parser:test :core:layout:test :core:network:test
```

Maven: the default is the Huawei Cloud mirror (`leafbook.mavenMirror=huawei` in
`gradle.properties`); use `-Pleafbook.mavenMirror=none` for Google Maven + Maven Central. Details
are in the header of [settings.gradle.kts](settings.gradle.kts).

## Modules

`app` (navigation, theme, intents) → `feature/*` (bookshelf, reader, settings, stats; never depend
on each other) → `core/*` (ui, data, network, datastore, database, parser, layout, model, common,
tts). `core/parser` and `core/layout` are pure Kotlin JVM modules: parsing and pagination are
tested with plain JUnit. See [docs/architecture.md](docs/architecture.md).

## Licence and business model

**AGPL-3.0** — see [LICENSE](LICENSE). Builds from this source unlock every feature. Only the
build the project itself ships to app stores puts the services the project has to pay for (hosted
sync, hosted AI) behind Pro; self-hosted WebDAV sync and bring-your-own-key AI are free forever.
The commercial thinking is written down in [docs/business-plan.md](docs/business-plan.md).
Licences and attribution of the libraries the app is built on are in
[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## Contributing

Read [CONTRIBUTING.md](CONTRIBUTING.md). Good first tasks: CBZ parsing, export/restore,
additional TTS engines, CJK typography details, accessibility. Please make sure
`./gradlew testDebugUnitTest :core:model:test :core:parser:test :core:layout:test :core:network:test`
is green before opening a pull request.

中文说明：[README.md](README.md)
