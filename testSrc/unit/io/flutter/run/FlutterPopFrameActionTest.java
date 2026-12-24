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
import com.intellij.openapi.project.Project;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.frame.XStackFrame;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.vmService.frame.DartVmServiceStackFrame;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Checks the analytics event sent by the debugger's "Drop Frame (Flutter)" button.
 */
public class FlutterPopFrameActionTest extends BasePlatformTestCase {
  private static final String DROP = "drop";
  private static final String REPORT = "report";

  // What a click did, in order: asked the debugger to drop a frame, reported an event.
  private final List<String> steps = new ArrayList<>();

  public void testDroppingAFrameReportsWithTheExplicitId() {
    final AnAction action = new FlutterPopFrameAction();
    // Debug sessions create their own instances, which aren't registered with the ActionManager.
    assertNull(ActionManager.getInstance().getId(action));

    final AnalyticsData event = assertOneElement(click(action, getProject(), sessionAt(dartFrame())));

    assertEquals(FlutterPopFrameAction.ID, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals(ActionPlaces.DEBUGGER_TOOLBAR, event.getData().get("place"));
    // Nothing else: not the frame.
    assertEquals(Set.of("id", "type", "place"), event.getData().keySet());
    assertSame(getProject(), event.getProject());
    // The button still does its job, and the event follows it.
    assertEquals(List.of(DROP, REPORT), steps);
  }

  public void testAClickOnAFrameThatIsNotADartFrameReportsNothing() {
    assertEmpty(click(new FlutterPopFrameAction(), getProject(), sessionAt(mock(XStackFrame.class))));

    assertEmpty(steps);
  }

  public void testAClickWithNoDebugSessionReportsNothing() {
    assertEmpty(click(new FlutterPopFrameAction(), getProject(), null));

    assertEmpty(steps);
  }

  public void testAClickWithNoProjectDropsAndReportsNothing() {
    assertEmpty(click(new FlutterPopFrameAction(), null, sessionAt(dartFrame())));

    assertEmpty(steps);
  }

  /** A Dart frame, which notes when the debugger is asked to drop it. */
  private @NotNull DartVmServiceStackFrame dartFrame() {
    final DartVmServiceStackFrame frame = mock(DartVmServiceStackFrame.class);
    doAnswer(invocation -> {
      steps.add(DROP);
      return null;
    }).when(frame).dropFrame();
    return frame;
  }

  /** A debug session that is stopped at {@code frame}. */
  private static @NotNull XDebugSession sessionAt(@NotNull XStackFrame frame) {
    final XDebugSession session = mock(XDebugSession.class);
    when(session.getCurrentStackFrame()).thenReturn(frame);
    return session;
  }

  /** Clicks the button on the debugger toolbar of {@code session}, and returns the analytics events reported meanwhile. */
  private @NotNull List<AnalyticsData> click(@NotNull AnAction action, @Nullable Project project, @Nullable XDebugSession session) {
    final DataContext context = dataId -> {
      if (CommonDataKeys.PROJECT.is(dataId)) return project;
      if (XDebugSession.DATA_KEY.is(dataId)) return session;
      return null;
    };
    final AnActionEvent event = AnActionEvent.createEvent(action, context, null, ActionPlaces.DEBUGGER_TOOLBAR, ActionUiKind.NONE, null);
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(reported -> {
      steps.add(REPORT);
      events.add(reported);
    }, () -> action.actionPerformed(event));
    return events;
  }
}
