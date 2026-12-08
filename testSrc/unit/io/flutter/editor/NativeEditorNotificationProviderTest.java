/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.editor;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.HyperlinkLabel;
import com.intellij.util.ui.UIUtil;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.FlutterBundle;
import io.flutter.analytics.AnalyticsConstants;
import io.flutter.editor.NativeEditorNotificationProvider.NativeEditorActionsPanel;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Checks the analytics events sent by the links of the "Flutter commands" banner in iOS and macOS files.
 */
public class NativeEditorNotificationProviderTest extends BasePlatformTestCase {
  private static final String OPEN_IN_XCODE_ID = "flutter.xcode.open";

  private NativeEditorNotificationProvider provider;
  private VirtualFile file;
  private NativeEditorActionsPanel panel;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    file = myFixture.addFileToProject("ios/Runner/AppDelegate.swift", "").getVirtualFile();
    final FileEditor editor = mock(FileEditor.class);
    when(editor.getFile()).thenReturn(file);
    provider = new NativeEditorNotificationProvider(getProject());
    panel = provider.new NativeEditorActionsPanel(editor, file.getParent().getParent(), OPEN_IN_XCODE_ID);
  }

  public void testOpenInXcodeClickIsAttributedToTheBanner() {
    // The link runs the registered action, which reports its own event. This project has no Xcode project, so the
    // action only shows an error notification and starts nothing.
    final String linkText = ActionManager.getInstance().getAction(OPEN_IN_XCODE_ID).getTemplatePresentation().getText();

    assertBannerEvent(OPEN_IN_XCODE_ID, click(linkText));
  }

  public void testHideClickReportsAndHidesTheBanner() {
    // A stand-in for a file on disk: the fixture's files aren't, and the banner is only offered for local files.
    final VirtualFile localFile = mock(VirtualFile.class);
    when(localFile.isInLocalFileSystem()).thenReturn(true);
    assertNotNull(provider.collectNotificationData(getProject(), localFile));

    assertBannerEvent(AnalyticsConstants.NOTIFICATION_DISMISS_ID,
                      click(FlutterBundle.message("flutter.androidstudio.open.hide.notification.text")));

    assertNull(provider.collectNotificationData(getProject(), localFile));
  }

  public void testVisibilityComesFromTheActionAndLeavesItsTemplateAlone() {
    // Without an Xcode project, the action isn't enabled for the file.
    assertFalse(panel.isVisible);

    // With one, it is, but only on macOS.
    final VirtualFile macosFile = myFixture.addFileToProject("macos/Runner/AppDelegate.swift", "").getVirtualFile();
    myFixture.addFileToProject("macos/Runner.xcworkspace/contents.xcworkspacedata", "");
    final FileEditor editor = mock(FileEditor.class);
    when(editor.getFile()).thenReturn(macosFile);
    final NativeEditorActionsPanel withXcodeProject =
      provider.new NativeEditorActionsPanel(editor, macosFile.getParent().getParent(), OPEN_IN_XCODE_ID);
    assertEquals(SystemInfo.isMac, withXcodeProject.isVisible);

    // The banner asks the action through a copy of its presentation; the action's own template is untouched.
    final Presentation template = ActionManager.getInstance().getAction(OPEN_IN_XCODE_ID).getTemplatePresentation();
    assertTrue(template.isVisible());
    assertTrue(template.isEnabled());
  }

  private void assertBannerEvent(@NotNull String id, @NotNull List<AnalyticsData> events) {
    final AnalyticsData event = assertOneElement(events);
    assertEquals(id, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals(NativeEditorActionsPanel.PLACE, event.getData().get("place"));
    assertEquals(Set.of("id", "type", "place"), event.getData().keySet());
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
