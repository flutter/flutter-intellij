/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.run;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionPlaces;
import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.ObservatoryConnector;
import io.flutter.run.daemon.DevToolsService;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Checks the analytics event sent when "Open Flutter DevTools in Browser" is clicked.
 */
public class OpenDevToolsActionTest extends BasePlatformTestCase {

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    // DevTools never becomes available, so the action reports the click and opens nothing.
    final DevToolsService devToolsService = mock(DevToolsService.class);
    when(devToolsService.getDevToolsInstance()).thenReturn(new CompletableFuture<>());
    ServiceContainerUtil.replaceService(getProject(), DevToolsService.class, devToolsService, getTestRootDisposable());
  }

  public void testMenuClickReports() {
    final AnalyticsData event = assertOneElement(record(new OpenDevToolsAction(), ActionPlaces.MAIN_MENU));

    assertEquals(OpenDevToolsAction.ID, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals(ActionPlaces.MAIN_MENU, event.getData().get("place"));
    assertSame(getProject(), event.getProject());
  }

  public void testConsoleToolbarClickReportsWithTheSameId() {
    // Console toolbars create their own instances, which aren't registered with the ActionManager.
    final AnAction action = new OpenDevToolsAction(mock(ObservatoryConnector.class), () -> true);
    assertNull(ActionManager.getInstance().getId(action));

    final AnalyticsData event = assertOneElement(record(action, "RunnerToolbar"));

    assertEquals(OpenDevToolsAction.ID, event.getId());
    assertEquals("RunnerToolbar", event.getData().get("place"));
  }

  public void testSecondRegistrationReportsWithTheSameId() {
    // plugin.xml registers the action a second time, outside any menu, so it's reachable from Find Action.
    final AnAction action = ActionManager.getInstance().getAction("io.flutter.OpenDevToolsAction");
    assertInstanceOf(action, OpenDevToolsAction.class);

    final AnalyticsData event = assertOneElement(record(action, ActionPlaces.ACTION_SEARCH));

    assertEquals(OpenDevToolsAction.ID, event.getId());
  }

  public void testClickWithoutAProjectReportsNothing() {
    final AnAction action = new OpenDevToolsAction();
    final AnActionEvent event = AnActionEvent.createEvent(action, dataId -> null, null, ActionPlaces.MAIN_MENU, ActionUiKind.NONE, null);
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, () -> action.actionPerformed(event));

    assertEmpty(events);
  }

  public void testIdIsARegisteredOpenDevToolsAction() {
    assertInstanceOf(ActionManager.getInstance().getAction(OpenDevToolsAction.ID), OpenDevToolsAction.class);
  }

  private @NotNull List<AnalyticsData> record(@NotNull AnAction action, @NotNull String place) {
    final DataContext context = dataId -> CommonDataKeys.PROJECT.is(dataId) ? getProject() : null;
    final AnActionEvent event = AnActionEvent.createEvent(action, context, null, place, ActionUiKind.NONE, null);
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, () -> action.actionPerformed(event));
    return events;
  }
}
