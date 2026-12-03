/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.sdk;

import com.intellij.openapi.options.ConfigurationException;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.analytics.AnalyticsConstants;
import io.flutter.settings.FlutterSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Checks that applying the Flutter settings page reports the settings it changed.
 */
public class FlutterSettingsConfigurableTest extends BasePlatformTestCase {

  private FlutterSettings settings;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    // A mock, so the test doesn't write the IDE's real settings. Every setting reads as off.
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

  public void testApplyReportsOnlyTheSettingItChanged() {
    final FlutterSettingsConfigurable page = new FlutterSettingsConfigurable(getProject());
    try {
      // The page shows verbose logging off...
      page.reset();
      // ...while the stored value is on, so applying the page turns it off.
      final AtomicBoolean verboseLogging = new AtomicBoolean(true);
      when(settings.isVerboseLogging()).thenAnswer(invocation -> verboseLogging.get());
      doAnswer(invocation -> {
        verboseLogging.set(invocation.getArgument(0));
        return null;
      }).when(settings).setVerboseLogging(anyBoolean());

      final List<AnalyticsData> events = new ArrayList<>();
      Analytics.withReportObserver(events::add, () -> {
        try {
          page.apply();
        }
        catch (ConfigurationException e) {
          throw new AssertionError(e);
        }
      });

      final AnalyticsData event = assertOneElement(events);
      assertEquals(AnalyticsConstants.SETTING_VERBOSE_LOGGING, event.getId());
      assertEquals(AnalyticsConstants.SETTINGS_CHANGE_TYPE, event.getData().get("type"));
      assertEquals(Boolean.FALSE, event.getData().get("enabled"));
      assertSame(getProject(), event.getProject());
    }
    finally {
      page.disposeUIResources();
    }
  }
}
