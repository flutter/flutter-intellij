/*
 * Copyright 2025 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */

package io.flutter.analytics

import com.google.common.annotations.VisibleForTesting
import com.intellij.execution.Executor
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.jetbrains.lang.dart.analytics.Analytics as DartAnalytics
import com.jetbrains.lang.dart.analytics.AnalyticsConstants as DartAnalyticsConstants
import com.jetbrains.lang.dart.analytics.AnalyticsData
import com.jetbrains.lang.dart.analytics.BooleanValue
import com.jetbrains.lang.dart.analytics.IntValue
import com.jetbrains.lang.dart.analytics.StringValue
import io.flutter.dart.DtdUtils
import io.flutter.module.FlutterProjectType
import io.flutter.run.FlutterDevice
import io.flutter.run.FlutterLaunchMode
import io.flutter.run.LaunchState
import io.flutter.run.common.RunMode
import io.flutter.run.test.TestFields
import io.flutter.sdk.FlutterCreateAdditionalSettings
import io.flutter.sdk.FlutterSdk
import io.flutter.settings.FlutterSettings
import java.util.concurrent.CompletableFuture

/**
 * Defines standard keys for analytics data properties.
 *
 * The properties are exposed as `@JvmField`s to be easily accessible as static
 * fields from Java.
 */
object AnalyticsConstants {
  /**
   * Indicates if the project is a Google3 project.
   */
  @JvmField
  val GOOGLE3 = BooleanValue("google3")

  /**
   * Indicates if the Flutter SDK is missing.
   */
  @JvmField
  val MISSING_SDK = BooleanValue("missingSdk")

  /**
   * Indicates if a restart is required for a hot reload request.
   */
  @JvmField
  val REQUIRES_RESTART = BooleanValue("requiresRestart")

  const val MECHANISM_FLUTTER_ATTACH = "flutter_attach"
  const val MECHANISM_FLUTTER_APP = "flutter_app"
  const val MECHANISM_FLUTTER_TESTS = "flutter_tests"

  const val DEBUG_SESSION_TYPE = "debug_session"
  const val RUN_SESSION_TYPE = "run_session"

  /**
   * Run/debug session fields: the IntelliJ executor and the Flutter build mode. Note that `executor=debug` (and
   * `type=debug_session`) means a debugger is attached, while `buildMode=debug` means a debug (JIT) build.
   */
  val EXECUTOR = StringValue("executor")
  val BUILD_MODE = StringValue("buildMode")

  /** Session executors (never the raw executor id). */
  const val EXECUTOR_RUN = "run"
  const val EXECUTOR_DEBUG = "debug"
  const val EXECUTOR_COVERAGE = "coverage"
  const val EXECUTOR_PROFILER = "profiler"
  const val EXECUTOR_OTHER = "other"

  /** Session build modes (Flutter build modes). */
  const val BUILD_MODE_DEBUG = "debug"
  const val BUILD_MODE_PROFILE = "profile"
  const val BUILD_MODE_RELEASE = "release"

  /**
   * Device fields on app and attach sessions and on device selection events: never the device id or name. (Not
   * `targetPlatform`: flutter_tools' own analytics use that name for target platforms like `android-arm64`.)
   * `isEmulator` is only sent for Android and iOS, and `hasFlavor` only for app sessions.
   */
  val PLATFORM_TYPE = StringValue("platformType")
  val DEVICE_CATEGORY = StringValue("deviceCategory")
  val IS_EMULATOR = BooleanValue("isEmulator")
  val HAS_FLAVOR = BooleanValue("hasFlavor")

  /** Device platform types: the Flutter daemon's device `platformType` values, or `other`. */
  const val PLATFORM_TYPE_ANDROID = "android"
  const val PLATFORM_TYPE_IOS = "ios"
  const val PLATFORM_TYPE_WEB = "web"
  const val PLATFORM_TYPE_MACOS = "macos"
  const val PLATFORM_TYPE_LINUX = "linux"
  const val PLATFORM_TYPE_WINDOWS = "windows"
  const val PLATFORM_TYPE_FUCHSIA = "fuchsia"
  const val PLATFORM_TYPE_CUSTOM = "custom"
  const val PLATFORM_TYPE_OTHER = "other"

  /** Device categories: the Flutter daemon's device `category` values, or `other`. */
  const val DEVICE_CATEGORY_MOBILE = "mobile"
  const val DEVICE_CATEGORY_WEB = "web"
  const val DEVICE_CATEGORY_DESKTOP = "desktop"
  const val DEVICE_CATEGORY_OTHER = "other"

  /**
   * Device selection: the action id reported when a device is picked in the device selector menu, with the device fields
   * above, and whether the pick changed the selected device (it doesn't when that device was already selected, or has
   * just disconnected).
   */
  const val SELECT_DEVICE_ID = "flutter.device.select"
  val SELECTION_CHANGED = BooleanValue("selectionChanged")

  /**
   * The action id reported when a notification is turned away with one of its own links ("Dismiss", "Hide", "No
   * thanks"); the event's place says which notification. Closing a notification any other way isn't reported.
   */
  const val NOTIFICATION_DISMISS_ID = "flutter.notification.dismiss"

  /**
   * The action id reported when a notification's link to a web page about it is clicked ("Learn More", "More Info");
   * the event's place says which notification.
   */
  const val NOTIFICATION_LEARN_MORE_ID = "flutter.notification.learnMore"

  /** Test session fields: which tests a session runs, and whether they're integration tests. */
  val TEST_SCOPE = StringValue("testScope")
  val IS_INTEGRATION_TEST = BooleanValue("isIntegrationTest")

  /**
   * Test session scopes: tests in one file filtered by name (from the gutter, usually a single test or group), a whole
   * file, or a directory.
   */
  const val TEST_SCOPE_NAME = "name"
  const val TEST_SCOPE_FILE = "file"
  const val TEST_SCOPE_DIRECTORY = "directory"

  /** Event type and id for one reload-on-save attempt. */
  const val HOT_RELOAD_TYPE = "hot_reload"
  const val RELOAD_ON_SAVE_ID = "reload_on_save"

  /** How an operation ended (reload-on-save and build events); an `OUTCOME_*` value. */
  val OUTCOME = StringValue("outcome")

  /** Outcomes shared by reload-on-save and build events. */
  const val OUTCOME_SUCCESS = "success"
  const val OUTCOME_ERROR = "error"

  /** Reload-on-save event fields, besides [OUTCOME]. */
  val TRIGGER = StringValue("trigger")
  val ERROR_CODE = IntValue("errorCode")

  /** Reload-on-save triggers. */
  const val TRIGGER_SAVE_ACTION = "save_action"
  const val TRIGGER_DOCUMENT_SAVE = "document_save"

  /** Reload-on-save outcomes, besides [OUTCOME_SUCCESS] and [OUTCOME_ERROR]. */
  const val OUTCOME_EXCEPTION = "exception"
  const val OUTCOME_SKIPPED_NOT_CONNECTED = "skipped_not_connected"
  const val OUTCOME_SKIPPED_SYNTAX_ERROR_CURRENT_FILE = "skipped_syntax_error_current_file"
  const val OUTCOME_SKIPPED_SYNTAX_ERROR_ANY_EDITOR = "skipped_syntax_error_any_editor"

  /** Widget Preview start event type and ids. */
  const val WIDGET_PREVIEW_TYPE = "widget_preview"
  const val WIDGET_PREVIEW_STARTED = "started"
  const val WIDGET_PREVIEW_FAILED = "failed"

  /** Why Widget Preview failed to start, or why an embedded browser panel failed to open; a `REASON_*` value. */
  val REASON = StringValue("reason")

  /** Widget Preview failure reasons. */
  const val REASON_NO_SDK = "no_sdk"
  const val REASON_SDK_UNKNOWN_VERSION = "sdk_unknown_version"
  const val REASON_SDK_TOO_OLD = "sdk_too_old"
  const val REASON_NO_PUB_ROOT = "no_pub_root"
  const val REASON_PROCESS_ERROR = "process_error"
  const val REASON_NO_URL = "no_url"
  const val REASON_EXEC_FAILED = "exec_failed"

  /** Embedded browser panel event type and ids: one per `EmbeddedBrowser.openPanel` call. */
  const val EMBEDDED_BROWSER_TYPE = "embedded_browser"
  const val EMBEDDED_BROWSER_OPENED = "opened"
  const val EMBEDDED_BROWSER_FAILED = "failed"

  /** Embedded browser fields: the engine, the tool window id, and whether the call created the tab. */
  val ENGINE = StringValue("engine")
  val FEATURE = StringValue("feature")
  val NEW_TAB = BooleanValue("newTab")

  /** Embedded browser engines. */
  const val ENGINE_JCEF = "jcef"
  const val ENGINE_JXBROWSER = "jxbrowser"

  /** Why an embedded browser panel failed to open. */
  const val REASON_TAB_CREATE_FAILED = "tab_create_failed"
  const val REASON_ENGINE_NOT_READY = "engine_not_ready"
  const val REASON_LOAD_FAILED = "load_failed"

  /** Build event type and id: one per `flutter build` started from the Build menu, reported when it ends. */
  const val BUILD_TYPE = "flutter_build"
  const val BUILD_MENU = "build_menu"

  /** Build fields, besides [OUTCOME]: the target (a `FlutterBuildActionGroup.BuildType` value, e.g. `apk`) and the process exit code. */
  val BUILD_TARGET = StringValue("buildTarget")
  val EXIT_CODE = IntValue("exitCode")

  /** Build outcomes, besides [OUTCOME_SUCCESS] (exit code 0) and [OUTCOME_ERROR] (any other exit code). */
  const val OUTCOME_NOT_STARTED = "not_started"

  /**
   * Settings change event type: one event per setting changed on the Flutter settings page, with a `SETTING_*` id and
   * the setting's new value. (The same shape and `enabled` key as the Dart plugin's `settings_change` event.)
   */
  const val SETTINGS_CHANGE_TYPE = "flutter_settings_change"
  val ENABLED = BooleanValue("enabled")

  /**
   * The reported Flutter settings: the checkboxes of the settings page that the plugin stores and that have an effect.
   * Not "Show build method guides" (nothing reads it) or "Show closing labels" (stored in the IDE's inlay hint settings,
   * where it reads as off until it's first set, although closing labels are shown by default).
   */
  const val SETTING_RELOAD_ON_SAVE = "reload_on_save"
  const val SETTING_FORMAT_ON_SAVE = "format_on_save"
  const val SETTING_ORGANIZE_IMPORTS_ON_SAVE = "organize_imports_on_save"
  const val SETTING_SHOW_STRUCTURED_ERRORS = "show_structured_errors"
  const val SETTING_INCLUDE_ALL_STACK_TRACES = "include_all_stack_traces"
  const val SETTING_OPEN_INSPECTOR_ON_LAUNCH = "open_inspector_on_launch"
  const val SETTING_PRESERVE_LOGS = "preserve_logs"
  const val SETTING_JCEF_BROWSER = "jcef_browser"
  const val SETTING_VERBOSE_LOGGING = "verbose_logging"
  const val SETTING_ALLOW_TESTS_IN_SOURCES = "allow_tests_in_sources"
  const val SETTING_FILE_PATH_LOGGING = "file_path_logging"

  /**
   * Settings snapshot event type and id: the current value of every reported setting, once per project open. Each
   * setting is a boolean field named by its `SETTING_*` id, the name its change events use.
   */
  const val SETTINGS_TYPE = "flutter_settings"
  const val SETTINGS_SNAPSHOT = "snapshot"

  /**
   * Project wizard event type and id: one per project or module that the New Flutter Project wizard created (after
   * `flutter create` succeeded; a failed creation reports nothing). The type and [TEMPLATE] aren't Flutter-specific, so
   * another wizard's event can share them.
   */
  const val PROJECT_WIZARD_TYPE = "project_wizard"
  const val FLUTTER_CREATE = "flutter_create"

  /**
   * Project wizard fields: the template (a `TEMPLATE_*` value), and the `--platforms` value passed to `flutter create`
   * (comma-separated in a fixed order, e.g. `android,ios,web`; not sent for templates that take no platforms).
   */
  val TEMPLATE = StringValue("template")
  val PLATFORMS = StringValue("platforms")

  /**
   * Project wizard templates: the `flutter create` template, `empty` for an app created with `--empty`, or `other` for
   * a project type the wizard doesn't normally offer.
   */
  const val TEMPLATE_APP = "app"
  const val TEMPLATE_PLUGIN = "plugin"
  const val TEMPLATE_PACKAGE = "package"
  const val TEMPLATE_MODULE = "module"
  const val TEMPLATE_SKELETON = "skeleton"
  const val TEMPLATE_PLUGIN_FFI = "plugin_ffi"
  const val TEMPLATE_EMPTY = "empty"
  const val TEMPLATE_OTHER = "other"
}

/** Adds the device fields shared by session and device selection events: never the device id or name. */
private fun AnalyticsData.addDeviceFields(device: FlutterDevice) {
  val platformType = Analytics.platformTypeFor(device)
  add(AnalyticsConstants.PLATFORM_TYPE, platformType)
  add(AnalyticsConstants.DEVICE_CATEGORY, Analytics.deviceCategoryFor(device))
  // flutter_tools only detects emulators on Android and iOS; it reports false for every other device.
  if (platformType == AnalyticsConstants.PLATFORM_TYPE_ANDROID || platformType == AnalyticsConstants.PLATFORM_TYPE_IOS) {
    add(AnalyticsConstants.IS_EMULATOR, device.emulator())
  }
}

/** An app or attach run/debug session. */
private class SessionData(
  executorId: String?,
  mechanism: String,
  project: Project?,
  buildMode: String,
  device: FlutterDevice,
  hasFlavor: Boolean?,
) : AnalyticsData(sessionTypeFor(executorId), mechanism, project) {
  init {
    add(AnalyticsConstants.EXECUTOR, Analytics.executorFor(executorId))
    add(AnalyticsConstants.BUILD_MODE, buildMode)
    addDeviceFields(device)
    hasFlavor?.let { add(AnalyticsConstants.HAS_FLAVOR, it) }
  }
}

/** A test session: which tests it runs (never the test name or path), and whether they're integration tests. */
private class TestSessionData(executorId: String?, project: Project?, scope: TestFields.Scope, isIntegrationTest: Boolean) :
  AnalyticsData(sessionTypeFor(executorId), AnalyticsConstants.MECHANISM_FLUTTER_TESTS, project) {
  init {
    add(AnalyticsConstants.EXECUTOR, Analytics.executorFor(executorId))
    add(AnalyticsConstants.TEST_SCOPE, Analytics.testScopeFor(scope))
    add(AnalyticsConstants.IS_INTEGRATION_TEST, isIntegrationTest)
  }
}

private class ReloadOnSaveData(project: Project?, trigger: String, outcome: String, durationMs: Int?, errorCode: Int?) :
  AnalyticsData(AnalyticsConstants.HOT_RELOAD_TYPE, AnalyticsConstants.RELOAD_ON_SAVE_ID, project) {
  init {
    add(AnalyticsConstants.TRIGGER, trigger)
    add(AnalyticsConstants.OUTCOME, outcome)
    durationMs?.let { add(DartAnalyticsConstants.DURATION_MS, it) }
    // Never the daemon's message, which can contain user code.
    errorCode?.let { add(AnalyticsConstants.ERROR_CODE, it) }
  }
}

private class BuildData(project: Project?, buildTarget: String, outcome: String, exitCode: Int?, durationMs: Int?) :
  AnalyticsData(AnalyticsConstants.BUILD_TYPE, AnalyticsConstants.BUILD_MENU, project) {
  init {
    add(AnalyticsConstants.BUILD_TARGET, buildTarget)
    add(AnalyticsConstants.OUTCOME, outcome)
    exitCode?.let { add(AnalyticsConstants.EXIT_CODE, it) }
    durationMs?.let { add(DartAnalyticsConstants.DURATION_MS, it) }
  }
}

/** A Flutter setting changed on the settings page: its `SETTING_*` id and new value. */
private class SettingsChangeData(project: Project?, setting: String, enabled: Boolean) :
  AnalyticsData(AnalyticsConstants.SETTINGS_CHANGE_TYPE, setting, project) {
  init {
    add(AnalyticsConstants.ENABLED, enabled)
  }
}

/** The current values of the reported Flutter settings, one boolean field per `SETTING_*` id. */
private class SettingsSnapshotData(project: Project?, values: Map<String, Boolean>) :
  AnalyticsData(AnalyticsConstants.SETTINGS_TYPE, AnalyticsConstants.SETTINGS_SNAPSHOT, project) {
  init {
    for ((setting, enabled) in values) add(BooleanValue(setting), enabled)
  }
}

/** A project or module created by the New Flutter Project wizard: never its name, location, description or organization. */
private class ProjectCreationData(project: Project, template: String, platforms: String?) :
  AnalyticsData(AnalyticsConstants.PROJECT_WIZARD_TYPE, AnalyticsConstants.FLUTTER_CREATE, project) {
  init {
    add(AnalyticsConstants.TEMPLATE, template)
    platforms?.let { add(AnalyticsConstants.PLATFORMS, it) }
  }
}

private class WidgetPreviewData(project: Project?, id: String, reason: String?) :
  AnalyticsData(AnalyticsConstants.WIDGET_PREVIEW_TYPE, id, project) {
  init {
    // Only the reason, never an exception message (it can contain VM service tokens or local paths).
    reason?.let { add(AnalyticsConstants.REASON, it) }
  }
}

private class EmbeddedBrowserData(project: Project?, id: String, engine: String, feature: String, newTab: Boolean, reason: String?) :
  AnalyticsData(AnalyticsConstants.EMBEDDED_BROWSER_TYPE, id, project) {
  init {
    add(AnalyticsConstants.ENGINE, engine)
    add(AnalyticsConstants.FEATURE, feature)
    add(AnalyticsConstants.NEW_TAB, newTab)
    // Only the reason, never an exception message (it can contain VM service tokens or local paths).
    reason?.let { add(AnalyticsConstants.REASON, it) }
  }
}

private fun sessionTypeFor(executorId: String?): String =
  if (executorId == DefaultDebugExecutor.EXECUTOR_ID) AnalyticsConstants.DEBUG_SESSION_TYPE else AnalyticsConstants.RUN_SESSION_TYPE

object Analytics {
  private val PLATFORM_TYPES = setOf(
    AnalyticsConstants.PLATFORM_TYPE_ANDROID,
    AnalyticsConstants.PLATFORM_TYPE_IOS,
    AnalyticsConstants.PLATFORM_TYPE_WEB,
    AnalyticsConstants.PLATFORM_TYPE_MACOS,
    AnalyticsConstants.PLATFORM_TYPE_LINUX,
    AnalyticsConstants.PLATFORM_TYPE_WINDOWS,
    AnalyticsConstants.PLATFORM_TYPE_FUCHSIA,
    AnalyticsConstants.PLATFORM_TYPE_CUSTOM,
  )

  private val DEVICE_CATEGORIES = setOf(
    AnalyticsConstants.DEVICE_CATEGORY_MOBILE,
    AnalyticsConstants.DEVICE_CATEGORY_WEB,
    AnalyticsConstants.DEVICE_CATEGORY_DESKTOP,
  )

  /** The project wizard event of a new project that hasn't opened yet (see [reportProjectCreated]). */
  private val PENDING_PROJECT_CREATION = Key.create<AnalyticsData>("flutter.analytics.pendingProjectCreation")

  /** Guards taking a pending project wizard event off its project. */
  private val pendingProjectCreationLock = Any()

  @JvmStatic
  fun report(data: AnalyticsData) {
    try {
      DartAnalytics.report(data)
    } catch (t: Throwable) {
      // Fail-safe: analytics should never crash the IDE or run/debug sessions.
    }
  }

  /**
   * Reports an app or attach run/debug session. (Test sessions use [recordTestSession].)
   *
   * @param buildMode a `BUILD_MODE_*` value (see [buildModeFor]).
   * @param device the device the session runs on.
   * @param hasFlavor whether an app session builds a flavor; `null` for attach (`flutter attach` has no flavor).
   */
  @JvmStatic
  @JvmOverloads
  fun recordRunOrDebugSession(
    mechanism: String,
    executor: Executor,
    project: Project?,
    buildMode: String,
    device: FlutterDevice,
    hasFlavor: Boolean? = null,
  ) {
    // Fail-safe, like report: this runs during a launch, and analytics should never fail one.
    try {
      report(SessionData(executor.id, mechanism, project, buildMode, device, hasFlavor))
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  /** Reports a test session ([AnalyticsConstants.MECHANISM_FLUTTER_TESTS]): which tests it runs. */
  @JvmStatic
  fun recordTestSession(executor: Executor, project: Project, fields: TestFields) {
    // Fail-safe, like report: this runs during a launch, and analytics should never fail one.
    try {
      report(TestSessionData(executor.id, project, fields.scope, fields.isIntegrationTest(project)))
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  /** A test scope's `TEST_SCOPE_*` value (explicit, so renaming the enum doesn't change the reported values). */
  @VisibleForTesting
  @JvmStatic
  fun testScopeFor(scope: TestFields.Scope): String = when (scope) {
    TestFields.Scope.NAME -> AnalyticsConstants.TEST_SCOPE_NAME
    TestFields.Scope.FILE -> AnalyticsConstants.TEST_SCOPE_FILE
    TestFields.Scope.DIRECTORY -> AnalyticsConstants.TEST_SCOPE_DIRECTORY
  }

  /**
   * Maps an IntelliJ executor id to an `EXECUTOR_*` value. Flutter configurations only run with these executors (see
   * `LaunchState.Runner.canRun`, `FlutterTestRunner`, `FlutterCoverageProgramRunner` and `RunMode.fromEnv`); keep them
   * in sync.
   */
  @VisibleForTesting
  @JvmStatic
  fun executorFor(executorId: String?): String = when (executorId) {
    DefaultRunExecutor.EXECUTOR_ID -> AnalyticsConstants.EXECUTOR_RUN
    DefaultDebugExecutor.EXECUTOR_ID -> AnalyticsConstants.EXECUTOR_DEBUG
    RunMode.COVERAGE.mode() -> AnalyticsConstants.EXECUTOR_COVERAGE
    LaunchState.ANDROID_PROFILER_EXECUTOR_ID -> AnalyticsConstants.EXECUTOR_PROFILER
    else -> AnalyticsConstants.EXECUTOR_OTHER
  }

  /**
   * The Flutter build mode a session runs in, as a `BUILD_MODE_*` value.
   *
   * At `getState` time the environment's [FlutterLaunchMode] isn't final: the Android Profiler executor switches it to
   * profile later, in `LaunchState.launch`, and `--profile`/`--release` in the run configuration's extra args
   * (additional args for `flutter run`, attach args for `flutter attach`) are passed straight to the command. Only those
   * exact flags are checked (the hidden `--jit-release` reports `debug`); the args themselves are never sent.
   */
  @JvmStatic
  fun buildModeFor(envMode: FlutterLaunchMode, executorId: String?, extraArgs: Array<String>): String = when {
    "--release" in extraArgs -> AnalyticsConstants.BUILD_MODE_RELEASE
    "--profile" in extraArgs -> AnalyticsConstants.BUILD_MODE_PROFILE
    executorId == LaunchState.ANDROID_PROFILER_EXECUTOR_ID -> AnalyticsConstants.BUILD_MODE_PROFILE
    else -> when (envMode) {
      FlutterLaunchMode.DEBUG -> AnalyticsConstants.BUILD_MODE_DEBUG
      FlutterLaunchMode.PROFILE -> AnalyticsConstants.BUILD_MODE_PROFILE
      FlutterLaunchMode.RELEASE -> AnalyticsConstants.BUILD_MODE_RELEASE
    }
  }

  /** A device's `PLATFORM_TYPE_*` value: its daemon `platformType`, or `other`. */
  @VisibleForTesting
  @JvmStatic
  fun platformTypeFor(device: FlutterDevice): String =
    device.platformType()?.takeIf { it in PLATFORM_TYPES } ?: AnalyticsConstants.PLATFORM_TYPE_OTHER

  /** A device's `DEVICE_CATEGORY_*` value. */
  @VisibleForTesting
  @JvmStatic
  fun deviceCategoryFor(device: FlutterDevice): String =
    device.category()?.takeIf { it in DEVICE_CATEGORIES } ?: AnalyticsConstants.DEVICE_CATEGORY_OTHER

  /**
   * Whether an app session builds a flavor: a flavor set in the run configuration, or `--flavor` in its additional args.
   * (A pubspec `default-flavor` isn't detected.)
   */
  @JvmStatic
  fun hasFlavor(buildFlavor: String?, extraArgs: Array<String>): Boolean =
    !buildFlavor.isNullOrBlank() || extraArgs.any { it == "--flavor" || it.startsWith("--flavor=") }

  /**
   * Reports a device picked in the device selector menu: an action event ([AnalyticsConstants.SELECT_DEVICE_ID]) with
   * the same device fields as app and attach sessions.
   *
   * @param place the place of the menu item's action event.
   * @param selectionChanged whether the pick changed the selected device.
   */
  @JvmStatic
  fun reportDeviceSelected(project: Project?, place: String, device: FlutterDevice, selectionChanged: Boolean) {
    // Fail-safe, like report: this runs in a menu action, and analytics should never fail one.
    try {
      report(AnalyticsData.forAction(AnalyticsConstants.SELECT_DEVICE_ID, place, project).apply {
        addDeviceFields(device)
        add(AnalyticsConstants.SELECTION_CHANGED, selectionChanged)
      })
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  /**
   * Reports a click on a link or button that isn't a registered action (a notification's, say) as an action event.
   *
   * @param id the action id: a registered action's when the click does the same thing, or one of its own.
   * @param place where the click happened, e.g. the notification's name.
   */
  @JvmStatic
  fun reportClick(project: Project?, id: String, place: String) {
    // Fail-safe, like report: this runs in a click handler, and analytics should never fail one.
    try {
      report(AnalyticsData.forAction(id, place, project))
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  /**
   * The current values of the reported Flutter settings, by `SETTING_*` id (see [AnalyticsConstants.SETTING_RELOAD_ON_SAVE]
   * and the ids after it): never the font packages text or the SDK path. Empty if they can't be read.
   */
  @JvmStatic
  fun settingValues(settings: FlutterSettings): Map<String, Boolean> =
    try {
      linkedMapOf(
        AnalyticsConstants.SETTING_RELOAD_ON_SAVE to settings.isReloadOnSave,
        AnalyticsConstants.SETTING_FORMAT_ON_SAVE to settings.isFormatCodeOnSave,
        AnalyticsConstants.SETTING_ORGANIZE_IMPORTS_ON_SAVE to settings.isOrganizeImportsOnSave,
        AnalyticsConstants.SETTING_SHOW_STRUCTURED_ERRORS to settings.isShowStructuredErrors,
        AnalyticsConstants.SETTING_INCLUDE_ALL_STACK_TRACES to settings.isIncludeAllStackTraces,
        AnalyticsConstants.SETTING_OPEN_INSPECTOR_ON_LAUNCH to settings.isOpenInspectorOnAppLaunch,
        AnalyticsConstants.SETTING_PRESERVE_LOGS to settings.isPerserveLogsDuringHotReloadAndRestart,
        AnalyticsConstants.SETTING_JCEF_BROWSER to settings.isEnableJcefBrowser,
        AnalyticsConstants.SETTING_VERBOSE_LOGGING to settings.isVerboseLogging,
        AnalyticsConstants.SETTING_ALLOW_TESTS_IN_SOURCES to settings.isAllowTestsInSourcesRoot,
        AnalyticsConstants.SETTING_FILE_PATH_LOGGING to settings.isFilePathLoggingEnabled,
      )
    } catch (t: Throwable) {
      // Fail-safe: this runs while settings are applied, and analytics should never fail that.
      emptyMap()
    }

  /**
   * Reports one settings change event for each setting whose value differs between [before] and [after], two
   * [settingValues] results. Settings missing from [before] report nothing.
   */
  @JvmStatic
  fun reportSettingsChanges(project: Project?, before: Map<String, Boolean>, after: Map<String, Boolean>) {
    // Fail-safe, like report.
    try {
      for ((setting, enabled) in after) {
        val previous = before[setting] ?: continue
        if (previous != enabled) report(SettingsChangeData(project, setting, enabled))
      }
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  /**
   * Reports the settings snapshot event (the current [settingValues]) once the project's Dart Tooling Daemon connection
   * is up: it delivers analytics events, and an event reported before that can be dropped. Reports nothing if the
   * connection doesn't come up (see [DtdUtils.readyDtdService]), or if the project has no Flutter SDK, without which
   * it can't.
   */
  @JvmStatic
  fun reportSettingsSnapshotWhenReady(project: Project) {
    // Fail-safe, like report: this runs during project startup.
    try {
      if (project.isDisposed || FlutterSdk.getFlutterSdk(project) == null) return
      reportSettingsSnapshotWhenReady(project, DtdUtils().readyDtdService(project))
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  /** Reports the settings snapshot event once [ready] completes, and nothing if it fails. */
  @VisibleForTesting
  @JvmStatic
  fun reportSettingsSnapshotWhenReady(project: Project, ready: CompletableFuture<*>) {
    whenReady(project, ready) {
      val values = settingValues(FlutterSettings.getInstance())
      if (values.isNotEmpty()) report(SettingsSnapshotData(project, values))
    }
  }

  /** Runs [action] once [ready] completes, unless it fails or the project is disposed by then. */
  private fun whenReady(project: Project, ready: CompletableFuture<*>, action: () -> Unit) {
    // Fail-safe, like report: an exception in the callback stays in the future that thenRun returns.
    try {
      ready.thenRun {
        if (!project.isDisposed) action()
      }
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  /** A project type's `TEMPLATE_*` value (explicit, so renaming the enum doesn't change the reported values). */
  @VisibleForTesting
  @JvmStatic
  fun templateFor(type: FlutterProjectType?): String = when (type) {
    FlutterProjectType.APP -> AnalyticsConstants.TEMPLATE_APP
    FlutterProjectType.PLUGIN -> AnalyticsConstants.TEMPLATE_PLUGIN
    FlutterProjectType.PACKAGE -> AnalyticsConstants.TEMPLATE_PACKAGE
    FlutterProjectType.MODULE -> AnalyticsConstants.TEMPLATE_MODULE
    FlutterProjectType.SKELETON -> AnalyticsConstants.TEMPLATE_SKELETON
    FlutterProjectType.PLUGIN_FFI -> AnalyticsConstants.TEMPLATE_PLUGIN_FFI
    FlutterProjectType.EMPTY_PROJECT -> AnalyticsConstants.TEMPLATE_EMPTY
    // IMPORT is only offered with the experimental modules flag.
    FlutterProjectType.IMPORT, null -> AnalyticsConstants.TEMPLATE_OTHER
  }

  /**
   * Reports the project wizard event for a project or module that `flutter create` has just created in [project], from
   * the [settings] the command ran with: never the name, location, description or organization.
   *
   * A new project isn't open yet, and can't deliver events until it is: its event is kept on the project until
   * [reportPendingProjectCreation] is called after it has opened. For a module added to an open project, that call is
   * made here.
   */
  @JvmStatic
  fun reportProjectCreated(project: Project, settings: FlutterCreateAdditionalSettings) {
    // Fail-safe, like report: this runs while the wizard creates the project.
    try {
      val data = ProjectCreationData(project, templateFor(settings.type), settings.platformsArg)
      project.putUserData(PENDING_PROJECT_CREATION, data)
      if (project.isOpen) reportPendingProjectCreation(project)
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  /**
   * Reports the project wizard event that [reportProjectCreated] kept on [project], if any, once the project's Dart
   * Tooling Daemon connection is up (see [reportSettingsSnapshotWhenReady]), and nothing if it doesn't come up. The
   * event is reported at most once.
   */
  @JvmStatic
  fun reportPendingProjectCreation(project: Project) {
    // Fail-safe, like report: this runs during project startup.
    try {
      if (project.isDisposed || project.getUserData(PENDING_PROJECT_CREATION) == null) return
      reportPendingProjectCreation(project, DtdUtils().readyDtdService(project))
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  /** Reports the pending project wizard event once [ready] completes, and nothing if it fails. */
  @VisibleForTesting
  @JvmStatic
  fun reportPendingProjectCreation(project: Project, ready: CompletableFuture<*>) {
    // Fail-safe, like report.
    try {
      // Taken and cleared in one step: project startup (a background thread) and the wizard (the UI thread) both get here.
      val data = synchronized(pendingProjectCreationLock) {
        project.getUserData(PENDING_PROJECT_CREATION)?.also { project.putUserData(PENDING_PROJECT_CREATION, null) }
      } ?: return
      whenReady(project, ready) { report(data) }
    } catch (t: Throwable) {
      // Ignored.
    }
  }

  @JvmStatic
  fun reportReloadOnSave(project: Project?, trigger: String, outcome: String, durationMs: Int?, errorCode: Int?) {
    report(ReloadOnSaveData(project, trigger, outcome, durationMs, errorCode))
  }

  /**
   * Reports a `flutter build` process that ended; the outcome is derived from [exitCode].
   *
   * @param buildTarget the `FlutterBuildActionGroup.BuildType` value, e.g. `apk`.
   */
  @JvmStatic
  fun reportBuild(project: Project?, buildTarget: String, exitCode: Int, durationMs: Int) {
    val outcome = if (exitCode == 0) AnalyticsConstants.OUTCOME_SUCCESS else AnalyticsConstants.OUTCOME_ERROR
    report(BuildData(project, buildTarget, outcome, exitCode, durationMs))
  }

  /** Reports a `flutter build` whose process couldn't be launched. */
  @JvmStatic
  fun reportBuildNotStarted(project: Project?, buildTarget: String) {
    report(BuildData(project, buildTarget, AnalyticsConstants.OUTCOME_NOT_STARTED, null, null))
  }

  @JvmStatic
  fun reportWidgetPreview(project: Project?, id: String, reason: String?) {
    report(WidgetPreviewData(project, id, reason))
  }

  @JvmStatic
  fun reportEmbeddedBrowser(project: Project?, id: String, engine: String, feature: String, newTab: Boolean, reason: String?) {
    report(EmbeddedBrowserData(project, id, engine, feature, newTab, reason))
  }
}
