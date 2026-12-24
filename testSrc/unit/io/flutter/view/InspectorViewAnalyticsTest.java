/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.view;

import com.intellij.openapi.wm.ToolWindow;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.devtools.DevToolsIdeFeature;
import io.flutter.jxbrowser.JxBrowserManager;
import io.flutter.jxbrowser.JxBrowserStatus;
import io.flutter.run.OpenDevToolsAction;
import io.flutter.run.daemon.FlutterApp;
import io.flutter.testing.LabelInputTesting;
import io.flutter.testing.NotificationTesting;
import io.flutter.utils.JxBrowserUtils;
import io.flutter.utils.LabelInput;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Checks the analytics events sent when the links that {@link InspectorView} shows in place of the embedded browser are clicked.
 */
public class InspectorViewAnalyticsTest extends BasePlatformTestCase {
  private static final String RETRY = "Retry installation?";
  private static final String OPEN_DEVTOOLS = "Open DevTools in the browser?";
  private static final DevToolsIdeFeature IDE_FEATURE = DevToolsIdeFeature.TOOL_WINDOW;

  /** The analytics events reported by the clicks. */
  private final List<AnalyticsData> events = new ArrayList<>();

  /** The panels of labels and links that the view presented, oldest first. */
  private final List<List<LabelInput>> panels = new ArrayList<>();

  /** The {@code isEmbedded} argument of each request to open the inspector with DevTools. */
  private final List<Boolean> openedEmbedded = new ArrayList<>();

  /** How many times the view started to wait for the JxBrowser installation. */
  private int installationWaits;

  private JxBrowserManager jxBrowserManager;
  private FlutterApp app;
  private ToolWindow toolWindow;
  private InspectorView view;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    jxBrowserManager = mock(JxBrowserManager.class);
    when(jxBrowserManager.getStatus()).thenReturn(JxBrowserStatus.INSTALLATION_IN_PROGRESS);
    // A click is reported before its link does its work.
    doAnswer(invocation -> {
      assertSize(1, events);
      return null;
    }).when(jxBrowserManager).retryFromFailed(any());
    final JxBrowserUtils jxBrowserUtils = mock(JxBrowserUtils.class);
    when(jxBrowserUtils.licenseIsSet()).thenReturn(true);
    app = mock(FlutterApp.class);
    when(app.getProject()).thenReturn(getProject());
    toolWindow = mock(ToolWindow.class);

    // The panels are recorded, not shown.
    final ViewUtils viewUtils = new ViewUtils() {
      @Override
      public void presentLabel(ToolWindow toolWindow, String text) {
      }

      @Override
      public void presentClickableLabel(ToolWindow toolWindow, List<LabelInput> labels) {
        panels.add(labels);
      }
    };
    // What the links lead to is recorded: no DevTools server, browser or installation is started.
    view = new InspectorView(getProject(), jxBrowserManager, jxBrowserUtils, viewUtils) {
      @Override
      protected void openInspectorWithDevTools(FlutterApp app, ToolWindow toolWindow, boolean isEmbedded, DevToolsIdeFeature ideFeature) {
        // A click is reported before its link does its work.
        assertSize(1, events);
        openedEmbedded.add(isEmbedded);
      }

      @Override
      protected void setUpToolWindowListener(FlutterApp app, ToolWindow toolWindow, boolean isEmbedded, DevToolsIdeFeature ideFeature) {
      }

      @Override
      protected void startJxBrowserInstallationWaitingThread(FlutterApp app, ToolWindow toolWindow, DevToolsIdeFeature ideFeature) {
        installationWaits++;
      }
    };
  }

  public void testRetryLinkReportsAndRetriesTheInstallation() {
    view.handleJxBrowserInstallationFailed(app, toolWindow, IDE_FEATURE);
    final List<LabelInput> failedPanel = assertOneElement(panels);
    assertEquals(List.of(RETRY, OPEN_DEVTOOLS), LabelInputTesting.linkTexts(failedPanel));

    LabelInputTesting.click(LabelInputTesting.link(failedPanel, RETRY), events);

    assertFallbackClick(JxBrowserManager.RETRY_INSTALL_ID);
    // The link still does its job: it retries, and shows the "installing" panel while it waits for the installation.
    verify(jxBrowserManager).retryFromFailed(getProject());
    assertEquals(2, panels.size());
    assertEquals(InspectorView.INSTALLATION_IN_PROGRESS_LABEL, panels.get(1).get(0).text);
    assertEquals(1, installationWaits);
    assertEmpty(openedEmbedded);
  }

  public void testOpenDevToolsLinkOfTheFailedPanelReportsAndOpensDevToolsInTheBrowser() {
    view.handleJxBrowserInstallationFailed(app, toolWindow, IDE_FEATURE);

    LabelInputTesting.click(LabelInputTesting.link(assertOneElement(panels), OPEN_DEVTOOLS), events);

    // The id of the registered action that opens DevTools in the browser.
    assertFallbackClick(OpenDevToolsAction.ID);
    // The link still does its job: it opens the inspector with DevTools, not embedded.
    assertEquals(List.of(false), openedEmbedded);
    verify(jxBrowserManager, never()).retryFromFailed(any());
    assertEquals(0, installationWaits);
  }

  public void testOpenDevToolsLinkOfAMessagePanelReportsAndOpensDevToolsInTheBrowser() {
    // The panel of the other cases: the installation is in progress, timed out or ended unexpectedly.
    view.presentOpenDevToolsOptionWithMessage(app, toolWindow, InspectorView.INSTALLATION_TIMED_OUT_LABEL, IDE_FEATURE);
    final List<LabelInput> panel = assertOneElement(panels);
    assertEquals(List.of(OPEN_DEVTOOLS), LabelInputTesting.linkTexts(panel));

    LabelInputTesting.click(LabelInputTesting.link(panel, OPEN_DEVTOOLS), events);

    assertFallbackClick(OpenDevToolsAction.ID);
    assertEquals(List.of(false), openedEmbedded);
  }

  /** Checks that the clicks reported one event, with the given id, sent through this project, and nothing else. */
  private void assertFallbackClick(@NotNull String id) {
    // Only the id, type and place: never the URL, or the failure that the panel is about.
    NotificationTesting.assertClickEvent(id, EmbeddedBrowser.FALLBACK_PLACE, events);
    // Events without a project are dropped by the Dart reporter.
    assertSame(getProject(), events.get(0).getProject());
  }
}
