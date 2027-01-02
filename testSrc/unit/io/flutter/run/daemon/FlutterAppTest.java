/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.run.daemon;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.history.LocalHistory;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import io.flutter.run.FlutterDevice;
import io.flutter.run.common.RunMode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

public class FlutterAppTest {
  private Disposable parent;
  private ProcessHandler process;
  private DaemonApi daemonApi;
  private List<String> daemonCommands;
  private FlutterApp app;

  @Before
  public void setUp() {
    parent = Disposer.newDisposable();
    process = mock(ProcessHandler.class);
    daemonCommands = new ArrayList<>();
    daemonApi = new DaemonApi(daemonCommands::add);
    app = new FlutterApp(mock(Project.class), RunMode.RUN, mock(FlutterDevice.class), process,
                         mock(ExecutionEnvironment.class), daemonApi, mock(GeneralCommandLine.class));
    Disposer.register(parent, app);
  }

  @After
  public void tearDown() {
    Disposer.dispose(parent);
  }

  @Test
  public void disposingAppDestroysProcessAndKeepsParent() {
    Disposer.dispose(app);

    verify(process).destroyProcess();
    assertFalse(Disposer.isDisposed(parent));
  }

  @Test
  public void disposingParentDisposesApp() {
    Disposer.dispose(parent);

    assertTrue(Disposer.isDisposed(app));
    verify(process).destroyProcess();
  }

  @Test
  public void failedHotReloadRestoresPreviousState() {
    app.setAppId("app-id");
    app.changeState(FlutterApp.State.STARTED);

    final CompletableFuture<DaemonApi.RestartResult> future = performHotReload();
    assertEquals(FlutterApp.State.RELOADING, app.getState());

    respondToLastCommand("\"error\":\"daemon error\"");
    assertFutureFails(future);

    assertEquals(FlutterApp.State.STARTED, app.getState());
  }

  @Test
  public void failedHotReloadAfterEarlyTransitionRestoresOriginalState() {
    app.setAppId("app-id");
    app.changeState(FlutterApp.State.STARTED);

    // Simulates the reload-on-save path, which transitions to RELOADING before
    // performHotReload() runs.
    final FlutterApp.State previous = app.transitionStartingHotReload();
    assertEquals(FlutterApp.State.STARTED, previous);

    final CompletableFuture<DaemonApi.RestartResult> future = performHotReload();
    respondToLastCommand("\"error\":\"daemon error\"");
    assertFutureFails(future);

    assertEquals(FlutterApp.State.STARTED, app.getState());
  }

  @Test
  public void successfulHotReloadEndsInStartedState() {
    app.setAppId("app-id");
    app.changeState(FlutterApp.State.STARTED);

    final CompletableFuture<DaemonApi.RestartResult> future = performHotReload();
    respondToLastCommand("\"result\":{\"code\":0,\"message\":\"Reloaded\"}");

    future.join();
    assertEquals(FlutterApp.State.STARTED, app.getState());
  }

  @Test
  public void failedHotRestartRestoresPreviousState() {
    app.setAppId("app-id");
    app.changeState(FlutterApp.State.STARTED);

    final CompletableFuture<DaemonApi.RestartResult> future;
    try (MockedStatic<LocalHistory> localHistory = mockStatic(LocalHistory.class)) {
      localHistory.when(LocalHistory::getInstance).thenReturn(mock(LocalHistory.class));
      future = app.performRestartApp("test");
    }
    assertEquals(FlutterApp.State.RESTARTING, app.getState());

    respondToLastCommand("\"error\":\"daemon error\"");
    assertFutureFails(future);

    assertEquals(FlutterApp.State.STARTED, app.getState());
  }

  @Test
  public void cancelHotReloadStateRestoresPreviousState() {
    app.changeState(FlutterApp.State.STARTED);
    final FlutterApp.State previous = app.transitionStartingHotReload();
    assertEquals(FlutterApp.State.RELOADING, app.getState());

    app.cancelHotReloadState(previous);

    assertEquals(FlutterApp.State.STARTED, app.getState());
  }

  private CompletableFuture<DaemonApi.RestartResult> performHotReload() {
    try (MockedStatic<LocalHistory> localHistory = mockStatic(LocalHistory.class)) {
      localHistory.when(LocalHistory::getInstance).thenReturn(mock(LocalHistory.class));
      return app.performHotReload(true, "test");
    }
  }

  /**
   * Completes the most recently sent daemon command. {@code fields} is either
   * {@code "result":{...}} for success or {@code "error":"..."} for failure.
   */
  private void respondToLastCommand(String fields) {
    assertFalse(daemonCommands.isEmpty());
    final JsonObject sent = JsonParser.parseString(daemonCommands.get(daemonCommands.size() - 1)).getAsJsonObject();
    final int id = sent.get("id").getAsInt();
    daemonApi.dispatch(JsonParser.parseString("{\"id\":" + id + "," + fields + "}").getAsJsonObject(), null);
  }

  private static void assertFutureFails(CompletableFuture<?> future) {
    try {
      future.join();
      fail("expected the future to complete exceptionally");
    }
    catch (CompletionException expected) {
      // expected
    }
  }
}
