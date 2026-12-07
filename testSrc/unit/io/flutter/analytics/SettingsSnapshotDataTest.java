/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.analytics;

import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import com.jetbrains.lang.dart.ide.toolingDaemon.DartToolingDaemonService;
import io.flutter.sdk.FlutterSdk;
import io.flutter.settings.FlutterSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Checks the settings snapshot analytics event: its fields, and that it waits until events can be delivered.
 */
public class SettingsSnapshotDataTest extends BasePlatformTestCase {

  private FlutterSettings settings;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    // A mock, so the test doesn't depend on the IDE's real settings. Every setting reads as off unless stubbed.
    settings = mock(FlutterSettings.class);
    FlutterSettings.setInstance(settings);
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      FlutterSettings.setInstance(null);
    }
    finally {
      super.tearDown();
    }
  }

  public void testReportsEverySettingAsABooleanField() {
    when(settings.isReloadOnSave()).thenReturn(true);
    when(settings.isEnableJcefBrowser()).thenReturn(true);

    final AnalyticsData event = assertOneElement(reportWhen(CompletableFuture.completedFuture(null)));

    assertEquals(AnalyticsConstants.SETTINGS_SNAPSHOT, event.getId());
    assertEquals(AnalyticsConstants.SETTINGS_TYPE, event.getData().get("type"));
    assertSame(getProject(), event.getProject());
    final Set<String> reportedSettings = Analytics.settingValues(settings).keySet();
    assertSize(11, reportedSettings);
    for (String setting : reportedSettings) {
      final boolean expected = setting.equals(AnalyticsConstants.SETTING_RELOAD_ON_SAVE) ||
                               setting.equals(AnalyticsConstants.SETTING_JCEF_BROWSER);
      assertEquals(setting, Boolean.valueOf(expected), event.getData().get(setting));
    }
    // Nothing besides the settings and the standard fields.
    for (String key : event.getData().keySet()) {
      assertTrue(key, reportedSettings.contains(key) || key.equals("id") || key.equals("type"));
    }
  }

  public void testWaitsUntilEventsCanBeDelivered() {
    final CompletableFuture<Void> ready = new CompletableFuture<>();
    final List<AnalyticsData> events = new ArrayList<>();

    com.jetbrains.lang.dart.analytics.Analytics.withReportObserver(events::add, () -> {
      Analytics.reportSettingsSnapshotWhenReady(getProject(), ready);
      assertEmpty(events);

      ready.complete(null);
    });

    assertEquals(AnalyticsConstants.SETTINGS_SNAPSHOT, assertOneElement(events).getId());
  }

  public void testReportsNothingIfEventsCanNeverBeDelivered() {
    assertEmpty(reportWhen(CompletableFuture.failedFuture(new Exception("Timed out waiting for DTD"))));
  }

  public void testReportsNothingIfSettingsCannotBeRead() {
    when(settings.isVerboseLogging()).thenThrow(new IllegalStateException());

    assertEmpty(reportWhen(CompletableFuture.completedFuture(null)));
  }

  public void testWithoutAFlutterSdkDoesNotWaitForTheDaemon() {
    // Without an SDK the daemon can't start, so there's nothing to wait for.
    final DartToolingDaemonService daemon = mock(DartToolingDaemonService.class);
    ServiceContainerUtil.registerOrReplaceServiceInstance(getProject(), DartToolingDaemonService.class, daemon, getTestRootDisposable());
    assertNull(FlutterSdk.getFlutterSdk(getProject()));
    final List<AnalyticsData> events = new ArrayList<>();

    com.jetbrains.lang.dart.analytics.Analytics.withReportObserver(
      events::add, () -> Analytics.reportSettingsSnapshotWhenReady(getProject()));

    assertEmpty(events);
    verifyNoInteractions(daemon);
  }

  private List<AnalyticsData> reportWhen(CompletableFuture<?> ready) {
    final List<AnalyticsData> events = new ArrayList<>();
    com.jetbrains.lang.dart.analytics.Analytics.withReportObserver(
      events::add, () -> Analytics.reportSettingsSnapshotWhenReady(getProject(), ready));
    return events;
  }
}
