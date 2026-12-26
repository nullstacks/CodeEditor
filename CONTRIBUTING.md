# Contributing to Code Editor

You can help by sharing a reproducible bug, testing a fix on your device, improving documentation or submitting a patch. Follow the [code of conduct](CODE_OF_CONDUCT.md) in project discussions.

## Before you start

Search [existing issues](https://github.com/nullstacks/CodeEditor/issues) for the same problem. For a larger change, describe the workflow you want to improve before writing code. For security concerns, [report privately](SECURITY.md).

Read [the license](LICENSE), especially sections 2–4. You retain copyright in your contributions and grant the copyright holder the rights in section 4, including distribution and relicensing. Only submit material you have the right to contribute. You may fork on GitHub to prepare a contribution. Publishing your own build requires prior written permission.

## Build and test

1. Fork the repository, clone your fork and create a branch from `main`.
2. Install JDK 17 and Android SDK Platform 34. Open the project in Android Studio or use the Gradle wrapper from the repository root.
3. Run `./gradlew :app:assembleDebug :app:lintDebug`. On Windows use `.\gradlew.bat` in place of `./gradlew`.
4. For app changes, run `./gradlew :app:connectedDebugAndroidTest` on a test device or emulator running Android 7.0 or later. Use a separate emulator if you have the signed release installed. The debug build uses the same application ID with a different signing key.

For editor changes, try a small file and a large HTML file with embedded data. Scroll both ways, edit near the folded section, undo, save a copy and reopen it. Check that the contents and line numbers are correct. For interface changes, check large text, TalkBack labels and keyboard focus. See the [icon guidelines](ICONS.md).

## Submit a pull request

Explain what changed, link the issue if there is one, and list what you tested and any gaps. Include before and after screenshots for visual changes when useful. Use sample files and remove personal information from screenshots and logs. Leave signing files, local SDK settings and generated APKs out of the patch.
