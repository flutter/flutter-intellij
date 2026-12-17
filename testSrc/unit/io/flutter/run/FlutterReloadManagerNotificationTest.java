/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.run;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.openapi.wm.ex.ToolWindowManagerEx;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import com.jetbrains.lang.dart.ide.errorTreeView.DartProblemsView;
import io.flutter.FlutterMessages;

import java.util.List;

import static io.flutter.testing.NotificationTesting.assertClickEvent;
import static io.flutter.testing.NotificationTesting.click;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Checks the analytics event sent by the "View Issues" action of the "Reload not performed" notification.
 */
public class FlutterReloadManagerNotificationTest extends BasePlatformTestCase {

  public void testViewIssuesReportsAndOpensTheAnalysisWindow() {
    // Stand-ins for the tool windows: the test IDE has no Dart Analysis window.
    final ToolWindow dartAnalysisWindow = mock(ToolWindow.class);
    final ToolWindowManager toolWindowManager = mock(ToolWindowManagerEx.class);
    when(toolWindowManager.getToolWindow(DartProblemsView.TOOLWINDOW_ID)).thenReturn(dartAnalysisWindow);
    ServiceContainerUtil.replaceService(getProject(), ToolWindowManager.class, toolWindowManager, getTestRootDisposable());
    final Notification notification = new Notification(
      FlutterMessages.FLUTTER_NOTIFICATION_GROUP_ID, "Reload not performed", "Analysis issues found", NotificationType.ERROR);
    FlutterReloadManager.addViewIssuesAction(notification, getProject());

    final List<AnalyticsData> events = click(notification, "View Issues");

    assertClickEvent(FlutterReloadManager.VIEW_ISSUES_ID, FlutterReloadManager.ANALYSIS_NOTIFICATION_PLACE, events);
    assertSame(getProject(), events.get(0).getProject());
    verify(dartAnalysisWindow).activate(null);
    assertTrue(notification.isExpired());
  }
}
