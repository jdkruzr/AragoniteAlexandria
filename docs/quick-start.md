# Alexandria Quick Start

Try a notebook and a one-page book on an Android e-ink tablet. You’ll need a pen, Android 11 or later and a 64-bit ARM processor. The walkthrough works offline once you have the files.

The screenshots show the signed preview on an Android emulator. The sketch uses simulated pen input.

## 1. Install the Preview

1. On the tablet, open the [release page](https://github.com/jdkruzr/AragoniteAlexandria/releases/tag/v0.1.0-alpha.1). Under **Assets**, download the file ending in `.apk` and the sample **Moon.pdf**.
2. Open the APK from Downloads. If Android asks for permission to install apps from this source, allow it for this installation, then turn that permission back off afterward.
3. Open **Aragonite Alexandria**. Choose **Keep In App Storage** for this demo. The Library opens without a sign-in. Leave sync disconnected.

**Already using Alexandria?** Back up your library first. If Android reports a conflicting package or signature, stop. Keep the installed app and its data intact. An in-place update needs the same signing certificate.

App storage is private to the installation. Uninstalling or clearing app data removes that library. **Allow All Files Access** is optional and uses the shared `AragoniteAlexandria` folder, which can survive a reinstall. A shared folder still needs a separate backup.

## 2. Try the Pen

[![The Notebooks shelf with Moon Journal](assets/library.png)](assets/library.png)

1. Choose **Notebooks → New Notebook**. Name it *Moon Journal* and tap **Create**.
2. Write a date, then sketch the moon. Tap the active pen again to open its settings. Change the width and draw a second line.
3. Try **Undo** and **Redo**. Return to the Library with the upper-left grid button and reopen *Moon Journal*. Both lines should be there.

[![Notebook editor and pen controls](assets/notebook.png)](assets/notebook.png)

## 3. Leave a Note in a Book

1. Return to the Library. Choose **Books → Import Book…** and select **Moon.pdf** from Downloads. Tap **Moon** in the list.
2. Press and hold a finger beside the moon diagram. Choose **Add Sticky Note** and write an observation with the pen.
3. Tap the **✓** at the top left to finish writing, close the sticky and tap its marker to reopen it. The note stays attached to that spot on the page. The original PDF stays unchanged.

[![Watching the Moon in the reader](assets/reader.png)](assets/reader.png)

PDF handwriting lives in sticky notes. Direct ink on the PDF page and annotated PDF export are outside this preview. For reflowable text, try a DRM-free EPUB or MOBI instead. Open **Contents → Annotations** to find your notes again.

## 4. Check the E-Ink Display

On AiPaper, try a slow diagonal, several quick loops and a dot. Watch the nib while moving, then lift it. Check whether the finished line shifts, whether any dots disappear and whether opening and closing a menu leaves a shadow. Switch away and back, then try the pen again.

For a useful report, include the tablet model, firmware, Alexandria version, pen tool and the shortest sequence that reproduces the issue. A photo of a sample page can show ghosting that a screenshot misses.
