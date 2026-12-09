/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.run;

import com.intellij.notification.Notification;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.analytics.AnalyticsConstants;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static io.flutter.testing.NotificationTesting.assertClickEvent;
import static io.flutter.testing.NotificationTesting.click;

/**
 * Checks the analytics event sent by the "Learn More" action of the first-run hot reload tip.
 */
public class FlutterRunNotificationsTest extends BasePlatformTestCase {

  public void testLearnMoreReportsAndOpensThePage() {
    final AtomicInteger learnMoreOpened = new AtomicInteger();
    final Notification notification = FlutterRunNotifications.createFirstReloadNotification(getProject(), learnMoreOpened::incrementAndGet);

    final List<AnalyticsData> events = click(notification, "Learn More");

    assertClickEvent(AnalyticsConstants.NOTIFICATION_LEARN_MORE_ID, FlutterRunNotifications.PLACE, events);
    assertSame(getProject(), events.get(0).getProject());
    assertEquals(1, learnMoreOpened.get());
    assertTrue(notification.isExpired());
  }
}
