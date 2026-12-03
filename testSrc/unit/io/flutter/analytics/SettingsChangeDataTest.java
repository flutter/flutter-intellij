/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.analytics;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.settings.FlutterSettings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Checks the analytics events sent when Flutter settings change, and which settings are covered.
 */
public class SettingsChangeDataTest extends BasePlatformTestCase {

  /** The reported settings, in order: each id and the setting it reads. */
  private static final Map<String, Function<FlutterSettings, Boolean>> REPORTED_SETTINGS = new LinkedHashMap<>();

  static {
    REPORTED_SETTINGS.put("reload_on_save", FlutterSettings::isReloadOnSave);
    REPORTED_SETTINGS.put("format_on_save", FlutterSettings::isFormatCodeOnSave);
    REPORTED_SETTINGS.put("organize_imports_on_save", FlutterSettings::isOrganizeImportsOnSave);
    REPORTED_SETTINGS.put("show_structured_errors", FlutterSettings::isShowStructuredErrors);
    REPORTED_SETTINGS.put("include_all_stack_traces", FlutterSettings::isIncludeAllStackTraces);
    REPORTED_SETTINGS.put("open_inspector_on_launch", FlutterSettings::isOpenInspectorOnAppLaunch);
    REPORTED_SETTINGS.put("preserve_logs", FlutterSettings::isPerserveLogsDuringHotReloadAndRestart);
    REPORTED_SETTINGS.put("jcef_browser", FlutterSettings::isEnableJcefBrowser);
    REPORTED_SETTINGS.put("verbose_logging", FlutterSettings::isVerboseLogging);
    REPORTED_SETTINGS.put("allow_tests_in_sources", FlutterSettings::isAllowTestsInSourcesRoot);
    REPORTED_SETTINGS.put("file_path_logging", FlutterSettings::isFilePathLoggingEnabled);
  }

  public void testReportsOneEventPerChangedSetting() {
    final Map<String, Boolean> before = values(false);
    before.put("reload_on_save", true);
    final Map<String, Boolean> after = values(false);
    after.put("format_on_save", true);

    final List<AnalyticsData> events = record(() -> Analytics.reportSettingsChanges(getProject(), before, after));

    assertSize(2, events);
    // In the order of the reported settings.
    assertChange(events.get(0), "reload_on_save", false);
    assertChange(events.get(1), "format_on_save", true);
  }

  public void testUnchangedSettingsReportNothing() {
    assertEmpty(record(() -> Analytics.reportSettingsChanges(getProject(), values(true), values(true))));
  }

  public void testSettingsThatCouldNotBeReadBeforeReportNothing() {
    assertEmpty(record(() -> Analytics.reportSettingsChanges(getProject(), Map.of(), values(true))));
  }

  public void testEachIdReportsItsOwnSetting() {
    for (Map.Entry<String, Function<FlutterSettings, Boolean>> reported : REPORTED_SETTINGS.entrySet()) {
      // Only this setting is on.
      final FlutterSettings settings = mock(FlutterSettings.class);
      when(reported.getValue().apply(settings)).thenReturn(true);

      final Map<String, Boolean> values = Analytics.settingValues(settings);

      assertOrderedEquals(values.keySet(), REPORTED_SETTINGS.keySet());
      for (String id : REPORTED_SETTINGS.keySet()) {
        assertEquals(id, Boolean.valueOf(id.equals(reported.getKey())), values.get(id));
      }
    }
  }

  public void testSettingValuesSkipsUnreportedSettings() {
    final FlutterSettings settings = mock(FlutterSettings.class);

    Analytics.settingValues(settings);

    // Nothing reads "Show build method guides"; closing labels read as off until first set; the font packages are free text.
    verify(settings, never()).isShowBuildMethodGuides();
    verify(settings, never()).isShowClosingLabels();
    verify(settings, never()).getFontPackages();
  }

  public void testSettingValuesIsEmptyWhenSettingsCannotBeRead() {
    final FlutterSettings settings = mock(FlutterSettings.class);
    when(settings.isVerboseLogging()).thenThrow(new IllegalStateException());

    assertEmpty(Analytics.settingValues(settings).keySet());
  }

  private void assertChange(AnalyticsData event, String setting, boolean enabled) {
    assertEquals(setting, event.getId());
    assertEquals(AnalyticsConstants.SETTINGS_CHANGE_TYPE, event.getData().get("type"));
    assertEquals(Boolean.valueOf(enabled), event.getData().get("enabled"));
    assertSame(getProject(), event.getProject());
  }

  private static Map<String, Boolean> values(boolean value) {
    final Map<String, Boolean> values = new LinkedHashMap<>();
    for (String setting : REPORTED_SETTINGS.keySet()) {
      values.put(setting, value);
    }
    return values;
  }

  private static List<AnalyticsData> record(Runnable action) {
    final List<AnalyticsData> events = new ArrayList<>();
    com.jetbrains.lang.dart.analytics.Analytics.withReportObserver(events::add, action);
    return events;
  }
}
