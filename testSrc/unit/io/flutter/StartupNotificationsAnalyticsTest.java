/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter;

import com.intellij.notification.Notification;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.ProjectOpenActivity.PackagesOutOfDateNotification;
import io.flutter.analytics.AnalyticsConstants;
import io.flutter.pub.PubRoot;
import io.flutter.settings.FlutterSettings;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static io.flutter.testing.NotificationTesting.assertClickEvent;
import static io.flutter.testing.NotificationTesting.click;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * Checks the analytics events sent by the actions of the notifications shown at project startup: the two Flutter SDK
 * version warnings, "Try Gemini in Android Studio", and "packages out of date".
 */
public class StartupNotificationsAnalyticsTest extends BasePlatformTestCase {

  private final AtomicInteger moreInfoOpened = new AtomicInteger();
  private FlutterSettings settings;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    // A mock, so the tests don't write to the IDE's real settings.
    settings = mock(FlutterSettings.class);
  }

  public void testUnsupportedSdkDismissReportsAndAcknowledges() {
    final Notification notification = FlutterInitializer.createSdkVersionNotification(getProject(), settings, "3.0.0", false);
    assertEquals("Support for v3.0.0 of the Flutter SDK has been removed and we are no longer fixing issues that result from this " +
                 "version. Consider updating to a more recent Flutter SDK.", notification.getContent());

    final List<AnalyticsData> events = click(notification, "Dismiss");

    // Not the SDK version.
    assertClickEvent(AnalyticsConstants.NOTIFICATION_DISMISS_ID, FlutterInitializer.SDK_UNSUPPORTED_PLACE, events);
    assertSame(getProject(), events.get(0).getProject());
    verify(settings).setSdkVersionOutdatedWarningAcknowledged("3.0.0", false, true);
    verifyNoMoreInteractions(settings);
    assertTrue(notification.isExpired());
  }

  public void testSdkAboutToLoseSupportDismissReportsAndAcknowledges() {
    final Notification notification = FlutterInitializer.createSdkVersionNotification(getProject(), settings, "3.10.0", true);
    assertEquals("Support for v3.10.0 of the Flutter SDK will be removed in an upcoming release of the Flutter plugin. Consider " +
                 "updating to a more recent Flutter SDK.", notification.getContent());

    final List<AnalyticsData> events = click(notification, "Dismiss");

    assertClickEvent(AnalyticsConstants.NOTIFICATION_DISMISS_ID, FlutterInitializer.SDK_SUNSET_PLACE, events);
    verify(settings).setSdkVersionOutdatedWarningAcknowledged("3.10.0", true, true);
    verifyNoMoreInteractions(settings);
    assertTrue(notification.isExpired());
  }

  public void testGeminiMoreInfoReportsOpensAndAcknowledges() {
    final Notification notification = FlutterInitializer.createGeminiNotification(getProject(), settings, moreInfoOpened::incrementAndGet);

    final List<AnalyticsData> events = click(notification, "More Info");

    assertClickEvent(AnalyticsConstants.NOTIFICATION_LEARN_MORE_ID, FlutterInitializer.GEMINI_PLACE, events);
    assertSame(getProject(), events.get(0).getProject());
    assertEquals(1, moreInfoOpened.get());
    verify(settings).setAndroidStudioBotAcknowledgedKey(true);
    assertTrue(notification.isExpired());
  }

  public void testGeminiDismissReportsAndAcknowledges() {
    final Notification notification = FlutterInitializer.createGeminiNotification(getProject(), settings, moreInfoOpened::incrementAndGet);

    final List<AnalyticsData> events = click(notification, "Dismiss");

    assertClickEvent(AnalyticsConstants.NOTIFICATION_DISMISS_ID, FlutterInitializer.GEMINI_PLACE, events);
    assertEquals(0, moreInfoOpened.get());
    verify(settings).setAndroidStudioBotAcknowledgedKey(true);
    assertTrue(notification.isExpired());
  }

  public void testPackagesOutOfDatePubGetReports() {
    final PubRoot root = mock(PubRoot.class);
    final Notification notification = new PackagesOutOfDateNotification(getProject(), root);
    // This project has no Flutter SDK, so the action only shows an error dialog (accepted here) and starts nothing.
    TestDialogManager.setTestDialog(TestDialog.OK, getTestRootDisposable());

    final List<AnalyticsData> events = click(notification, "Run 'flutter pub get'");

    assertClickEvent(PackagesOutOfDateNotification.PUB_GET_ID, PackagesOutOfDateNotification.PLACE, events);
    assertSame(getProject(), events.get(0).getProject());
    verifyNoInteractions(root);
    assertTrue(notification.isExpired());
  }
}
