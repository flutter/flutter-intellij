/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.logging;

import com.intellij.notification.Notification;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.AnalyticsData;

import java.util.ArrayList;
import java.util.List;

import static io.flutter.testing.NotificationTesting.assertClickEvent;
import static io.flutter.testing.NotificationTesting.click;

/**
 * Checks the analytics event sent by the "Inspect Widget" action of the notification shown for a Flutter error that
 * links to a widget.
 */
public class FlutterConsoleLogManagerNotificationTest extends BasePlatformTestCase {

  public void testInspectWidgetReportsAndInspects() {
    final List<Notification> inspected = new ArrayList<>();
    final String errorSummary = "A RenderFlex overflowed by 42 pixels on the right.";
    final Notification notification = FlutterConsoleLogManager.createDeepLinkNotification(getProject(), errorSummary, inspected::add);
    assertEquals(errorSummary, notification.getContent());

    final List<AnalyticsData> events = click(notification, "Inspect Widget");

    // Not the error's text.
    assertClickEvent(FlutterConsoleLogManager.INSPECT_WIDGET_ID, FlutterConsoleLogManager.DEEP_LINK_NOTIFICATION_PLACE, events);
    assertSame(getProject(), events.get(0).getProject());
    assertEquals(List.of(notification), inspected);
  }
}
