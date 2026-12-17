## Unreleased

### Added

### Changed
- Formatting and organizing imports on save using IntelliJ Platform processors instead of the legacy Dart Analysis Server. (#9153)
- Migrating OS version lookup and process termination handlers off scheduled-for-removal platform APIs. (#9206)

### Removed

### Fixed
- Build progress indicator never finishing when `flutter build` can't be started from the Build menu. (#9284)
- A closed project being kept in memory for up to 20 seconds while waiting for the Dart Tooling Daemon to start. (#9289)
- Flutter settings page updating its SDK list and running `flutter --version` after it's closed. (#9287)
- Dead "Analysis issues" link in the pre-run analysis notification; the Dart plugin's "Open Dart Analysis" action is used instead (requires Dart plugin 508.1.0 or newer). (#9309)

## 99.0.0

### Added

### Changed
- Routing Extract Flutter Widget refactoring to LSP code actions when experimental LSP features are enabled. (#9202)
- Centralizing file path logging into `PluginLogger`. (#9192)
- Redacting the Flutter SDK path when logging the command line in `FlutterApp`. (#9203)
- Migrating `FlutterCompletionContributor` (color and icon completion previews) to IntelliJ `CompletionContributor` for LSP completion support. (#9186)
- Migrating Flutter live templates and `DART_TOPLEVEL` context registration to declarative XML extensions to support dynamic plugin loading without IDE restarts. (#9207)
- Specifying background action update thread (`ActionUpdateThread.BGT`) across Flutter actions for modern IntelliJ Platform compliance. (#9188)

### Removed
- Support for platform version 2025.2. (#9255)
- Eager legacy Dart Analysis Server startup when enabling Dart support for Gradle modules. (#9187)
- Legacy `FlutterLiveTemplatesProvider` implementation in favor of declarative `<defaultLiveTemplates>`. (#9207)

### Fixed
- Android `I/flutter` log lines in the Run console being folded as Flutter command lines. (#9265)
- Anchoring of the Flutter action group in the Project View context menu. (#9249)
- Another project's editor being kept in memory after a Save All, until the next Save All. (#9257)
- `NullPointerException` in `FlutterCoverageEnabledConfiguration` when resolving the coverage file path for a test run configuration. (#9247)
- Unresolved `JaroWinkler` class error when matching custom icon font files in Android Studio 2026.2. (#9204)
- `AlreadyDisposedException` when a project is closed while Flutter module setup is still queued. (#9223)
- Failure running a single Flutter test whose name contains escaped characters (such as `\'` or `\$`). (#9205)
- IDE deadlock on project open when the Flutter SDK path is invalid. (#9102)

## 98.0.0

### Added

### Changed
- Migrated test detection from `FlutterOutline` to Dart PSI. (#9159)
- Avoiding `--no-color` on Flutter commands run from the plugin, and keeping their console command lines folded. (#9161)

### Removed
- Legacy Dart Analysis Server URI mapping during debugging. (#9149)
- Support for Flutter SDK versions older than 3.22.2. (#9189)

### Fixed
- Empty Flutter SDK dropdown in the New Project wizard when switching to Flutter after starting the wizard on another language. (#9110)
- Process handlers of terminated apps are no longer kept until the project closes. (#9175)

## 97.0.0

### Added

### Changed

### Removed

### Fixed
- Opening the iOS Simulator with Xcode 27, which replaced `Simulator.app` with `DeviceHub.app`. (#9126)
- `IndexOutOfBoundsException` in `FlutterColorProvider`. (#9091)

## 96.0.0

### Added

### Changed

### Removed

### Fixed
- Prevent untrusted project Git error during project creation when selecting a Flutter SDK. (#9099)
- Issue with saving the Flutter SDK path in Settings. (#9074)

## 95.0.0

### Added

### Changed
- Removed upper build constraint (`untilBuild`) for open-ended platform compatibility. (#9063)

### Removed
- Support for platform version 2025.1.
- Bazel run and test configurations.

### Fixed
- IDE freeze when applying Flutter SDK path changes in Settings. (#9058)

## 94.0.0

### Added
- Support for IntelliJ platform version 2026.2. (#9022)

### Changed

### Removed

### Fixed

## 93.0.0

### Added

- Missing platforms and targets to Build menu. (#8875)
- Explicit text labels to Flutter device selector. (#8972)

### Changed

### Removed

### Fixed
- Restored device labels on split-debugger run tabs in IntelliJ IDEA 2025.3+. (#8908)
- Debug window opening for run app in 2026.1. (#8985)

## 92.0.0

### Added

- Option to specify the pub root module for Flutter Widget Previewer. (#8888)

### Changed

### Removed

### Fixed
- Silent failure when opening Flutter projects without `.idea` directory in IntelliJ IDEA, by removing `FlutterProjectOpenProcessor` and
  migrating configuration logic to `FlutterInitializer`. (#8903)
- IDE focus loss when running in full screen mode. (#8906)
- Excessive toolbar updates causing exceptions in Android Studio, by making device selector updates targeted instead of global. (#8891)

## 91.0.0

### Changed

- Gradle plugin version to re-enable running `./gradlew verifyPlugin` locally. (#8847)

### Fixed

- Gutter buttons not running tests with non-ASCII characters in their names. (#8838)
- Freeze from JX Browser close. (#8864)
- Crash in split debugger mode in IntelliJ 2025.3+. (#8878)
- Passing additional arguments from the Flutter test template. (#8836)

## 90.0.0

### Added

- Support for IntelliJ platform version 2026.1. (#8773)

### Changed

- Improved color recognition in gutter previews by making it more specific to `Colors` and `CupertinoColors` classes. (#8824)
- Improved responsiveness by moving `FlutterInitializer` initialization and `FlutterPluginsLibraryManager` read actions off the UI thread. (
  #8761, #8759)
- Dart Plugin issue tracker URL in documentation. (#8784)

### Removed

- Support for deprecated `.packages` files. (#8724, #8721)

### Fixed

- Missing device labels in run tabs on IntelliJ 2025.3+. (#8796)

## 89.0.0

### Added

### Changed

### Removed

### Fixed

- DtdUtils static field retaining disposed Project (#8658)
- Fixed project open hang in Android Studio 2025.2 by removing legacy `FlutterStudioProjectOpenProcessor` and migrating configuration logic
  to `FlutterStudioStartupActivity`. (#8661)

## 88.2.0

### Added

### Changed

- Made log file `dash.log` (instead of `flutter.log`). (#8638)

### Removed

- Support for platform version 2024.3. (#8644)

### Fixed

- Fixed crash when using 3rd party loggers that don't implement `setLevel`. (#8631)
- Fixed `IllegalStateException` and "Slow operations are prohibited on EDT" when opening projects by migrating `FlutterProjectOpenProcessor`
  to Kotlin and using `openProjectAsync`. (#8629)

## 88.1.0

### Added

- Widget preview tool window (#8595, #8599).

### Changed

- Made Flutter project open to project view by default. (#8573)
- Fixed incorrect colors for the device selector when using light themes. (#8576)

## 88.0.0

### Added

- Support for Android Studio 2025.2.

### Removed

- Notification of required pub actions at the top of Dart files. (#7623, #8481)

### Changed

- Updated the Flutter version reading to use the file `./bin/cache/flutter.version.json`, as required in Flutter 3.33+. (#8465)
- Resolved a "Slow operations are prohibited on EDT" exception on Flutter Project creation. (#8446, #8447, #8448)
- Made dev release daily instead of weekly.
- Set the device selector component to opaque during its creation to avoid an unexpected background color. (#8471)
- Refactored `DeviceSelectorAction` and added rich icons to different platform devices. (#8475)
- Fixed DTD freezes when opening projects and EDT freezes when the theme is changed and opening embedded DevTools. (#8477)
- Fixed `DeviceSelectorAction` `NoSuchElementException` in the toolbar layout. (#8515)
- Fixed `DeviceSelectorAction`'s concurrent modification exception. (#8550)

## 87.1.0

### Changed

- Registered VM service with DTD. (#8436)
- Fixed a ClassCastException for BadgeIcon on flutter runs. (#8426)

## 87.0.0

### Added

- Internal support for logging to a dedicated plugin log file. (#8253)

### Changed

- Made Android dependencies optional, allowing the plugin to be used in more Jetbrains products (Rider, etc). (#7949, #8375)
- Fixed issues with Flutter test execution. (#8233, #8325)
- Fixed issues to ensure the Property Editor loads on all project opens. (#8268)
- Fixed a hang after opening a new project in Android Studio. (#8390)
