/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.testing;

import com.intellij.ui.components.labels.LinkLabel;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.utils.LabelInput;
import org.jetbrains.annotations.NotNull;

import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Helpers for tests of the analytics events reported by the links of a panel that is built from {@link LabelInput}s.
 */
public class LabelInputTesting {
  private LabelInputTesting() {
  }

  /**
   * The texts of the links among {@code labels} (the ones with a listener), in order.
   */
  public static @NotNull List<String> linkTexts(@NotNull List<LabelInput> labels) {
    return labels.stream().filter(label -> label.listener != null).map(label -> label.text).toList();
  }

  /**
   * The one link among {@code labels} with the given text.
   */
  public static @NotNull LabelInput link(@NotNull List<LabelInput> labels, @NotNull String text) {
    final List<LabelInput> matches = labels.stream().filter(label -> label.listener != null && text.equals(label.text)).toList();
    assertEquals("links named " + text, 1, matches.size());
    return matches.get(0);
  }

  /**
   * Clicks {@code link}, and adds the analytics events reported meanwhile to {@code events}, each one as it's reported: so what the link
   * does can check that its click was reported first.
   * <p>
   * The link's listener is set on a {@link LinkLabel} the way the panels do it, and the label is clicked with {@code doClick}, which is
   * what a mouse click on it calls. The label isn't the one of a panel that was shown.
   */
  public static void click(@NotNull LabelInput link, @NotNull List<AnalyticsData> events) {
    final LinkLabel<String> label = new LinkLabel<>(link.text, null);
    label.setListener(link.listener, null);
    Analytics.withReportObserver(events::add, label::doClick);
  }
}
