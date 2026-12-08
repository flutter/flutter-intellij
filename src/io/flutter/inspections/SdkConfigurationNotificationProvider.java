/*
 * Copyright 2016 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.inspections;

import com.google.common.annotations.VisibleForTesting;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.EditorNotificationProvider;
import com.jetbrains.lang.dart.DartLanguage;
import icons.FlutterIcons;
import io.flutter.FlutterBundle;
import io.flutter.FlutterUtils;
import io.flutter.analytics.Analytics;
import io.flutter.analytics.AnalyticsConstants;
import io.flutter.sdk.FlutterSdk;
import io.flutter.utils.FlutterModuleUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import javax.swing.*;
import java.util.function.Function;

public class SdkConfigurationNotificationProvider implements EditorNotificationProvider {
  /** The analytics place of every click on the banner's links, and the id of its "Open Flutter settings" link. */
  static final String PLACE = "FlutterSdkConfigurationNotification"; //NON-NLS
  static final String OPEN_SETTINGS_ID = "flutter.settings.open"; //NON-NLS

  @NotNull
  private final Project project;

  public SdkConfigurationNotificationProvider(@NotNull Project project) {
    this.project = project;
  }

  @Override
  public @Nullable Function<? super @NotNull FileEditor, ? extends @Nullable JComponent> collectNotificationData(@NotNull Project project,
                                                                                                                 @NotNull VirtualFile file) {
    if (!FlutterUtils.isDartFile(file)) return null;

    final PsiFile psiFile = PsiManager.getInstance(project).findFile(file);
    if (psiFile == null || psiFile.getLanguage() != DartLanguage.INSTANCE) return null;

    final Module module = ModuleUtilCore.findModuleForPsiElement(psiFile);
    if (!FlutterModuleUtils.isFlutterModule(module)) return null;

    final FlutterSdk flutterSdk = FlutterSdk.getFlutterSdk(project);
    if (flutterSdk == null) {
      return fileEditor -> createNoFlutterSdkPanel(project, () -> FlutterUtils.openFlutterSettings(project));
    }
    return null;
  }

  /**
   * The "no Flutter SDK" banner. Clicks on its links report action events with this banner as their place.
   *
   * @param openSettings opens the Flutter settings page.
   */
  @VisibleForTesting
  static @NotNull EditorNotificationPanel createNoFlutterSdkPanel(@NotNull Project project, @NotNull Runnable openSettings) {
    final EditorNotificationPanel panel = new EditorNotificationPanel();
    panel.icon(FlutterIcons.Flutter);
    panel.setText(FlutterBundle.message("flutter.no.sdk.warning"));
    panel.createActionLabel("Dismiss", () -> {
      Analytics.reportClick(project, AnalyticsConstants.NOTIFICATION_DISMISS_ID, PLACE);
      panel.setVisible(false);
    });
    panel.createActionLabel("Open Flutter settings", () -> {
      Analytics.reportClick(project, OPEN_SETTINGS_ID, PLACE);
      openSettings.run();
    });
    return panel;
  }
}
