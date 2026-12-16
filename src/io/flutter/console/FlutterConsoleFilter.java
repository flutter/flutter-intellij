/*
 * Copyright 2016 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.console;

import com.google.common.annotations.VisibleForTesting;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.filters.Filter;
import com.intellij.execution.filters.HyperlinkInfo;
import com.intellij.execution.filters.OpenFileHyperlinkInfo;
import com.intellij.execution.process.ColoredProcessHandler;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.openapi.editor.markup.EffectType;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.ui.UIUtil;
import io.flutter.FlutterMessages;
import io.flutter.FlutterUtils;
import io.flutter.analytics.Analytics;
import io.flutter.sdk.FlutterSdk;
import io.flutter.utils.OpenApiUtils;
import io.flutter.utils.ProcessAdapter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.Font;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The FlutterConsoleFilter handles link detection in consoles for:
 * <p>
 * - linking an action to the term 'flutter doctor'
 * - linking the text "Launching lib/main.dart" or "open ios/Runner.xcworkspace"
 * - some embedded paths, like "MyApp.xzzzz (lib/main.dart:6)"
 * <p>
 * Following one of these links reports an action event with {@link #PLACE} as its place and an id for the kind of link: never the
 * path, or the line of output.
 */
public class FlutterConsoleFilter implements Filter {
  /** The analytics place of the links this filter adds. */
  static final String PLACE = "FlutterConsole"; //NON-NLS

  /** The analytics id of the "flutter doctor" link: the id of the registered Flutter Doctor action, which does the same. */
  static final String DOCTOR_ID = "flutter.doctor"; //NON-NLS

  /** The analytics id of a link to a file of the project, which opens in the editor. */
  static final String OPEN_FILE_ID = "flutter.console.openFile"; //NON-NLS

  /** The analytics id of a link to an Xcode project or workspace: the id of the registered Open in Xcode action. */
  static final String OPEN_XCODE_ID = "flutter.xcode.open"; //NON-NLS

  /** A link to a file of the project. It opens in the editor, as with the platform's link, and reports that it was followed. */
  private static final class OpenProjectFileHyperlink extends OpenFileHyperlinkInfo {
    OpenProjectFileHyperlink(@NotNull Project project, @NotNull VirtualFile file, int line) {
      super(project, file, line, 0);
    }

    @Override
    public void navigate(@NotNull Project project) {
      Analytics.reportClick(project, OPEN_FILE_ID, PLACE);
      super.navigate(project);
    }
  }

  /** A link to an Xcode project or workspace. It opens outside the IDE, and reports that it was followed. */
  @VisibleForTesting
  static class OpenExternalFileHyperlink implements HyperlinkInfo {
    private final @NotNull String myPath;

    OpenExternalFileHyperlink(@NotNull VirtualFile file) {
      myPath = file.getPath();
    }

    @Override
    public void navigate(@NotNull Project project) {
      Analytics.reportClick(project, OPEN_XCODE_ID, PLACE);
      open(project);
    }

    /** Opens the file with the system's {@code open} command. */
    @VisibleForTesting
    void open(@NotNull Project project) {
      try {
        final GeneralCommandLine cmd = new GeneralCommandLine().withExePath("open").withParameters(myPath);
        final ColoredProcessHandler handler = new ColoredProcessHandler(cmd);
        handler.addProcessListener(new ProcessAdapter() {
          @Override
          public void processTerminated(@NotNull final ProcessEvent event) {
            if (event.getExitCode() != 0) {
              FlutterMessages.showError("Error Opening ", myPath, project);
            }
          }
        });
        handler.startNotify();
      }
      catch (ExecutionException e) {
        FlutterMessages.showError(
          "Error Opening External File",
          "Exception: " + e.getMessage(),
          project);
      }
    }
  }

  private final @NotNull Module module;

  public FlutterConsoleFilter(@NotNull Module module) {
    this.module = module;
  }

  @VisibleForTesting
  @Nullable
  public VirtualFile fileAtPath(@NotNull String pathPart) {
    // "lib/main.dart:6"
    pathPart = pathPart.split(":")[0];

    // We require the pathPart reference to be a file reference, otherwise we'd match things like
    // "Build: Running build completed, took 191ms".
    if (pathPart == null || pathPart.indexOf('.') == -1) {
      return null;
    }

    final VirtualFile[] roots = OpenApiUtils.getContentRoots(module);
    for (VirtualFile root : roots) {
      if (root == null) continue;
      final String baseDirPath = root.getPath();
      final String path = baseDirPath + "/" + pathPart;
      VirtualFile file = findFile(path);
      if (file == null) {
        // check example dir too
        // TODO(pq): remove when `example` is a content root: https://github.com/flutter/flutter-intellij/issues/2519
        final String exampleDirRelativePath = baseDirPath + "/example/" + pathPart;
        file = findFile(exampleDirRelativePath);
      }
      if (file != null) {
        return file;
      }
    }

    return null;
  }

  private static @Nullable VirtualFile findFile(final @NotNull String path) {
    final VirtualFile file = LocalFileSystem.getInstance().findFileByPath(path);
    return file != null && file.exists() ? file : null;
  }

  @Override
  @Nullable
  public Result applyFilter(final @NotNull String line, final int entireLength) {
    if (line.startsWith("Run \"flutter doctor\" for information about installing additional components.")) {
      return getFlutterDoctorResult(line, entireLength - line.length());
    }

    if (line.startsWith("Lost connection to device")) {
      TextAttributes attr = new TextAttributes(UIUtil.getErrorForeground(), null, null, EffectType.BOXED, Font.PLAIN);
      return new Result(entireLength - line.length(), entireLength, null, attr);
    }
    int lineNumber = 0;
    String pathPart = line.trim();
    VirtualFile file = null;
    int lineStart = -1;
    int highlightLength = 0;

    // Check for, e.g.,
    //   * "Launching lib/main.dart"
    //   * "open ios/Runner.xcworkspace"
    if (pathPart.startsWith("Launching ") || pathPart.startsWith("open ")) {
      final String[] parts = pathPart.split(" ");
      if (parts.length > 1) {
        pathPart = parts[1];
        if (pathPart != null) {
          file = fileAtPath(pathPart);
          if (file != null) {
            lineStart = entireLength - line.length() + line.indexOf(pathPart);
            highlightLength = pathPart.length();
          }
        }
      }
    }

    // Check for embedded paths, e.g.,
    //    * "  • MyApp.xzzzz (lib/main.dart:6)"
    //    * "  • _MyHomePageState._incrementCounter (lib/main.dart:49)"
    final String[] parts = pathPart.split(" ");
    for (String part : parts) {
      // "(lib/main.dart:49)"
      if (part != null && part.startsWith("(") && part.endsWith(")")) {
        part = part.substring(1, part.length() - 1);
        final String[] split = part.split(":");
        if (split.length == 2) {
          try {
            // Reconcile line number indexing.
            //noinspection DataFlowIssue
            lineNumber = Math.max(0, Integer.parseInt(split[1]) - 1);
          }
          catch (NumberFormatException e) {
            // Ignored.
          }
          pathPart = part;
          lineStart = entireLength - line.length() + line.indexOf(pathPart);
          highlightLength = pathPart.length();
          break;
        }
        else if (split.length == 4 && Objects.equals(split[0], "file")) {
          // part = file:///Users/user/AndroidStudioProjects/flutter_app/test/widget_test.dart:23:18
          try {
            // Reconcile line number indexing.
            //noinspection DataFlowIssue
            lineNumber = Math.max(0, Integer.parseInt(split[2]) - 1);
          }
          catch (NumberFormatException e) {
            // Ignored.
          }
          pathPart = findRelativePath(split[1]);
          if (pathPart == null) {
            return null;
          }
          lineStart = entireLength - line.length() + line.indexOf(part);
          highlightLength = part.length();
          break;
        }
      }
    }

    if (lineStart < 0) {
      // lib/registerC.dart:104:73: Error: Expected ';' after this.
      final String filePathAndLineNumberExpr = "(^.*?):(\\d+?):\\d+?:\\s*?Error";
      final Pattern pattern = Pattern.compile(filePathAndLineNumberExpr);
      final Matcher matcher = pattern.matcher(line);
      final boolean found = matcher.find();
      if (found) {
        final String filePathExpr = "((?:[^/]*/)*)(.*)";
        final Pattern pathPattern = Pattern.compile(filePathExpr);
        //noinspection DataFlowIssue
        final Matcher pathMatcher = pathPattern.matcher(matcher.group(1));
        if (pathMatcher.find()) {
          final String path = pathMatcher.group(1) + pathMatcher.group(2);
          file = fileAtPath(path);
          if (file == null) {
            return null;
          }
          //noinspection DataFlowIssue
          lineNumber = Integer.parseInt(matcher.group(2));
          lineStart = entireLength - line.length();
          highlightLength = path.length();
        }
        else {
          return null;
        }
      }
      else {
        return null;
      }
    }

    if (file == null) {
      file = fileAtPath(pathPart);
    }

    if (file != null) {
      // "open ios/Runner.xcworkspace"
      final boolean openAsExternalFile = FlutterUtils.isXcodeFileName(pathPart);

      final HyperlinkInfo hyperlinkInfo =
        openAsExternalFile ? new OpenExternalFileHyperlink(file) : new OpenProjectFileHyperlink(module.getProject(), file, lineNumber);
      return new Result(lineStart, lineStart + highlightLength, hyperlinkInfo);
    }

    return null;
  }

  private @Nullable String findRelativePath(@Nullable String threeSlashFileName) {
    if (threeSlashFileName == null) return null;
    final VirtualFile[] roots = OpenApiUtils.getContentRoots(module);
    for (VirtualFile root : roots) {
      if (root == null) continue;
      final String path = root.getPath();
      int index = threeSlashFileName.indexOf(path);
      if (index > 0) {
        index += path.length();
        return threeSlashFileName.substring(index + 1);
      }
    }
    return null;
  }

  private static @NotNull Result getFlutterDoctorResult(final @NotNull String line, final int lineStart) {
    final int commandStart = line.indexOf('"') + 1;
    final int startOffset = lineStart + commandStart;
    final int commandLength = "flutter doctor".length();
    return new Result(startOffset, startOffset + commandLength, new FlutterDoctorHyperlinkInfo());
  }

  private static class FlutterDoctorHyperlinkInfo implements HyperlinkInfo {
    @Override
    public void navigate(final @NotNull Project project) {
      Analytics.reportClick(project, DOCTOR_ID, PLACE);
      final FlutterSdk sdk = FlutterSdk.getFlutterSdk(project);
      if (sdk == null) {
        Messages.showErrorDialog(project, "Flutter SDK not found", "Error");
        return;
      }
      if (sdk.flutterDoctor().startInConsole(project) == null) {
        Messages.showErrorDialog(project, "Failed to start 'flutter doctor'", "Error");
      }
    }
  }
}
