/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.editor;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.HyperlinkLabel;
import com.intellij.util.ui.UIUtil;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.editor.FlutterPubspecNotificationProvider.FlutterPubspecActionsPanel;
import io.flutter.pub.PubRoot;
import io.flutter.sdk.FlutterSdk;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Checks the analytics events sent by the links of the "Flutter commands" banner in pubspec.yaml editors.
 */
public class FlutterPubspecNotificationProviderTest extends BasePlatformTestCase {

  private FlutterSdk sdk;
  private FlutterPubspecActionsPanel panel;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    final VirtualFile pubspec = myFixture.addFileToProject("pubspec.yaml", "name: demo\n").getVirtualFile();
    final FileEditor editor = mock(FileEditor.class);
    when(editor.getFile()).thenReturn(pubspec);
    // A mock SDK, so the links start no processes.
    sdk = mock(FlutterSdk.class);
    panel = new FlutterPubspecActionsPanel(editor, getProject(), sdk);
  }

  public void testPubGetClickReportsAndRuns() {
    assertBannerEvent(FlutterPubspecActionsPanel.PUB_GET_ID, click("Pub get"));

    verify(sdk).startPubGet(any(PubRoot.class), eq(getProject()));
    verifyNoMoreInteractions(sdk);
  }

  public void testPubUpgradeClickReportsAndRuns() {
    assertBannerEvent(FlutterPubspecActionsPanel.PUB_UPGRADE_ID, click("Pub upgrade"));

    verify(sdk).startPubUpgrade(any(PubRoot.class), eq(getProject()));
    verifyNoMoreInteractions(sdk);
  }

  public void testPubOutdatedClickReportsAndRuns() {
    assertBannerEvent(FlutterPubspecActionsPanel.PUB_OUTDATED_ID, click("Pub outdated"));

    verify(sdk).startPubOutdated(any(PubRoot.class), eq(getProject()));
    verifyNoMoreInteractions(sdk);
  }

  public void testFlutterDoctorClickReportsWithTheBannerPlace() {
    // The link runs the registered flutter.doctor action, which reports its own event. This project has no Flutter
    // SDK, so the action only asks whether to configure one (answered "no" here) and starts nothing.
    TestDialogManager.setTestDialog(TestDialog.NO, getTestRootDisposable());

    final AnalyticsData event = assertOneElement(click("Flutter doctor"));

    assertEquals("flutter.doctor", event.getId());
    assertEquals(FlutterPubspecActionsPanel.PLACE, event.getData().get("place"));
    verifyNoMoreInteractions(sdk);
  }

  private void assertBannerEvent(@NotNull String id, @NotNull List<AnalyticsData> events) {
    final AnalyticsData event = assertOneElement(events);
    assertEquals(id, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals(FlutterPubspecActionsPanel.PLACE, event.getData().get("place"));
    assertSame(getProject(), event.getProject());
  }

  private @NotNull List<AnalyticsData> click(@NotNull String linkText) {
    final HyperlinkLabel link = assertOneElement(
      UIUtil.findComponentsOfType(panel, HyperlinkLabel.class).stream().filter(label -> linkText.equals(label.getText())).toList());
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, link::doClick);
    return events;
  }
}
