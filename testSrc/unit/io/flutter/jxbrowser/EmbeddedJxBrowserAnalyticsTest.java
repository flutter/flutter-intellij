/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.jxbrowser;

import com.intellij.ide.browsers.BrowserLauncher;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.content.ContentManager;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.run.OpenDevToolsAction;
import io.flutter.testing.LabelInputTesting;
import io.flutter.testing.NotificationTesting;
import io.flutter.utils.JxBrowserUtils;
import io.flutter.utils.LabelInput;
import io.flutter.view.EmbeddedBrowser;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Checks the analytics events sent when the links that {@link EmbeddedJxBrowser} shows where JxBrowser failed to install are clicked.
 */
public class EmbeddedJxBrowserAnalyticsTest extends BasePlatformTestCase {
  private static final String RETRY = "Retry installation?";
  private static final String OPEN_DEVTOOLS = "Open DevTools in the browser?";

  /** The analytics events reported by the clicks. */
  private final List<AnalyticsData> events = new ArrayList<>();

  /** The panels of labels and links that the browser showed, oldest first. */
  private final List<List<LabelInput>> panels = new ArrayList<>();

  /** The system properties that the browser's constructor sets, and their values before the test. */
  private static final List<String> JXBROWSER_PROPERTIES =
    List.of("jxbrowser.force.dpi.awareness", "jxbrowser.logging.level", "jxbrowser.logging.file");
  private final Map<String, String> savedProperties = new HashMap<>();
  private CompletableFuture<JxBrowserStatus> savedInstallation;

  private JxBrowserManager jxBrowserManager;
  private BrowserLauncher browserLauncher;
  private ContentManager contentManager;
  private EmbeddedJxBrowser browser;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    // The browser's constructor adds a callback to the manager's static installation future and sets system properties: give it
    // a future of this test's own, and put everything back afterwards.
    savedInstallation = JxBrowserManager.installation;
    JxBrowserManager.installation = new CompletableFuture<>();
    for (String name : JXBROWSER_PROPERTIES) {
      savedProperties.put(name, System.getProperty(name));
    }
    // No real browser is opened.
    browserLauncher = mock(BrowserLauncher.class);
    ServiceContainerUtil.replaceService(
      ApplicationManager.getApplication(), BrowserLauncher.class, browserLauncher, getTestRootDisposable());

    // Nothing is installed: the manager is a mock. It says "installed", so the browser doesn't wait for an installation either.
    jxBrowserManager = mock(JxBrowserManager.class);
    when(jxBrowserManager.getStatus()).thenReturn(JxBrowserStatus.INSTALLED);
    // A click is reported before its link does its work.
    doAnswer(invocation -> {
      assertSize(1, events);
      return null;
    }).when(jxBrowserManager).retryFromFailed(any());
    final JxBrowserUtils jxBrowserUtils = mock(JxBrowserUtils.class);
    when(jxBrowserUtils.licenseIsSet()).thenReturn(true);
    // Disposed, so the panels aren't put into a tool window.
    contentManager = mock(ContentManager.class);
    when(contentManager.isDisposed()).thenReturn(true);

    browser = new EmbeddedJxBrowser(getProject(), jxBrowserManager, jxBrowserUtils) {
      @Override
      protected void showLabelsWithUrlLink(@NotNull List<LabelInput> labels, @NotNull ContentManager contentManager) {
        super.showLabelsWithUrlLink(labels, contentManager);
        panels.add(labels);
      }
    };
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      JxBrowserManager.installation = savedInstallation;
      savedProperties.forEach((name, value) -> {
        if (value == null) {
          System.clearProperty(name);
        }
        else {
          System.setProperty(name, value);
        }
      });
    }
    finally {
      super.tearDown();
    }
  }

  public void testRetryLinkReportsAndRetriesTheInstallation() {
    browser.handleJxBrowserInstallationFailed(contentManager);
    final List<LabelInput> failedPanel = assertOneElement(panels);
    assertEquals(List.of(RETRY, OPEN_DEVTOOLS), LabelInputTesting.linkTexts(failedPanel));

    LabelInputTesting.click(LabelInputTesting.link(failedPanel, RETRY), events);

    assertFallbackClick(JxBrowserManager.RETRY_INSTALL_ID);
    // The link still does its job: it retries, and shows the "installing" panel.
    verify(jxBrowserManager).retryFromFailed(getProject());
    assertEquals(2, panels.size());
    assertEquals("Installing JxBrowser...", panels.get(1).get(0).text);
    verifyNoInteractions(browserLauncher);
  }

  public void testOpenInBrowserLinkOfTheFailedPanelReports() {
    browser.handleJxBrowserInstallationFailed(contentManager);

    LabelInputTesting.click(LabelInputTesting.link(assertOneElement(panels), OPEN_DEVTOOLS), events);

    // The id of the registered action that opens DevTools in the browser.
    assertFallbackClick(OpenDevToolsAction.ID);
    // No panel was opened here, so the link has no URL to open: the click counts all the same. (EmbeddedBrowserAnalyticsTest opens one.)
    verifyNoInteractions(browserLauncher);
    verify(jxBrowserManager, never()).retryFromFailed(any());
  }

  /** Checks that the clicks reported one event, with the given id, sent through this project, and nothing else. */
  private void assertFallbackClick(@NotNull String id) {
    // Only the id, type and place: never the URL, or the failure that the panel is about.
    NotificationTesting.assertClickEvent(id, EmbeddedBrowser.FALLBACK_PLACE, events);
    // Events without a project are dropped by the Dart reporter.
    assertSame(getProject(), events.get(0).getProject());
  }
}
