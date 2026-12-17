/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.console;

import com.intellij.execution.filters.Filter;
import com.intellij.execution.filters.HyperlinkInfo;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.sdk.FlutterSdk;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Checks the analytics events sent when the links that {@link FlutterConsoleFilter} adds to a console are followed.
 */
public class FlutterConsoleFilterAnalyticsTest extends BasePlatformTestCase {

  public void testTheFlutterDoctorLinkReports() {
    final HyperlinkInfo link = linkFor("Run \"flutter doctor\" for information about installing additional components.");
    // This project has no Flutter SDK, so the link only shows an error dialog (accepted here) and starts nothing.
    assertNull(FlutterSdk.getFlutterSdk(getProject()));
    final List<String> dialogs = new ArrayList<>();
    TestDialogManager.setTestDialog(message -> {
      dialogs.add(message);
      return Messages.OK;
    }, getTestRootDisposable());

    assertLinkEvent(FlutterConsoleFilter.DOCTOR_ID, follow(link));
    assertEquals(List.of("Flutter SDK not found"), dialogs);
  }

  public void testAFileLinkReportsAndOpensTheFile() throws IOException {
    final VirtualFile root = addContentRootWith("lib/main.dart");
    final VirtualFile file = root.findFileByRelativePath("lib/main.dart");
    assertNotNull(file);

    final HyperlinkInfo link = linkFor("  • MyApp.build (lib/main.dart:1)");

    // Not the path, or the line of output.
    assertLinkEvent(FlutterConsoleFilter.OPEN_FILE_ID, follow(link));
    // The link still does its job.
    PlatformTestUtil.waitWithEventsDispatching(
      "The file wasn't opened", () -> FileEditorManager.getInstance(getProject()).isFileOpen(file), 10);
  }

  public void testAnXcodeLinkReports() throws IOException {
    final VirtualFile root = addContentRootWith("ios/Runner.xcworkspace/contents.xcworkspacedata");
    final VirtualFile workspace = root.findFileByRelativePath("ios/Runner.xcworkspace");
    assertNotNull(workspace);

    // The filter makes this kind of link for an Xcode workspace...
    assertInstanceOf(linkFor("open ios/Runner.xcworkspace"), FlutterConsoleFilter.OpenExternalFileHyperlink.class);

    // ...and following one reports. (Here, without running the system's `open` command.)
    final List<Project> opened = new ArrayList<>();
    final HyperlinkInfo link = new FlutterConsoleFilter.OpenExternalFileHyperlink(workspace) {
      @Override
      void open(@NotNull Project project) {
        opened.add(project);
      }
    };
    assertLinkEvent(FlutterConsoleFilter.OPEN_XCODE_ID, follow(link));
    assertEquals(List.of(getProject()), opened);
  }

  /** The link that the filter adds to {@code line}. */
  private @NotNull HyperlinkInfo linkFor(@NotNull String line) {
    final Filter.Result result = new FlutterConsoleFilter(getModule()).applyFilter(line, line.length());
    assertNotNull("The filter added no link to: " + line, result);
    final HyperlinkInfo link = result.getFirstHyperlinkInfo();
    assertNotNull("The filter added no link to: " + line, link);
    return link;
  }

  /** Follows {@code link}, as a click on it does, and returns the analytics events reported meanwhile. */
  private @NotNull List<AnalyticsData> follow(@NotNull HyperlinkInfo link) {
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, () -> link.navigate(getProject()));
    return events;
  }

  private void assertLinkEvent(@NotNull String id, @NotNull List<AnalyticsData> events) {
    final AnalyticsData event = assertOneElement(events);
    assertEquals(id, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals(FlutterConsoleFilter.PLACE, event.getData().get("place"));
    assertEquals(Set.of("id", "type", "place"), event.getData().keySet());
    assertSame(getProject(), event.getProject());
  }

  /**
   * Adds a content root on the local file system that holds an (empty) file at {@code relativePath}: the filter only links paths
   * that it finds there, under one of the module's content roots.
   */
  private @NotNull VirtualFile addContentRootWith(@NotNull String relativePath) throws IOException {
    final File dir = FileUtil.createTempDirectory("flutter_console_links", null);
    FileUtil.writeToFile(new File(dir, relativePath), "");
    final VirtualFile root = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(dir);
    assertNotNull(root);
    root.refresh(false, true);
    // The module is looked up now, not when the test's disposables run: that may be after the fixture is torn down.
    final Module module = getModule();
    PsiTestUtil.addContentRoot(module, root);
    Disposer.register(getTestRootDisposable(), () -> PsiTestUtil.removeContentEntry(module, root));
    return root;
  }
}
