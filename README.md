<p align="center">
  <img src="branding/play-store-icon-512.png" width="96" alt="White cloud with code brackets cut out, on a blue background">
</p>

<h1 align="center">Code Editor</h1>

<p align="center">A code and plain-text editor for Android with syntax highlighting, tabs, and find and replace.</p>

<p align="center">
  <a href="https://github.com/nullstacks/CodeEditor/releases/latest">Download the signed APK</a> · Android 7.0+
</p>

Code Editor is [source-available](LICENSE). You can use official releases and build private modifications. Publishing or distributing the app or a modified version requires prior written permission from the copyright holder.

## Screenshots

<table>
  <tr>
    <th>Code editing</th>
    <th>Find and replace</th>
    <th>Editor settings</th>
  </tr>
  <tr>
    <td><img src="docs/screenshots/editor.png" width="260" alt="Kotlin source with syntax highlighting, line numbers, and two open tabs"></td>
    <td><img src="docs/screenshots/find-and-replace.png" width="260" alt="Find and replace in a Kotlin file, with matches highlighted in the editor"></td>
    <td><img src="docs/screenshots/settings.png" width="260" alt="Settings showing a code preview, theme choices, and typography controls"></td>
  </tr>
</table>

## Install or update

Download the signed APK and open it on an Android 7.0 or newer device. To update an earlier GitHub build, install the APK over it.

## Features

- **Syntax highlighting** by file extension for Kotlin, Java, Python, JavaScript, TypeScript, Rust, JSON, Markdown, and more.
- **One compact top bar** with your open files as tabs. A dot marks unsaved changes. Use **+** to create or open files, and long-press a tab to rename its file. On very small screens, the **+** actions are in the More menu.
- **Tabbed editing** with line numbers, auto-indent, optional word wrap, and a symbol bar for common coding characters. Undo and redo always stay in reach.
- **Find and replace** with match case, whole-word matching, regular expressions, visible match highlights, and replace all in one undoable edit.
- **File management** through Android’s document picker, including opening multiple files, saving copies, and renaming when the storage provider supports it.
- **Editor preferences** for theme, accent colour, font, text spacing, indentation, and optional autosave.

## Keyboard shortcuts

| Shortcut | Action |
| --- | --- |
| Ctrl+O | Open files |
| Ctrl+S | Save the active file |
| Ctrl+F | Find |
| Ctrl+H | Find and replace |
| F3 / Shift+F3 | Next / previous match while Find is open |

Regex replacements support capture groups (`$1` through `$9`), newlines (`\n`), and tabs (`\t`).

## Community

- [Report a bug or suggest a feature](https://github.com/nullstacks/CodeEditor/issues/new/choose)
- [Read the accessibility statement or report a barrier](ACCESSIBILITY.md)
- [Report a security concern privately](SECURITY.md)
- [Contribute a change](CONTRIBUTING.md) and review the [code of conduct](CODE_OF_CONDUCT.md)

## Build from source

Use JDK 17 and Android SDK Platform 34. Open the project in Android Studio and select **Run**, or build from the repository root with the Gradle wrapper.

```sh
./gradlew assembleDebug
```

On Windows, run `.\gradlew.bat assembleDebug`. The debug APK is written to `app/build/outputs/apk/debug/`.

For a signed release, set `CODEEDITOR_KEYSTORE` to the keystore path and `CODEEDITOR_STOREPASS` to its password. Set `CODEEDITOR_KEYALIAS` if your alias differs from `nullstacks`. Run `./gradlew assembleRelease` (or `.\gradlew.bat assembleRelease` on Windows). Release APKs are written to `app/build/outputs/apk/release/`. The release build is unsigned when the keystore is unset.

## Performance

The app uses only Android's own components, with no added UI libraries, so there is very little to load at startup. The release APK is about 100 KB.

A file opened from another app is read while the screen is being built. For a big file, the first few screens of text appear at once and the rest is added in the background. Saving, searching, or going to a line first waits for the whole file. Until it has loaded, edits that reach the end of the loaded text are held back so nothing is lost.

Android lays out a line of 100,000 characters very slowly, so long stretches of embedded data, such as images and fonts inside a web page, show as a small label. The far end of an enormous line shows as **Show more**, and lines that are still long are wrapped. The hidden text stays in the file and is included when you save, search, or copy.

Syntax and search highlighting are limited to the visible area and nearby lines. The editor caches line positions for scrolling and cursor jumps, and updates the total line count from edits. Plain-text search scans in linear time. Match counting, large-file and regex find navigation, and replace all run in the background on a text snapshot. Autosave writes files on the I/O thread. Files larger than 24 MB are rejected before loading into the editor.
