/*
 * Copyright 2017 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.run;

import com.google.common.annotations.VisibleForTesting;
import com.intellij.ide.BrowserUtil;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.notification.*;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import icons.FlutterIcons;
import io.flutter.FlutterBundle;
import io.flutter.FlutterMessages;
import io.flutter.analytics.Analytics;
import io.flutter.analytics.AnalyticsConstants;
import io.flutter.view.FlutterViewMessages;
import org.jetbrains.annotations.NotNull;

public class FlutterRunNotifications {
  /** The analytics place of a click on the first-run hot reload tip's action. */
  static final String PLACE = "FlutterFirstReloadNotification"; //NON-NLS

  private static final String RELOAD_ALREADY_RUN = "io.flutter.reload.alreadyRun";

  public static void init(@NotNull Project project) {
    // Initialize the flutter run notification group.
    NotificationsConfiguration.getNotificationsConfiguration().register(
      FlutterMessages.FLUTTER_NOTIFICATION_GROUP_ID,
      NotificationDisplayType.BALLOON,
      false);
    NotificationsConfiguration.getNotificationsConfiguration().register(
      FlutterMessages.FLUTTER_LOGGING_NOTIFICATION_GROUP_ID,
      NotificationDisplayType.BALLOON,
      true);

    final FlutterRunNotifications notifications = new FlutterRunNotifications(project);

    //noinspection CodeBlock2Expr
    project.getMessageBus().connect().subscribe(
      FlutterViewMessages.FLUTTER_DEBUG_TOPIC, (event) -> {
        ApplicationManager.getApplication().invokeLater(notifications::checkForDisplayFirstReload);
      }
    );
  }

  @NotNull final Project myProject;

  FlutterRunNotifications(@NotNull Project project) {
    this.myProject = project;
  }

  private void checkForDisplayFirstReload() {
    if (myProject.isDisposed()) {
      return;
    }
    final PropertiesComponent properties = PropertiesComponent.getInstance(myProject);

    final boolean alreadyRun = properties.getBoolean(RELOAD_ALREADY_RUN);
    if (!alreadyRun) {
      properties.setValue(RELOAD_ALREADY_RUN, true);

      final Notification notification = createFirstReloadNotification(
        myProject, () -> BrowserUtil.browse(FlutterBundle.message("flutter.reload.firstRun.url")));
      Notifications.Bus.notify(notification, myProject);
    }
  }

  /**
   * The hot reload tip, shown the first time an app launched from the project connects to its VM (with Run or Debug, in debug or profile
   * mode). Its "Learn More" action reports an action event with the tip as its place.
   *
   * @param openLearnMore opens the web page about hot reload.
   */
  @VisibleForTesting
  static @NotNull Notification createFirstReloadNotification(@NotNull Project project, @NotNull Runnable openLearnMore) {
    final Notification notification = new Notification(
      FlutterMessages.FLUTTER_NOTIFICATION_GROUP_ID,
      FlutterBundle.message("flutter.reload.firstRun.title"),
      FlutterBundle.message("flutter.reload.firstRun.content"),
      NotificationType.INFORMATION);
    notification.setIcon(FlutterIcons.HotReload);
    notification.addAction(new AnAction("Learn More") {
      @Override
      public void actionPerformed(@NotNull AnActionEvent event) {
        Analytics.reportClick(project, AnalyticsConstants.NOTIFICATION_LEARN_MORE_ID, PLACE);
        openLearnMore.run();
        notification.expire();
      }
    });
    return notification;
  }
}
