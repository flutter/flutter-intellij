/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.analytics;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import com.jetbrains.lang.dart.ide.toolingDaemon.DartToolingDaemonService;
import io.flutter.module.FlutterProjectType;
import io.flutter.sdk.FlutterCreateAdditionalSettings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Checks the project wizard analytics event: its fields, and that a new project reports it only once it has opened and
 * events can be delivered.
 */
public class ProjectCreationDataTest extends BasePlatformTestCase {

  private static final FlutterCreateAdditionalSettings APP_SETTINGS = new FlutterCreateAdditionalSettings.Builder()
    .setType(FlutterProjectType.APP)
    .setDescription("A secret project")
    .setOrg("com.example.secret")
    .setKotlin(true)
    .setOffline(true)
    .setPlatformAndroid(true)
    .setPlatformIos(true)
    .setPlatformWeb(true)
    .build();

  public void testNewProjectReportsOnceItHasOpened() {
    final Project newProject = mockProject();

    assertEmpty(observe(() -> Analytics.reportProjectCreated(newProject, APP_SETTINGS)));

    final AnalyticsData event = assertOneElement(reportPendingWhen(newProject, CompletableFuture.completedFuture(null)));
    assertEquals(AnalyticsConstants.FLUTTER_CREATE, event.getId());
    assertSame(newProject, event.getProject());
    final Map<String, Object> data = event.getData();
    assertEquals(AnalyticsConstants.PROJECT_WIZARD_TYPE, data.get("type"));
    assertEquals(AnalyticsConstants.TEMPLATE_APP, data.get("template"));
    assertEquals("android,ios,web", data.get("platforms"));
    // Nothing else: in particular not the description or the organization.
    assertEquals(Set.of("id", "type", "template", "platforms"), data.keySet());

    // It's reported once.
    assertEmpty(reportPendingWhen(newProject, CompletableFuture.completedFuture(null)));
  }

  public void testWaitsUntilEventsCanBeDelivered() {
    final Project newProject = mockProject();
    Analytics.reportProjectCreated(newProject, APP_SETTINGS);
    final CompletableFuture<Void> ready = new CompletableFuture<>();
    final List<AnalyticsData> events = new ArrayList<>();

    com.jetbrains.lang.dart.analytics.Analytics.withReportObserver(events::add, () -> {
      Analytics.reportPendingProjectCreation(newProject, ready);
      assertEmpty(events);

      ready.complete(null);
    });

    assertEquals(AnalyticsConstants.FLUTTER_CREATE, assertOneElement(events).getId());
  }

  public void testReportsNothingIfEventsCanNeverBeDelivered() {
    final Project newProject = mockProject();
    Analytics.reportProjectCreated(newProject, APP_SETTINGS);

    assertEmpty(reportPendingWhen(newProject, CompletableFuture.failedFuture(new Exception("Timed out waiting for DTD"))));
    // There's no second attempt.
    assertEmpty(reportPendingWhen(newProject, CompletableFuture.completedFuture(null)));
  }

  public void testReportsNothingIfTheProjectIsClosedWhileWaiting() {
    final Project newProject = mockProject();
    Analytics.reportProjectCreated(newProject, APP_SETTINGS);
    final CompletableFuture<Void> ready = new CompletableFuture<>();

    final List<AnalyticsData> events = observe(() -> {
      Analytics.reportPendingProjectCreation(newProject, ready);
      when(newProject.isDisposed()).thenReturn(true);
      ready.complete(null);
    });

    assertEmpty(events);
  }

  public void testModuleInAnOpenProjectDoesNotWaitForAProjectOpen() {
    // The fixture's project is open. Its daemon connection is up, so there's nothing to wait for.
    final DartToolingDaemonService daemon = mock(DartToolingDaemonService.class);
    when(daemon.getWebSocketReady()).thenReturn(true);
    ServiceContainerUtil.registerOrReplaceServiceInstance(getProject(), DartToolingDaemonService.class, daemon, getTestRootDisposable());
    final FlutterCreateAdditionalSettings settings = new FlutterCreateAdditionalSettings.Builder().setType(FlutterProjectType.PACKAGE).build();

    final AnalyticsData event = assertOneElement(observe(() -> Analytics.reportProjectCreated(getProject(), settings)));

    assertSame(getProject(), event.getProject());
    assertEquals(AnalyticsConstants.TEMPLATE_PACKAGE, event.getData().get("template"));
    // A package takes no platforms.
    assertFalse(event.getData().containsKey("platforms"));
    // It's reported once.
    assertEmpty(reportPendingWhen(getProject(), CompletableFuture.completedFuture(null)));
  }

  public void testProjectNotCreatedByTheWizardReportsNothing() {
    final DartToolingDaemonService daemon = mock(DartToolingDaemonService.class);
    ServiceContainerUtil.registerOrReplaceServiceInstance(getProject(), DartToolingDaemonService.class, daemon, getTestRootDisposable());

    assertEmpty(observe(() -> Analytics.reportPendingProjectCreation(getProject())));
    // With nothing to report, there's nothing to wait for.
    verifyNoInteractions(daemon);
  }

  public void testAFailureToReadTheSettingsReportsNothing() {
    final Project newProject = mockProject();
    final FlutterCreateAdditionalSettings settings = mock(FlutterCreateAdditionalSettings.class);
    when(settings.getType()).thenThrow(new IllegalStateException());

    // The exception doesn't reach the wizard.
    Analytics.reportProjectCreated(newProject, settings);

    assertEmpty(reportPendingWhen(newProject, CompletableFuture.completedFuture(null)));
  }

  public void testTemplates() {
    assertEquals("app", Analytics.templateFor(FlutterProjectType.APP));
    assertEquals("plugin", Analytics.templateFor(FlutterProjectType.PLUGIN));
    assertEquals("package", Analytics.templateFor(FlutterProjectType.PACKAGE));
    assertEquals("module", Analytics.templateFor(FlutterProjectType.MODULE));
    assertEquals("skeleton", Analytics.templateFor(FlutterProjectType.SKELETON));
    assertEquals("plugin_ffi", Analytics.templateFor(FlutterProjectType.PLUGIN_FFI));
    assertEquals("empty", Analytics.templateFor(FlutterProjectType.EMPTY_PROJECT));
    assertEquals("other", Analytics.templateFor(FlutterProjectType.IMPORT));
    assertEquals("other", Analytics.templateFor(null));
  }

  public void testMissingTypeIsReportedAsOther() {
    final Project newProject = mockProject();
    Analytics.reportProjectCreated(newProject, new FlutterCreateAdditionalSettings.Builder().setType(null).build());

    final AnalyticsData event = assertOneElement(reportPendingWhen(newProject, CompletableFuture.completedFuture(null)));

    assertEquals(AnalyticsConstants.TEMPLATE_OTHER, event.getData().get("template"));
    assertFalse(event.getData().containsKey("platforms"));
  }

  /**
   * A stand-in for a project that isn't open (the fixture's project always is), or is closed mid-test. It keeps user data.
   */
  private static Project mockProject() {
    final Project project = mock(Project.class);
    final Map<Key<?>, Object> userData = new HashMap<>();
    doAnswer(invocation -> userData.put(invocation.getArgument(0), invocation.getArgument(1))).when(project).putUserData(any(), any());
    when(project.getUserData(any())).thenAnswer(invocation -> userData.get(invocation.<Key<?>>getArgument(0)));
    return project;
  }

  private static List<AnalyticsData> reportPendingWhen(Project project, CompletableFuture<?> ready) {
    return observe(() -> Analytics.reportPendingProjectCreation(project, ready));
  }

  private static List<AnalyticsData> observe(Runnable runnable) {
    final List<AnalyticsData> events = new ArrayList<>();
    com.jetbrains.lang.dart.analytics.Analytics.withReportObserver(events::add, runnable);
    return events;
  }
}
