# Code Editor — fast code & text editor for Android

Open in Android Studio (Koala or newer) and select Run, or build with `./gradlew assembleDebug`
(`.\gradlew.bat assembleDebug` on Windows). The app supports Android 7.0 and later.

Set `CODEEDITOR_KEYSTORE` and `CODEEDITOR_STOREPASS` to your release signing credentials and
set `CODEEDITOR_KEYALIAS` if the key alias differs from `nullstacks`.
Run `./gradlew assembleRelease` (`.\gradlew.bat assembleRelease` on Windows). The APK is written
to `app/build/outputs/apk/release/`. Without signing credentials, Gradle builds an unsigned release APK.

Icon: adaptive launcher icon (drawable/ic_launcher_*.xml, themed monochrome for Android 13+).
Store/brand assets are in branding/ (play-store-icon-512.png, logo-1024.png, logo.svg).

## Find & replace
Tap the search icon (or Ctrl+F). Ctrl+H opens it with the replace row; F3 / Shift+F3 jump to the next / previous match.
- Options: `Aa` match case, `W` whole word, `.*` regular expression (`^` / `$` work per line).
- Replace-all and regex replacement understand `$1`..`$9` for groups and `\n`, `\t`; "Replace" replaces the selected match and jumps to the next, "All" replaces everything in one undoable edit.
- All matches in the visible part of the file are highlighted, the status shows "3 of 12".
- Selecting text and opening the bar pre-fills the search.

## Rename
Menu ▸ Rename file…, or long-press a tab. Works for any location whose provider supports renaming (local storage, Downloads, most cloud providers); otherwise use Save as…

## Performance notes
- Search runs on a String snapshot of the document (rebuilt only after an edit), never on the live Editable.
- Plain-text search uses a block-copy scanner; counting and replace-all run on a background thread and are cancelled by newer searches.
- Replace-all only rewrites the span between the first and last match.
- Match highlights are computed for the visible window only; nothing is stored per match.
- Line numbers and cursor position reuse checkpoints across the document. Edits invalidate only the affected suffix, and the status bar maintains the total from the edited ranges.
- Opening a file reads at most 24 MB and fails early instead of loading a huge file into memory.
