/*
 * Copyright 2017 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.run;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableMap;
import com.intellij.concurrency.JobScheduler;
import com.intellij.ide.actions.SaveAllAction;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationGroup;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.AnActionResult;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.ex.AnActionListener;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileDocumentManagerListener;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.Balloon;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiErrorElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.messages.MessageBusConnection;
import com.intellij.util.ui.UIUtil;
import com.jetbrains.lang.dart.ide.errorTreeView.DartProblemsView;
import com.jetbrains.lang.dart.psi.DartFile;
import icons.FlutterIcons;
import io.flutter.FlutterConstants;
import io.flutter.FlutterUtils;
import io.flutter.actions.FlutterAppAction;
import io.flutter.actions.ProjectActions;
import io.flutter.actions.ReloadFlutterApp;
import io.flutter.analytics.Analytics;
import io.flutter.analytics.AnalyticsConstants;
import io.flutter.logging.PluginLogger;
import io.flutter.run.common.RunMode;
import io.flutter.run.daemon.FlutterApp;
import io.flutter.settings.FlutterSettings;
import io.flutter.utils.FlutterModuleUtils;
import io.flutter.utils.OpenApiUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Handle the mechanics of performing a hot reload on file save.
 */
public class FlutterReloadManager implements Disposable {
  private static final @NotNull Logger LOG = PluginLogger.createLogger(FlutterReloadManager.class);

  /** The analytics place and id of a click on the "View Issues" action of the "Reload not performed" notification. */
  static final String ANALYSIS_NOTIFICATION_PLACE = "FlutterReloadAnalysisNotification"; //NON-NLS
  static final String VIEW_ISSUES_ID = "flutter.analysis.viewIssues"; //NON-NLS

  private static final Map<String, NotificationGroup> toolWindowNotificationGroups = new HashMap<>();

  private static final Map<String, String> toolWindowIdsToNotificationGroupIds = ImmutableMap.of(
    ToolWindowId.DEBUG, "flutter-debug",
    ToolWindowId.RUN, "flutter-run",
    DartProblemsView.TOOLWINDOW_ID, "flutter-analysis"
  );

  private static @Nullable NotificationGroup getNotificationGroup(@NotNull String toolWindowId) {
    if (!toolWindowNotificationGroups.containsKey(toolWindowId)) {
      final String notificationGroupId = toolWindowIdsToNotificationGroupIds.get(toolWindowId);
      if (notificationGroupId == null) {
        LOG.error("Notification group ID could not be found for toolWindowId: " + toolWindowId);
        return null;
      }

      NotificationGroupManager manager = NotificationGroupManager.getInstance();
      if (manager == null) {
        return null;
      }
      NotificationGroup group = manager.getNotificationGroup(notificationGroupId);
      toolWindowNotificationGroups.put(toolWindowId, group);
    }
    return toolWindowNotificationGroups.get(toolWindowId);
  }

  private final @NotNull Project myProject;

  private Notification lastNotification;

  /** Minimum gap between two reported {@code skipped_syntax_error_any_editor} events: idle autosave can repeat it. */
  private static final long SYNTAX_SKIP_REPORT_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(1);

  private final AtomicLong lastSyntaxSkipReportNanos = new AtomicLong(System.nanoTime() - SYNTAX_SKIP_REPORT_INTERVAL_NANOS);

  /**
   * Whether an explicit Save All is running, and whether its own path reported a {@code reload_on_save} event. Lets the
   * document-save path that the same Save All queues avoid reporting the save a second time. EDT only.
   */
  private boolean saveActionInProgress;
  private boolean saveActionReported;

  /**
   * Initialize the reload manager for the given project.
   */
  public static void init(@NotNull Project project) {
    // Call getInstance() will init FlutterReloadManager for the given project.
    getInstance(project);
  }

  @Nullable
  public static FlutterReloadManager getInstance(@NotNull Project project) {
    return project.getService(FlutterReloadManager.class);
  }

  private FlutterReloadManager(@NotNull Project project) {
    this.myProject = project;

    final MessageBusConnection connection =
      ApplicationManager.getApplication().getMessageBus().connect(this);
    connection.subscribe(AnActionListener.TOPIC, new AnActionListener() {
      private @Nullable Project eventProject;
      private @Nullable Editor eventEditor;

      public void beforeActionPerformed(@NotNull AnAction action, @NotNull AnActionEvent event) {
        // In case of hot-reload breakages, see: https://github.com/flutter/flutter-intellij/issues/6996
        if (!(action instanceof SaveAllAction)) {
          return;
        }

        saveActionInProgress = true;
        saveActionReported = false;

        // Save the current project value here. If we access later (in afterActionPerformed), we can get
        // exceptions if another event occurs before afterActionPerformed is called.
        try {
          eventProject = event.getProject();
          eventEditor = CommonDataKeys.EDITOR.getData(event.getDataContext());
        }
        catch (Throwable t) {
          // A catch-all, so any exceptions don't bubble through to the users.
          FlutterUtils.warn(LOG, "Exception from FlutterReloadManager", t, true);
        }
      }

      public void afterActionPerformed(@NotNull AnAction action, @NotNull AnActionEvent event, @NotNull AnActionResult result) {
        // In case of hot-reload breakages, see: https://github.com/flutter/flutter-intellij/issues/6996
        if (!(action instanceof SaveAllAction)) {
          return;
        }

        // The save itself, and so beforeAllDocumentsSaving, has already happened.
        saveActionInProgress = false;

        try {
          // Only handle a save all action for the current project. Checked inside the try so the finally below always
          // clears the saved references, even for another project's save.
          if (myProject == eventProject) {
            handleSaveAllNotification(eventEditor, AnalyticsConstants.TRIGGER_SAVE_ACTION, false);
          }
        }
        catch (Throwable t) {
          FlutterUtils.warn(LOG, "Exception from hot reload on save", t, true);
        }
        finally {
          // Context: "Released EditorImpl held by lambda in FlutterReloadManager" (https://github.com/flutter/flutter-intellij/issues/7507)
          eventProject = null;
          eventEditor = null;
        }
      }
    });
    connection.subscribe(FileDocumentManagerListener.TOPIC, new FileDocumentManagerListener() {
      @Override
      public void beforeAllDocumentsSaving() {
        final boolean fromSaveAction = saveActionInProgress;
        if (!FlutterSettings.getInstance().isReloadOnSave()) return;
        if (myProject.isDisposed()) return;
        if (!FlutterModuleUtils.hasFlutterModule(myProject)) return;
        // The "Save files if the IDE is idle ..." option runs whether there are any changes or not.
        boolean isModified = false;
        final FileEditorManager fileEditorManager = FileEditorManager.getInstance(myProject);
        if (fileEditorManager != null) {
          for (FileEditor fileEditor : fileEditorManager.getAllEditors()) {
            if (fileEditor != null && fileEditor.isModified()) {
              isModified = true;
              break;
            }
          }
          if (!isModified) return;
        }

        OpenApiUtils.safeInvokeLater(() -> {
          // Find a Dart editor to trigger the reload, and note whether an open editor has a syntax error.
          final boolean[] syntaxError = {false};
          final Editor anEditor = OpenApiUtils.safeRunReadAction(() -> {
            Editor someEditor = null;
            final EditorFactory editorFactory = EditorFactory.getInstance();
            if (editorFactory != null) {
              for (Editor editor : editorFactory.getAllEditors()) {
                if (editor == null || editor.isDisposed() || editor.getProject() != myProject) {
                  continue;
                }
                final PsiFile psiFile = PsiDocumentManager.getInstance(myProject).getPsiFile(editor.getDocument());
                if (psiFile instanceof DartFile && someEditor == null) {
                  someEditor = editor;
                }
                if (null != PsiTreeUtil.findChildOfType(psiFile, PsiErrorElement.class, false)) {
                  // The Dart plugin may create empty files that it then claims have a syntax error. Ignore them.
                  if (editor.getDocument().getTextLength() != 0) {
                    // If there are analysis errors we skip the reload silently, without showing a notification.
                    syntaxError[0] = true;
                    return someEditor;
                  }
                }
              }
            }
            return someEditor;
          });
          if (syntaxError[0] && fromSaveAction && saveActionReported) {
            // The Save All path already reported this save (for example, as a syntax error in the current file). With a
            // syntax error this path only reports a skip, so returning here changes nothing else.
            return;
          }
          handleSaveAllNotification(anEditor, AnalyticsConstants.TRIGGER_DOCUMENT_SAVE, syntaxError[0]);
        }, ModalityState.any());
      }
    });
  }

  /**
   * Reloads the app after a save, if reload-on-save applies. Each attempt that gets past the guards up to and including
   * the "already reloading" check reports one {@code reload_on_save} event (the syntax-error-in-any-editor skip at most
   * once a minute).
   */
  private void handleSaveAllNotification(@Nullable Editor editor, @NotNull String trigger, boolean syntaxErrorInAnyEditor) {
    if (!FlutterSettings.getInstance().isReloadOnSave() || editor == null) {
      return;
    }

    @NotNull String configPath = PathManager.getConfigDir().toString();
    if (SystemInfo.isWindows) {
      configPath = configPath.replace('\\', '/');
    }
    @Nullable VirtualFile file = FileDocumentManager.getInstance().getFile(editor.getDocument());
    if (file == null) {
      return;
    }
    if (file.getPath().startsWith(configPath)) {
      return; // Ignore changes to scratch files.
    }
    if (System.currentTimeMillis() - file.getTimeStamp() > 500) {
      // If the file was saved in the last half-second, assume it should trigger hot reload
      // because it was probably just saved before this notification was generated.
      // Files saved a long time ago should not trigger hot reload.
      return;
    }

    final AnAction reloadAction = ProjectActions.getAction(myProject, ReloadFlutterApp.ID);
    final FlutterApp app = getApp(reloadAction);
    if (app == null) {
      return;
    }

    if (!app.getLaunchMode().supportsReload() || !app.appSupportsHotReload()) {
      return;
    }

    if (!app.isStarted() || app.isReloading()) {
      return;
    }

    if (syntaxErrorInAnyEditor) {
      // Skip silently, as before; the editor already shows the error.
      reportSyntaxErrorSkip(trigger);
      return;
    }

    if (AnalyticsConstants.TRIGGER_SAVE_ACTION.equals(trigger)) {
      saveActionReported = true; // Every path from here reports one event.
    }

    // Transition the app to an about-to-reload state.
    final FlutterApp.State previousAppState = app.transitionStartingHotReload();

    JobScheduler.getScheduler().schedule(() -> {
      clearLastNotification();

      if (!app.isConnected()) {
        app.cancelHotReloadState(previousAppState);
        Analytics.reportReloadOnSave(myProject, trigger, AnalyticsConstants.OUTCOME_SKIPPED_NOT_CONNECTED, null, null);
        return;
      }

      // Don't reload if we find structural errors with the current file.
      if (hasErrorsInFile(editor.getDocument())) {
        app.cancelHotReloadState(previousAppState);
        showAnalysisNotification("Reload not performed", "Analysis issues found", true);
        Analytics.reportReloadOnSave(myProject, trigger, AnalyticsConstants.OUTCOME_SKIPPED_SYNTAX_ERROR_CURRENT_FILE, null, null);

        return;
      }

      final Notification notification = showRunNotification(app, null, "Reloading…", false);
      final long startTime = System.currentTimeMillis();

      final var reload = app.performHotReload(true, FlutterConstants.RELOAD_REASON_SAVE);

      // Report every completion, including exceptional ones (for example, a daemon error response) that the
      // thenAccept below never sees.
      reload.whenComplete((result, throwable) -> {
        final int durationMs = (int)Math.max(0, Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - startTime));
        if (throwable != null || result == null) {
          Analytics.reportReloadOnSave(myProject, trigger, AnalyticsConstants.OUTCOME_EXCEPTION, durationMs, null);
        }
        else if (!result.ok()) {
          Analytics.reportReloadOnSave(myProject, trigger, AnalyticsConstants.OUTCOME_ERROR, durationMs, result.getCode());
        }
        else {
          Analytics.reportReloadOnSave(myProject, trigger, AnalyticsConstants.OUTCOME_SUCCESS, durationMs, null);
        }
      });

      reload.thenAccept(result -> {
        if (!result.ok()) {
          if (notification != null) {
            notification.expire();
          }
          showRunNotification(app, "Hot Reload Error", result.getMessage(), true);
        }
        else {
          // Make sure the reloading message is displayed for at least 2 seconds (so it doesn't just flash by).
          final long delay = Math.max(0, 2000 - (System.currentTimeMillis() - startTime));

          JobScheduler.getScheduler().schedule(() -> UIUtil.invokeLaterIfNeeded(() -> {
            if (notification != null) {
              notification.expire();
            }

            // If the 'Reloading…' notification is still the most recent one, then clear it.
            if (isLastNotification(notification)) {
              removeRunNotifications(app);
            }
          }), delay, TimeUnit.MILLISECONDS);
        }
      });
    }, 0, TimeUnit.MILLISECONDS);
  }

  /** Reports {@code skipped_syntax_error_any_editor} at most once per {@link #SYNTAX_SKIP_REPORT_INTERVAL_NANOS}. */
  private void reportSyntaxErrorSkip(@NotNull String trigger) {
    final long now = System.nanoTime();
    final long last = lastSyntaxSkipReportNanos.get();
    if (now - last >= SYNTAX_SKIP_REPORT_INTERVAL_NANOS && lastSyntaxSkipReportNanos.compareAndSet(last, now)) {
      Analytics.reportReloadOnSave(myProject, trigger, AnalyticsConstants.OUTCOME_SKIPPED_SYNTAX_ERROR_ANY_EDITOR, null, null);
    }
  }

  private void reloadApp(@NotNull FlutterApp app, @NotNull String reason) {
    if (app.isStarted()) {
      app.performHotReload(true, reason).thenAccept(result -> {
        if (!result.ok()) {
          showRunNotification(app, "Hot Reload Error", result.getMessage(), true);
        }
      }).exceptionally(throwable -> {
        showRunNotification(app, "Hot Reload Error", throwable.getMessage(), true);
        return null;
      });
    }
  }

  public void saveAllAndReload(@NotNull FlutterApp app, @NotNull String reason) {
    FileDocumentManager.getInstance().saveAllDocuments();

    clearLastNotification();

    reloadApp(app, reason);
  }

  public void saveAllAndReloadAll(@NotNull List<FlutterApp> appsToReload, @NotNull String reason) {
    FileDocumentManager.getInstance().saveAllDocuments();

    clearLastNotification();

    for (FlutterApp app : appsToReload) {
      reloadApp(app, reason);
    }
  }

  private void restartApp(@NotNull FlutterApp app, @NotNull String reason) {
    if (app.isStarted()) {
      app.performRestartApp(reason).thenAccept(result -> {
        if (!result.ok()) {
          showRunNotification(app, "Hot Restart Error", result.getMessage(), true);
        }
      }).exceptionally(throwable -> {
        showRunNotification(app, "Hot Restart Error", throwable.getMessage(), true);
        return null;
      });

      final FlutterDevice device = app.device();
      device.bringToFront();
    }
  }

  public void saveAllAndRestart(@NotNull FlutterApp app, @NotNull String reason) {
    FileDocumentManager.getInstance().saveAllDocuments();

    clearLastNotification();

    restartApp(app, reason);
  }

  public void saveAllAndRestartAll(@NotNull List<FlutterApp> appsToRestart, @NotNull String reason) {
    FileDocumentManager.getInstance().saveAllDocuments();

    clearLastNotification();

    for (FlutterApp app : appsToRestart) {
      restartApp(app, reason);
    }
  }

  @Nullable
  private FlutterApp getApp(AnAction reloadAction) {
    if (reloadAction instanceof FlutterAppAction) {
      return ((FlutterAppAction)reloadAction).getApp();
    }
    else {
      return null;
    }
  }

  private void showAnalysisNotification(@NotNull String title, @NotNull String content, boolean isError) {
    final ToolWindow dartProblemsView = ToolWindowManager.getInstance(myProject).getToolWindow(DartProblemsView.TOOLWINDOW_ID);

    final NotificationGroup notificationGroup = getNotificationGroup(DartProblemsView.TOOLWINDOW_ID);
    if (notificationGroup == null) {
      LOG.error("Could not find notification group for toolWindowId: " + DartProblemsView.TOOLWINDOW_ID);
      return;
    }
    final Notification notification = notificationGroup.createNotification(
      title, content, isError ? NotificationType.ERROR : NotificationType.INFORMATION);

    if (dartProblemsView != null && !dartProblemsView.isVisible()) {
      addViewIssuesAction(notification, myProject);
    }

    notification.setIcon(FlutterIcons.Flutter);
    notification.notify(myProject);

    lastNotification = notification;
  }

  /**
   * Adds the "View Issues" action, which opens the Dart Analysis tool window, to the "Reload not performed" notification. A click on it
   * reports an action event with the notification as its place.
   */
  @VisibleForTesting
  static void addViewIssuesAction(@NotNull Notification notification, @NotNull Project project) {
    notification.addAction(new AnAction("View Issues") {
      @Override
      public void actionPerformed(@NotNull AnActionEvent event) {
        Analytics.reportClick(project, VIEW_ISSUES_ID, ANALYSIS_NOTIFICATION_PLACE);
        notification.expire();

        final ToolWindow dartProblemsView = ToolWindowManager.getInstance(project).getToolWindow(DartProblemsView.TOOLWINDOW_ID);
        if (dartProblemsView != null) {
          dartProblemsView.activate(null);
        }
      }
    });
  }

  private @Nullable Notification showRunNotification(@NotNull FlutterApp app,
                                                     @Nullable String title,
                                                     @NotNull String content,
                                                     boolean isError) {
    final String toolWindowId = app.getMode() == RunMode.DEBUG ? ToolWindowId.DEBUG : ToolWindowId.RUN;
    final NotificationGroup notificationGroup = getNotificationGroup(toolWindowId);
    if (notificationGroup == null) {
      LOG.error("Could not find notification group for toolWindowId: " + DartProblemsView.TOOLWINDOW_ID);
      return null;
    }

    final Notification notification =
      notificationGroup.createNotification(content, isError ? NotificationType.ERROR : NotificationType.INFORMATION);
    notification.setIcon(FlutterIcons.Flutter);
    notification.notify(myProject);

    lastNotification = notification;

    return notification;
  }

  private boolean isLastNotification(final Notification notification) {
    return notification == lastNotification;
  }

  private void clearLastNotification() {
    lastNotification = null;
  }

  private void removeRunNotifications(FlutterApp app) {
    final String toolWindowId = app.getMode() == RunMode.DEBUG ? ToolWindowId.DEBUG : ToolWindowId.RUN;
    final Balloon balloon = ToolWindowManager.getInstance(myProject).getToolWindowBalloon(toolWindowId);
    if (balloon != null) {
      balloon.hide();
    }
  }

  private boolean hasErrorsInFile(@NotNull Document document) {
    // We use the IntelliJ parser and look for syntax errors in the current document.
    // We block reload if we find issues in the immediate file. We don't block reload if there
    // are analysis issues in other files; the compilation errors from the flutter tool
    // will indicate to the user where the problems are.

    final PsiErrorElement firstError = OpenApiUtils.safeRunReadAction(() -> {
      final PsiFile psiFile = PsiDocumentManager.getInstance(myProject).getPsiFile(document);
      if (psiFile instanceof DartFile) {
        return PsiTreeUtil.findChildOfType(psiFile, PsiErrorElement.class, false);
      }
      else {
        return null;
      }
    });
    return firstError != null;
  }

  @Override
  public void dispose() {
  }
}