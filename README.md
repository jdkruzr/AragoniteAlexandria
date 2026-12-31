# Aragonite Alexandria

A notebook and book reader for Android e-ink tablets. Write a page by hand, mark up a passage in an EPUB, or leave a handwritten sticky note beside a PDF diagram. Your notebooks and books share one local library. You can start without an account or a server.

**One APK supports Viwoods AiPaper, Onyx BOOX and iReader/Musnap tablets.** Alexandria selects the pen system automatically and saves your handwriting in a common format. Move a notebook from an AiPaper to a BOOX and you can keep editing the same strokes.

**[Download the Android preview](https://github.com/jdkruzr/AragoniteAlexandria/releases/tag/v0.1.0-alpha.1)** · [Quick Start](docs/quick-start.md) · [Changelog](CHANGELOG.md)

Requires Android 11 or newer and a 64-bit ARM device. This is an early preview. Use sample material first and keep a separate backup of anything important.

| Notebook | PDF reader |
| --- | --- |
| [![Notebook editor](docs/assets/notebook.png)](docs/assets/notebook.png) | [![A sample astronomy page open in the PDF reader](docs/assets/reader.png)](docs/assets/reader.png) |

## Try It in Five Minutes

1. Install the signed APK from the release and choose **Keep In App Storage** on first launch.
2. In **Notebooks**, tap **New Notebook**, enter a name and tap **Create**. Write a line, undo it, then redo it.
3. In **Books**, choose **Import Book…** and pick a DRM-free EPUB, MOBI or PDF. Try the [one-page sample](docs/assets/Moon.pdf).
4. Return to the Library and reopen your work. See the [illustrated guide](docs/quick-start.md) for more, including how to test the pen on an AiPaper.

## Turn Handwriting Into Tasks

Suppose you jot down *Send the revised drawings to Maya* halfway through a meeting. You can put that line on your phone’s task list without retyping it or leaving the notebook.

1. **Connect a task list once.** In **Settings → Calendar And Tasks**, enter the full CalDAV task collection URL and credentials. Tap **Test Connection**, then **Save Credentials**. You can use Alexandria Server or another CalDAV provider that supports tasks.
2. **Circle the line.** In the notebook, select **Lasso**, draw around the handwriting and tap **To-Do**. Alexandria recognizes the selected ink and fills in the task summary.
3. **Review and send.** Edit the summary, choose a due date such as **Tomorrow**, and add an optional note. **Attach page image** is checked by default when available. Uncheck it to keep the *entire page* out of the task. Tap **Send**.
4. **Follow up.** If you see **Task queued**, the tablet has saved the task for delivery. You can retry or cancel pending sends under **Calendar And Tasks → Queued Jobs**. Once delivered, manage the task in any compatible app connected to the same list.

**With Alexandria Server**, a task from a synced notebook links back to its source page in the web app. When Maya asks which drawings you meant, the rest of the meeting notes are one click away. To get the task collection URL, open **Today → Connect a CalDAV app** on the server and copy the **Task list** address. [Tasks and calendar guide](https://github.com/jdkruzr/AragoniteAlexandriaServer/blob/main/docs/guide/tasks-and-calendar.md)

## Search and Handwriting Recognition

- **Find a page offline.** Tap the magnifying glass in the Library and search for *drawings*. **Search Everywhere** checks notebook and book titles, typed notes, recognized handwriting, highlights and sticky notes. Filter by content type, tag or **Starred Only**, then tap a result to return to its source.
- **Turn ink into editable text.** Lasso a few lines and tap **Recognize** to review, copy or insert the result as a text box. You can also correct a transcription while keeping the original ink.
- **Choose where recognition runs.** Download a language model for on-device recognition with ML Kit, which works offline after setup. You can also configure a remote recognition endpoint. Page and annotation jobs wait in the queue if that endpoint is unavailable.

## What Alexandria Server Adds

[Alexandria Server](https://github.com/jdkruzr/AragoniteAlexandriaServer) is an optional, self-hosted companion for one person using multiple devices. Library sync and CalDAV task delivery have separate settings. You can use either independently.

- **Pick up on another tablet.** Sync notebooks, books, reading positions, highlights and handwritten annotations. In **Settings → Sync**, enter the server’s HTTPS base URL, choose **Connect Device**, then **Enable Sync**. The first sync merges your local and server libraries.
- **Use a browser at your desk.** Browse synced pages, download a notebook as a PDF, review book annotations and manage tasks alongside your calendar.
- **Search by meaning.** Configure a vision model for server-side handwriting recognition and an embedding model for semantic search. A query like *project deadlines* can surface a note that says *drawings due Friday*. Server recognition results can sync back to your tablet.
- **Bring in native BOOX notes.** If you also sync the built-in BOOX Notes app, the server can search both libraries together. Its [Note Actions](https://github.com/jdkruzr/AragoniteAlexandriaServer/blob/main/docs/guide/note-actions.md) can turn red handwriting into tasks and sky-blue handwriting into calendar events on native BOOX pages. In Alexandria notebooks, use **Lasso → To-Do** on any supported tablet.

The server can read synced content for search and recognition. If you configure an external AI provider, the material it processes leaves your server. See the [server guide](https://github.com/jdkruzr/AragoniteAlexandriaServer/tree/main/docs/guide) for setup and model choices.

## Pen Support Across Tablets

| Tablet | Live pen feedback |
| --- | --- |
| Viwoods AiPaper | [Unofficial Viwoods Ink SDK](https://github.com/jdkruzr/vw_ink_sdk_unofficial) for fast ink on supported firmware |
| Onyx BOOX | Onyx Pen SDK for direct drawing on the e-ink display |
| iReader / Musnap | [Unofficial iReader Ink SDK](https://github.com/jdkruzr/ireader_ink_sdk_unofficial) for firmware-assisted handwriting |
| Other compatible Android devices | Standard Android drawing |

The [automatic detector](core/ink/src/main/kotlin/com/aragonite/alexandria/core/ink/BackendDetector.kt) falls back to standard Android drawing if the device-specific pen system is unavailable or fails to start. Pen latency and screen refresh behavior can vary by model and firmware. The [Quick Start](docs/quick-start.md#4-check-the-e-ink-display) includes a short on-device pen test.

This is an independent project. For feedback, include the model, firmware version, app version and steps to reproduce the issue. Please use a sample page and keep private notes out of reports.

## Build From Source

Use JDK 21, Node.js 22, Android SDK 35 and Build Tools 35.0.0. Set `ANDROID_HOME` to the SDK directory. From a fresh **parent directory**, check out these repositories side by side.

```sh
git clone https://github.com/jdkruzr/AragoniteAlexandria.git
git clone --branch v0.2.0 https://github.com/jdkruzr/vw_ink_sdk_unofficial.git
git clone --branch v0.1.0 https://github.com/jdkruzr/ireader_ink_sdk_unofficial.git
git clone https://github.com/jdkruzr/rhizome.git
cd AragoniteAlexandria
git -C ../rhizome checkout --detach "$(cat gradle/rhizome-integration-revision.txt)"
./gradlew :app:notes:assembleDebug :app:notes:testDebugUnitTest
```

Gradle checks that Rhizome is clean and pinned, then prepares the reader assets. The debug APK uses the release app ID with a different signature. Use a fresh emulator for development or build `:app:notes:assembleProductionLab` for a separate test installation. See [integration CI](.github/workflows/integration.yml) for the full build.

## Project History

Alexandria grew out of ForestNote. Older plans and changelog entries describe that app and earlier experiments. Historical network examples use documentation addresses. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for the Apache 2.0 license and attribution.
