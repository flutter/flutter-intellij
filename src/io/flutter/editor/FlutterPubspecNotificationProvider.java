/*
 * Copyright 2017 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.editor;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.EditorNotificationProvider;
import com.intellij.ui.HyperlinkLabel;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import icons.FlutterIcons;
import io.flutter.FlutterUtils;
import io.flutter.analytics.Analytics;
import io.flutter.pub.PubRoot;
import io.flutter.sdk.FlutterSdk;
import io.flutter.utils.UIUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import javax.swing.*;
import java.util.function.Function;

public final class FlutterPubspecNotificationProvider implements EditorNotificationProvider {
  @Nullable
  @Override
  public Function<? super @NotNull FileEditor, ? extends @Nullable JComponent> collectNotificationData(@NotNull Project project,
                                                                                                       @NotNull VirtualFile file) {
    // We only show this notification inside of local pubspec files.
    if (!PubRoot.isPubspec(file) || !file.isInLocalFileSystem()) {
      return null;
    }

    // Check that this pubspec file declares flutter
    if (!FlutterUtils.declaresFlutter(file)) {
      return null;
    }

    final FlutterSdk flutterSdk = FlutterSdk.getFlutterSdk(project);
    if (flutterSdk == null) {
      return null;
    }

    return fileEditor -> new FlutterPubspecActionsPanel(fileEditor, project, flutterSdk);
  }

  static class FlutterPubspecActionsPanel extends EditorNotificationPanel {
    /** The analytics place of every click on this banner's links. */
    static final String PLACE = "FlutterPubspecNotification"; //NON-NLS

    /** Analytics ids; the first two are also the ids of the Tools > Flutter menu actions in {@code plugin.xml}. */
    static final String PUB_GET_ID = "flutter.pub.get"; //NON-NLS
    static final String PUB_UPGRADE_ID = "flutter.pub.upgrade"; //NON-NLS
    static final String PUB_OUTDATED_ID = "flutter.pub.outdated"; //NON-NLS

    @NotNull final VirtualFile myFile;
    @NotNull final Project myProject;
    @NotNull final FlutterSdk myFlutterSdk;

    FlutterPubspecActionsPanel(@NotNull FileEditor fileEditor, @NotNull Project project, @NotNull FlutterSdk flutterSdk) {
      super(UIUtils.getEditorNotificationBackgroundColor());

      myFile = fileEditor.getFile();
      myProject = project;
      myFlutterSdk = flutterSdk;

      icon(FlutterIcons.Flutter);
      text("Flutter commands");

      HyperlinkLabel label = createActionLabel("Pub get", () -> {
        reportClick(PUB_GET_ID);
        runPubGet(false);
      });
      label.setToolTipText("Install referenced packages");

      label = createActionLabel("Pub upgrade", () -> {
        reportClick(PUB_UPGRADE_ID);
        runPubGet(true);
      });
      label.setToolTipText("Upgrade referenced packages to the latest versions");

      label = createActionLabel("Pub outdated", () -> {
        reportClick(PUB_OUTDATED_ID);
        runPubOutdated();
      });
      label.setToolTipText("Analyze packages to determine which ones can be upgraded");

      if (myLinksPanel != null) {
        myLinksPanel.add(new JSeparator(SwingConstants.VERTICAL));
      }
      // Runs the registered action, which reports its own event with this panel's action place.
      label = createActionLabel("Flutter doctor", "flutter.doctor");
      label.setToolTipText("Validate installed tools and their versions");
    }

    /** The place passed to the "Flutter doctor" action, so its event is attributed to this banner like the others. */
    @Override
    protected @NotNull String getActionPlace() {
      return PLACE;
    }

    private void reportClick(@NotNull String id) {
      Analytics.report(AnalyticsData.forAction(id, PLACE, myProject));
    }

    private void runPubGet(boolean upgrade) {
      final PubRoot root = PubRoot.forDirectory(myFile.getParent());
      if (root != null) {
        if (!upgrade) {
          myFlutterSdk.startPubGet(root, myProject);
        }
        else {
          myFlutterSdk.startPubUpgrade(root, myProject);
        }
      }
    }

    private void runPubOutdated() {
      final PubRoot root = PubRoot.forDirectory(myFile.getParent());
      if (root != null) {
        myFlutterSdk.startPubOutdated(root, myProject);
      }
    }
  }
}
