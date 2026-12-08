/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.samples;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.HyperlinkLabel;
import com.intellij.util.ui.UIUtil;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Checks the analytics event sent by the sample links of the "View example on flutter.dev" banner.
 */
public class FlutterSampleActionsPanelTest extends BasePlatformTestCase {

  private final List<FlutterSample> browsed = new ArrayList<>();
  private final FlutterSample appBar = new FlutterSample("material", "AppBar");
  private final FlutterSample scaffold = new FlutterSample("material", "Scaffold");
  private FlutterSampleActionsPanel panel;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    panel = new FlutterSampleActionsPanel(getProject(), List.of(appBar, scaffold)) {
      @Override
      void browseTo(@NotNull FlutterSample sample) {
        // Recorded, so the test opens no browser.
        browsed.add(sample);
      }
    };
  }

  public void testSampleClickReportsAndOpensTheSample() {
    final AnalyticsData event = assertOneElement(click("Scaffold"));

    assertEquals(FlutterSampleActionsPanel.OPEN_SAMPLE_ID, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals(FlutterSampleActionsPanel.PLACE, event.getData().get("place"));
    assertSame(getProject(), event.getProject());
    // Nothing else: in particular not which sample.
    assertEquals(Set.of("id", "type", "place"), event.getData().keySet());
    assertEquals(List.of(scaffold), browsed);
  }

  private @NotNull List<AnalyticsData> click(@NotNull String linkText) {
    final HyperlinkLabel link = assertOneElement(
      UIUtil.findComponentsOfType(panel, HyperlinkLabel.class).stream().filter(label -> linkText.equals(label.getText())).toList());
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, link::doClick);
    return events;
  }
}
