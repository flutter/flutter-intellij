/*
 * Copyright 2019 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.survey;

import com.google.common.annotations.VisibleForTesting;
import com.intellij.ide.BrowserUtil;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationInfo;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerEvent;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.jetbrains.lang.dart.sdk.DartSdk;
import icons.FlutterIcons;
import io.flutter.FlutterMessages;
import io.flutter.FlutterUtils;
import io.flutter.analytics.Analytics;
import io.flutter.analytics.AnalyticsConstants;
import io.flutter.pub.PubRoot;
import io.flutter.sdk.FlutterSdk;
import io.flutter.sdk.FlutterSdkVersion;
import org.jetbrains.annotations.NotNull;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public class FlutterSurveyNotifications {
  private static final int NOTIFICATION_DELAY_IN_SECS = 3;

  private static final String FLUTTER_LAST_SURVEY_PROMPT_KEY = "FLUTTER_LAST_SURVEY_PROMPT_KEY";
  private static final long PROMPT_INTERVAL_IN_MS = TimeUnit.HOURS.toMillis(40);

  private static final String SURVEY_ACTION_TEXT = "Take survey";
  private static final String SURVEY_DISMISSAL_TEXT = "No thanks";

  /** The analytics place of clicks on the survey prompt's actions, and the id of its "Take survey" action. */
  static final String PLACE = "FlutterSurveyNotification"; //NON-NLS
  static final String TAKE_SURVEY_ID = "flutter.survey.take"; //NON-NLS

  interface FlutterSurveyNotifier {
    void prompt();
  }

  @NotNull final Project myProject;

  FlutterSurveyNotifications(@NotNull Project project) {
    this.myProject = project;
  }

  public static void init(@NotNull Project project) {
    project.getMessageBus().connect().subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, new FileEditorManagerListener() {
      @Override
      public void fileOpened(@NotNull final FileEditorManager source, @NotNull final VirtualFile file) {
        check(file);
      }

      @Override
      public void selectionChanged(@NotNull FileEditorManagerEvent event) {
        final VirtualFile file = event.getNewFile();
        if (file != null) {
          check(file);
        }
      }

      private void check(@NotNull VirtualFile file) {
        if (PubRoot.isPubspec(file) || FlutterUtils.isDartFile(file)) {
          new FlutterSurveyNotifications(project).checkForDisplaySurvey();
        }
      }
    });
  }

  private void checkForDisplaySurvey() {
    final FlutterSurvey survey = FlutterSurveyService.getLatestSurveyContent();
    if (survey == null) return;

    // Limit display to the survey window.
    if (!survey.isSurveyOpen()) return;

    final PropertiesComponent properties = PropertiesComponent.getInstance();

    // Don't prompt more often than every 40 hours.
    final long lastPromptedMillis = properties.getLong(FLUTTER_LAST_SURVEY_PROMPT_KEY, 0);
    if (System.currentTimeMillis() - lastPromptedMillis < PROMPT_INTERVAL_IN_MS) return;

    properties.setValue(FLUTTER_LAST_SURVEY_PROMPT_KEY, String.valueOf(System.currentTimeMillis()));

    // Or, if the survey has already been taken.
    if (properties.getBoolean(survey.uniqueId)) return;

    final Notification notification = createSurveyNotification(survey, properties, BrowserUtil::browse);

    // Display the prompt after a short delay.
    try (var scheduler = Executors.newSingleThreadScheduledExecutor()) {
      scheduler.schedule(() -> {
        if (!myProject.isDisposed()) {
          Notifications.Bus.notify(notification, myProject);
        }
      }, NOTIFICATION_DELAY_IN_SECS, TimeUnit.SECONDS);
      scheduler.shutdown();
    }
  }

  /**
   * The survey prompt. Its actions report action events with the prompt as their place: never which survey, or its URL.
   *
   * @param browse opens the survey's URL.
   */
  @VisibleForTesting
  @NotNull Notification createSurveyNotification(@NotNull FlutterSurvey survey,
                                                 @NotNull PropertiesComponent properties,
                                                 @NotNull Consumer<String> browse) {
    final Notification notification = new Notification(
      FlutterMessages.FLUTTER_NOTIFICATION_GROUP_ID, survey.title, "", NotificationType.INFORMATION
    ).setIcon(FlutterIcons.Flutter);

    notification.addAction(new AnAction(SURVEY_ACTION_TEXT) {
      @Override
      public void actionPerformed(@NotNull AnActionEvent event) {
        Analytics.reportClick(myProject, TAKE_SURVEY_ID, PLACE);
        properties.setValue(survey.uniqueId, true);
        notification.expire();

        final ApplicationInfo applicationInfo = ApplicationInfo.getInstance();
        String rawIdeName = applicationInfo != null ? applicationInfo.getVersionName() : "IntelliJ - Unknown";
        if (rawIdeName == null) {
          rawIdeName = "IntelliJ - Unknown";
        }
        final String ideName = URLEncoder.encode(rawIdeName, StandardCharsets.UTF_8);
        StringBuilder stringBuilder = new StringBuilder(survey.urlPrefix + "?Source=" + ideName);

        final DartSdk dartSdk = DartSdk.getDartSdk(myProject);
        if (dartSdk != null) {
          stringBuilder.append("&DartVersion=").append(dartSdk.getVersion());
        }

        final FlutterSdk flutterSdk = FlutterSdk.getFlutterSdk(myProject);
        final FlutterSdkVersion flutterSdkVersion = flutterSdk == null ? null : flutterSdk.getVersion();
        if (flutterSdkVersion != null) {
          stringBuilder.append("&FlutterVersion=").append(flutterSdkVersion.getVersionText());
        }

        String url = stringBuilder.toString();
        browse.accept(url);
      }
    });

    notification.addAction(new AnAction(SURVEY_DISMISSAL_TEXT) {
      @Override
      public void actionPerformed(@NotNull AnActionEvent event) {
        Analytics.reportClick(myProject, AnalyticsConstants.NOTIFICATION_DISMISS_ID, PLACE);
        properties.setValue(survey.uniqueId, true);
        notification.expire();
      }
    });

    return notification;
  }
}
