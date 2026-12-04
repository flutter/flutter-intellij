/*
 * Copyright 2024 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.dart;

import com.intellij.openapi.project.Project;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.jetbrains.lang.dart.ide.toolingDaemon.DartToolingDaemonService;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.concurrent.*;

public class DtdUtils {
  // Visible for testing
  static final Map<Project, CompletableFuture<DartToolingDaemonService>> WAITERS = new ConcurrentHashMap<>();

  public @NotNull CompletableFuture<DartToolingDaemonService> readyDtdService(@NotNull Project project) {
    final DartToolingDaemonService dtdService = DartToolingDaemonService.getInstance(project);
    if (dtdService.getWebSocketReady()) {
      return CompletableFuture.completedFuture(dtdService);
    }

    final CompletableFuture<DartToolingDaemonService> waiter = WAITERS.computeIfAbsent(project, p -> {
      CompletableFuture<DartToolingDaemonService> readyService = new CompletableFuture<>();

      final ScheduledExecutorService scheduler = AppExecutorUtil.getAppScheduledExecutorService();

      final ScheduledFuture<?> poll = scheduler.scheduleWithFixedDelay(() -> {
        if (readyService.isDone()) return;
        if (project.isDisposed()) {
          // Stop polling and drop the project from WAITERS now, rather than hold on to it until the timeout.
          readyService.completeExceptionally(new Exception("Project was disposed while waiting for DTD websocket to start"));
          return;
        }
        if (dtdService.getWebSocketReady()) {
          readyService.complete(dtdService);
        }
      }, 0, 500, TimeUnit.MILLISECONDS);

      final ScheduledFuture<?> timeout = scheduler.schedule(() -> {
        readyService.completeExceptionally(new Exception("Timed out waiting for DTD websocket to start"));
      }, 20, TimeUnit.SECONDS);

      readyService.whenComplete((s, t) -> {
        poll.cancel(false);
        timeout.cancel(false);
        // Remove from waiters when done. This has no effect if the first poll (which has no delay) completed
        // readyService before this callback was registered: the callback then runs right here, inside
        // computeIfAbsent, before the entry exists. The check after computeIfAbsent covers that case.
        WAITERS.remove(project);
      });

      return readyService;
    });

    // See the comment in whenComplete above: a waiter that completed inside computeIfAbsent is still in the map.
    if (waiter.isDone()) {
      WAITERS.remove(project, waiter);
    }
    return waiter;
  }
}
