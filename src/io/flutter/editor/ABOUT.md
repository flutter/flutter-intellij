<!--* freshness: { reviewed: '2026-12-16' } *-->
# Flutter Editor Features

## Overview
Provides editor-level enhancements: color and icon decorations on Dart completion items, gutter color previews and editing, icon previews, format-on-save, and pubspec/native-project notifications.

## Interface
- [`AndroidStudioColorPickerProvider`](AndroidStudioColorPickerProvider.java)
- [`ColorPickerProvider`](ColorPickerProvider.java)
- [`ExpressionParsingUtils`](ExpressionParsingUtils.java): parses `Color` literals (`Color(0x...)`, `fromARGB`, `fromRGBO`) for `FlutterColorProvider`.
- [`FlutterColorProvider`](FlutterColorProvider.java): an `ElementColorProvider` that supplies gutter color swatches and writes picked colors back to source. A color changed that way reports an action event (see Invariants).
- [`FlutterColors`](FlutterColors.java)
- [`FlutterCompletionContributor`](FlutterCompletionContributor.kt): a `CompletionContributor` (registered as `completion.contributor` for `Dart` with `order="first"`). It adds no completions; it intercepts and decorates completion results on `Colors`, `CupertinoColors`, `Icons`, and `CupertinoIcons` with color/icon type icons.
- [`FlutterCupertinoColors`](FlutterCupertinoColors.java)
- [`FlutterCupertinoIcons`](FlutterCupertinoIcons.java)
- [`FlutterIconLineMarkerProvider`](FlutterIconLineMarkerProvider.java)
- [`FlutterMaterialIcons`](FlutterMaterialIcons.java)
- [`FlutterPubspecNotificationProvider`](FlutterPubspecNotificationProvider.java)
- [`FlutterReaderModeMatcher`](FlutterReaderModeMatcher.java)
- [`FlutterSaveActionsManager`](FlutterSaveActionsManager.java): registered as a `projectService`.
- [`IntellijColorPickerProvider`](IntellijColorPickerProvider.java)
- [`NativeEditorNotificationProvider`](NativeEditorNotificationProvider.java)

## Invariants
- Color and icon utilities map constant names to AWT colors and icons using resource properties files: [`material.properties`](../../../../resources/flutter/colors/material.properties) and [`cupertino.properties`](../../../../resources/flutter/colors/cupertino.properties) for colors, [`material.properties`](../../../../resources/flutter/icons/material.properties) and [`cupertino.properties`](../../../../resources/flutter/icons/cupertino.properties) for icons.
- The `ColorPickerProvider` implementations are registered on the `colorPickerProvider` extension point, but nothing in `src/` currently reads that extension point.
- FlutterColorProvider rewrites the literal arguments of `Color(...)`, `Color.fromARGB(...)` and `Color.fromRGBO(...)` expressions; a pick on a named Material or Cupertino color, or on a reference to a color declared elsewhere, changes nothing. A pick that changed the source reports an action event with `place=FlutterColorGutter` and `id=flutter.color.change` (see [`analytics`](../analytics/ABOUT.md)): never the color or the code. The platform's popup picker sets a color for every one it passes through while the user drags, so a run of changes to the same color expression is reported once, when it starts: the changes of one popup (told by the group id of the popup's commands), and otherwise changes with no gap longer than 5 seconds (`MAX_RUN_GAP_MILLIS`).
- FlutterSaveActionsManager acts only when format-on-save is enabled, on writable Dart files without PSI errors, and in initialized projects with the Dart SDK enabled. Organize imports runs only if organize-imports-on-save is also enabled. On IntelliJ builds prior to 262 (before IJPL-29913), it defers saving documents formatted by an `AsyncDocumentFormattingService` until the async formatting write completes (saving dirty documents after a 1s fallback delay while keeping the listener active for up to 5s).
- FlutterReaderModeMatcher returns no opinion for `READ_ONLY` mode. Otherwise it disables reader mode (returns false) only for files under a `PubRoot` in projects with Flutter modules.
- FlutterIconLineMarkerProvider resolves unprefixed icon class references via local PSI/index lookup (`DartResolveUtil.processTopLevelDeclarations` + `DartResolveProcessor`, cached per `PsiFile` via `CachedValuesManager`, skipped in dumb mode) and checks them against `KnownPaths`, a static map seeded with the Flutter SDK library directories for `Icons`, `IconData`, and `CupertinoIcons`. Previews are rendered with `io.flutter.utils.IconPreviewGenerator` from `.ttf` font files found via directory scans. `fontPackage` specifications and prefixed imports are not supported.
- FlutterPubspecNotificationProvider only shows for local pubspec files that declare Flutter, and only when a Flutter SDK is configured. Clicks on its links report action events with `place=FlutterPubspecNotification`: `flutter.pub.get`, `flutter.pub.upgrade` and `flutter.pub.outdated` are reported by the banner itself (through the fail-safe wrapper in [`analytics`](../analytics/ABOUT.md)), and "Flutter doctor" by the registered `flutter.doctor` action it runs.
- NativeEditorNotificationProvider only shows on macOS, for local files under a project directory named `ios` or `macos`, when the `flutter.xcode.open` action is enabled for the file (an Xcode workspace or project is found in an `ios`, `.ios` or `macos` directory above it), and until its "Hide" link is clicked (then it stays hidden until the project is reopened). Clicks on its links report action events with `place=FlutterNativeEditorNotification`: "Open iOS/macOS Module in Xcode" by the registered `flutter.xcode.open` action it runs, and "Hide" as `flutter.notification.dismiss`, by the banner itself. The banner asks the action whether it's enabled, and runs it, with a copy of the action's template presentation.

## Side Effects
- Modifies document content on save via ReformatCodeProcessor and OptimizeImportsProcessor to format code and organize imports (FlutterSaveActionsManager).
- Injects editor notification banners and gutter line markers into the IDE UI.
- Runs commands from editor notification panels: Pub get/upgrade/outdated and Flutter doctor (pubspec banner), and on macOS opening `ios`/`macos` project roots in Xcode (native banner, which also offers a "hide notification" action). The Android Studio option is disabled (issue #7103).
- The platform shows color picker popups for `FlutterColorProvider` swatches, and the provider rewrites source when a color is changed from the gutter.
