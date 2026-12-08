/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.utils;

import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessListener;
import com.intellij.execution.process.ProcessOutputTypes;
import com.intellij.openapi.util.Key;
import com.intellij.util.io.BaseOutputReader;
import com.intellij.util.system.OS;
import io.flutter.testing.CodeInsightProjectFixture;
import io.flutter.testing.Testing;
import org.jetbrains.annotations.NotNull;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for {@link MostlySilentColoredProcessHandler}.
 */
public class MostlySilentColoredProcessHandlerTest {
  private static final long SIGINT_MASK = 1L << 1;

  @Rule
  public final CodeInsightProjectFixture fixture = Testing.makeCodeInsightModule();

  private static String getJavaExecutablePath() {
    final String binary = OS.CURRENT == OS.Windows ? "java.exe" : "java";
    return Path.of(System.getProperty("java.home"), "bin", binary).toString();
  }

  private static GeneralCommandLine javaVersionCommand() {
    return new GeneralCommandLine(getJavaExecutablePath(), "-version")
      .withCharset(StandardCharsets.UTF_8)
      .withRedirectErrorStream(true);
  }

  private static boolean isSigIntIgnored() {
    final Path statusPath = Path.of("/proc/self/status");
    if (!Files.isReadable(statusPath)) {
      return false;
    }
    try {
      for (String line : Files.readAllLines(statusPath, StandardCharsets.UTF_8)) {
        if (line.startsWith("SigIgn:")) {
          final long mask = Long.parseUnsignedLong(line.substring("SigIgn:".length()).trim(), 16);
          return (mask & SIGINT_MASK) != 0;
        }
      }
    }
    catch (IOException | NumberFormatException ignored) {
      return false;
    }
    return false;
  }

  private static void cleanupProcess(@NotNull MostlySilentColoredProcessHandler handler) {
    final AtomicBoolean interrupted = new AtomicBoolean(Thread.interrupted());
    try {
      if (!handler.isStartNotified()) {
        destroyProcessTreeForcibly(handler.getProcess(), interrupted);
        // Register termination callbacks so ProcessWaitFor finishes immediately instead of leaking a thread.
        handler.startNotify();
        waitForQuietly(handler, 5_000, interrupted);
        return;
      }
      if (!handler.isProcessTerminated()) {
        final boolean terminatedSoftly = !handler.isProcessTerminating() && destroySoftlyAndWait(handler, interrupted);
        if (!terminatedSoftly) {
          destroyProcessTreeForcibly(handler.getProcess(), interrupted);
          waitForQuietly(handler, 5_000, interrupted);
        }
      }
    }
    finally {
      if (interrupted.get()) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static boolean destroySoftlyAndWait(
    @NotNull MostlySilentColoredProcessHandler handler,
    @NotNull AtomicBoolean interrupted
  ) {
    handler.destroyProcess();
    return waitForQuietly(handler, 5_000, interrupted);
  }

  private static boolean waitForQuietly(
    @NotNull MostlySilentColoredProcessHandler handler,
    long timeoutMs,
    @NotNull AtomicBoolean interrupted
  ) {
    try {
      final boolean finished = handler.waitFor(timeoutMs);
      if (Thread.interrupted()) {
        interrupted.set(true);
      }
      return finished;
    }
    catch (RuntimeException e) {
      if (e.getCause() instanceof InterruptedException) {
        interrupted.set(true);
        return false;
      }
      throw e;
    }
  }

  private static void destroyProcessTreeForcibly(
    @NotNull Process process,
    @NotNull AtomicBoolean interrupted
  ) {
    final List<ProcessHandle> descendants = process.descendants().toList();
    if (process.isAlive()) {
      process.destroyForcibly();
    }
    descendants.forEach(ProcessHandle::destroyForcibly);
    process.descendants().forEach(ProcessHandle::destroyForcibly);
    try {
      process.waitFor(5, TimeUnit.SECONDS);
    }
    catch (InterruptedException e) {
      interrupted.set(true);
    }
  }

  @Test
  public void enablesSoftKillAndMostlySilentReaderOptions() throws Exception {
    final MostlySilentColoredProcessHandler handler =
      new MostlySilentColoredProcessHandler(javaVersionCommand());
    try {
      assertEquals(
        "Graceful soft-kill should be enabled only on non-Windows platforms",
        OS.CURRENT != OS.Windows,
        handler.shouldKillProcessSoftly()
      );
      assertEquals(BaseOutputReader.Options.forMostlySilentProcess(), handler.readerOptions());
      handler.startNotify();
      assertTrue("Process should finish within timeout", handler.waitFor(10_000));
    }
    finally {
      cleanupProcess(handler);
    }
  }

  @Test
  public void disablesSoftKillOnlyOnWindows() throws Exception {
    for (OS os : OS.values()) {
      final MostlySilentColoredProcessHandler handler =
        new MostlySilentColoredProcessHandler(javaVersionCommand(), null, os);
      try {
        assertEquals(
          "Unexpected shouldKillProcessSoftly() for " + os,
          os != OS.Windows,
          handler.shouldKillProcessSoftly()
        );
        handler.startNotify();
        assertTrue("Process should finish within timeout for " + os, handler.waitFor(10_000));
      }
      finally {
        cleanupProcess(handler);
      }
    }
  }

  @Test
  public void deliversProcessOutputToCallback() throws Exception {
    final List<String> chunks = new CopyOnWriteArrayList<>();
    final MostlySilentColoredProcessHandler handler =
      new MostlySilentColoredProcessHandler(javaVersionCommand(), chunks::add);
    try {
      handler.startNotify();
      assertTrue("Process should finish within timeout", handler.waitFor(10_000));
      final String raw = String.join("", chunks);
      // BaseOSProcessHandler.startNotify() synchronously emits the command line as a SYSTEM chunk,
      // which itself contains "-version"; strip it so the assertion verifies actual subprocess output.
      final String commandLineForLog = handler.getCommandLineForLog();
      assertNotNull("Expected non-null command line for log", commandLineForLog);
      final String banner = commandLineForLog + "\n";
      assertTrue("Expected command-line banner prefix in callback output, got: " + raw, raw.startsWith(banner));
      final String processOutput = raw.substring(banner.length()).toLowerCase(Locale.ROOT);
      assertFalse("Expected non-empty subprocess output beyond command-line banner", processOutput.isBlank());
      assertTrue(
        "Expected java -version output beyond command-line banner, got: " + processOutput,
        processOutput.contains("version")
      );
    }
    finally {
      cleanupProcess(handler);
    }
  }

  @Test
  public void destroyProcessTerminatesRunningSubprocess() throws Exception {
    if (OS.CURRENT == OS.Windows) {
      assertWindowsDestroyTerminatesSubprocess();
    }
    else {
      assertUnixDestroySendsSigInt();
    }
  }

  private static void assertWindowsDestroyTerminatesSubprocess() throws Exception {
    final GeneralCommandLine cmd = new GeneralCommandLine("ping", "-n", "30", "127.0.0.1")
      .withCharset(StandardCharsets.UTF_8);
    final CountDownLatch startedLatch = new CountDownLatch(1);
    final MostlySilentColoredProcessHandler handler = new MostlySilentColoredProcessHandler(cmd);
    try {
      handler.addProcessListener(new ProcessListener() {
        @Override
        public void onTextAvailable(@NotNull ProcessEvent event, @NotNull Key outputType) {
          if (outputType == ProcessOutputTypes.STDOUT) {
            startedLatch.countDown();
          }
        }
      });
      handler.startNotify();
      assertTrue("Subprocess did not emit stdout within timeout", startedLatch.await(10, TimeUnit.SECONDS));
      assertTrue("Subprocess should still be alive before destroy", handler.getProcess().isAlive());
      handler.destroyProcess();
      assertTrue("Destroyed process should terminate within timeout", handler.waitFor(10_000));
      assertTrue(handler.isProcessTerminated());
    }
    finally {
      cleanupProcess(handler);
    }
  }

  private static void assertUnixDestroySendsSigInt() throws Exception {
    Assume.assumeFalse("Skipping SIGINT trap test because SIGINT is inherited as SIG_IGN", isSigIntIgnored());
    // Background commands in non-interactive POSIX sh ignore SIGINT, so sleep 30 won't abort wait early.
    final String script =
      "trap 'trap \"\" INT; kill \"$child\" 2>/dev/null; wait \"$child\" 2>/dev/null; " +
      "printf \"CAUGHT_SIGINT\\n\"; exit 42' INT; " +
      "sleep 30 >/dev/null 2>&1 & child=$!; " +
      "printf \"READY\\n\"; " +
      "wait \"$child\"";
    final GeneralCommandLine cmd = new GeneralCommandLine("/bin/sh", "-c", script)
      .withCharset(StandardCharsets.UTF_8);
    final CountDownLatch readyLatch = new CountDownLatch(1);
    final StringBuffer stdout = new StringBuffer();
    final MostlySilentColoredProcessHandler handler = new MostlySilentColoredProcessHandler(cmd);
    try {
      handler.addProcessListener(new ProcessListener() {
        @Override
        public void onTextAvailable(@NotNull ProcessEvent event, @NotNull Key outputType) {
          if (outputType == ProcessOutputTypes.STDOUT) {
            stdout.append(event.getText());
            if (stdout.toString().contains("READY")) {
              readyLatch.countDown();
            }
          }
        }
      });
      handler.startNotify();
      assertTrue("Subprocess did not become ready within timeout", readyLatch.await(10, TimeUnit.SECONDS));
      handler.destroyProcess();
      assertTrue("Destroyed process should terminate within timeout", handler.waitFor(10_000));
      assertTrue(handler.isProcessTerminated());
      assertTrue("Expected subprocess to trap SIGINT on stdout, got: " + stdout, stdout.toString().contains("CAUGHT_SIGINT"));
      assertEquals(Integer.valueOf(42), handler.getExitCode());
    }
    finally {
      cleanupProcess(handler);
    }
  }
}
