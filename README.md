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
