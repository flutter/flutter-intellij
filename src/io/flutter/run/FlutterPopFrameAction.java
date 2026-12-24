/*
 * Copyright 2017 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.run;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebuggerManager;
import com.intellij.xdebugger.frame.XStackFrame;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.FlutterBundle;
import io.flutter.analytics.Analytics;
import io.flutter.vmService.frame.DartVmServiceStackFrame;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class FlutterPopFrameAction extends AnAction implements DumbAware {
  /** The analytics id. Debug sessions create their own instances, which aren't registered with the ActionManager. */
  public static final String ID = "flutter.debugger.dropFrame"; //NON-NLS

  public FlutterPopFrameAction() {
    final Presentation presentation = getTemplatePresentation();
    presentation.setText(FlutterBundle.message("flutter.pop.frame.action.text"));
    presentation.setDescription(FlutterBundle.message("flutter.pop.frame.action.description"));
    presentation.setIcon(AllIcons.Actions.PopFrame);
  }

  public void actionPerformed(@NotNull AnActionEvent e) {
    final DartVmServiceStackFrame frame = getStackFrame(e);
    if (frame != null) {
      frame.dropFrame();
      // Once the debugger has been asked to drop the frame. The frame is never reported.
      Analytics.report(AnalyticsData.forAction(ID, e.getPlace(), e.getProject()));
    }
  }

  public void update(@NotNull AnActionEvent e) {
    final DartVmServiceStackFrame frame = getStackFrame(e);
    final boolean enabled = frame != null && frame.canDrop();

    if (ActionPlaces.isMainMenuOrActionSearch(e.getPlace()) || ActionPlaces.DEBUGGER_TOOLBAR.equals(e.getPlace())) {
      e.getPresentation().setEnabled(enabled);
    }
    else {
      e.getPresentation().setVisible(enabled);
    }
  }

  @Override
  public @NotNull ActionUpdateThread getActionUpdateThread() {
    return ActionUpdateThread.BGT;
  }

  @Nullable
  private static DartVmServiceStackFrame getStackFrame(@NotNull final AnActionEvent e) {
    final Project project = e.getProject();
    if (project == null) return null;

    XDebugSession session = e.getData(XDebugSession.DATA_KEY);

    if (session == null) {
      session = XDebuggerManager.getInstance(project).getCurrentSession();
    }

    if (session != null) {
      final XStackFrame frame = session.getCurrentStackFrame();
      if (frame instanceof DartVmServiceStackFrame) {
        return ((DartVmServiceStackFrame)frame);
      }
    }

    return null;
  }
}
