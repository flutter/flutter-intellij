/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.testing;

import com.intellij.notification.Notification;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;

/**
 * Helpers for tests of the analytics events reported by a notification's actions, and by other clicks reported the same way.
 */
public class NotificationTesting {
  private NotificationTesting() {
  }

  /**
   * Runs the action of {@code notification} with the given text, and returns the analytics events reported meanwhile.
   * <p>
   * This calls the action's {@code actionPerformed} directly. A real click goes through the platform, which first checks that the action
   * is enabled and, while indexing, that it's {@code DumbAware}.
   */
  public static @NotNull List<AnalyticsData> click(@NotNull Notification notification, @NotNull String actionText) {
    final List<AnAction> matches =
      notification.getActions().stream().filter(action -> actionText.equals(action.getTemplateText())).toList();
    assertEquals("actions named " + actionText, 1, matches.size());
    final AnAction action = matches.get(0);
    final AnActionEvent event = AnActionEvent.createEvent(action, DataContext.EMPTY_CONTEXT, null, "test", ActionUiKind.NONE, null);
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, () -> action.actionPerformed(event));
    return events;
  }

  /**
   * Checks that {@code events} is a single action event with the given id and place, and no other fields.
   */
  public static void assertClickEvent(@NotNull String id, @NotNull String place, @NotNull List<AnalyticsData> events) {
    assertEquals(1, events.size());
    final AnalyticsData event = events.get(0);
    assertEquals(id, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals(place, event.getData().get("place"));
    assertEquals(Set.of("id", "type", "place"), event.getData().keySet());
  }
}
