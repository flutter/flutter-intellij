/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.inspections;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.HyperlinkLabel;
import com.intellij.util.ui.UIUtil;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.analytics.AnalyticsConstants;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Checks the analytics events sent by the links of the "no Flutter SDK" banner.
 */
public class SdkConfigurationNotificationProviderTest extends BasePlatformTestCase {

  private final AtomicInteger settingsOpened = new AtomicInteger();
  private EditorNotificationPanel panel;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    // A stand-in for opening the settings dialog, which can't be shown in a test.
    panel = SdkConfigurationNotificationProvider.createNoFlutterSdkPanel(getProject(), settingsOpened::incrementAndGet);
  }

  public void testOpenSettingsClickReportsAndOpensSettings() {
    assertBannerEvent(SdkConfigurationNotificationProvider.OPEN_SETTINGS_ID, click("Open Flutter settings"));

    assertEquals(1, settingsOpened.get());
  }

  public void testDismissClickReportsAndHidesTheBanner() {
    assertBannerEvent(AnalyticsConstants.NOTIFICATION_DISMISS_ID, click("Dismiss"));

    assertFalse(panel.isVisible());
    assertEquals(0, settingsOpened.get());
  }

  private void assertBannerEvent(@NotNull String id, @NotNull List<AnalyticsData> events) {
    final AnalyticsData event = assertOneElement(events);
    assertEquals(id, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals(SdkConfigurationNotificationProvider.PLACE, event.getData().get("place"));
    assertEquals(Set.of("id", "type", "place"), event.getData().keySet());
    assertSame(getProject(), event.getProject());
  }

  private @NotNull List<AnalyticsData> click(@NotNull String linkText) {
    final HyperlinkLabel link = assertOneElement(
      UIUtil.findComponentsOfType(panel, HyperlinkLabel.class).stream().filter(label -> linkText.equals(label.getText())).toList());
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, link::doClick);
    return events;
  }
}
