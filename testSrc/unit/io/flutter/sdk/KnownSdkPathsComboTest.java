/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.sdk;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.util.Conditions;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import javax.swing.ComboBoxModel;
import javax.swing.JComboBox;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Checks that the deferred update of an SDK combo is skipped once the caller says it has expired.
 * <p>
 * The update always installs a new combo model, whatever SDKs this machine has, so the model's identity shows whether
 * it ran.
 */
public class KnownSdkPathsComboTest extends BasePlatformTestCase {

  public void testUpdateIsSkippedWhenAlreadyExpired() {
    final JComboBox<String> combo = createCombo();
    final ComboBoxModel<String> model = combo.getModel();
    final AtomicBoolean asked = new AtomicBoolean();

    FlutterSdkUtil.addKnownSDKPathsToCombo(combo, o -> {
      asked.set(true);
      return true;
    });
    PlatformTestUtil.waitWithEventsDispatching("The update never became due", asked::get, 30);
    PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

    assertSame(model, combo.getModel());
  }

  public void testUpdateIsSkippedWhenItExpiresWhileQueued() {
    // What happens when a settings page is closed with the update still queued: not expired when the background lookup
    // queues the update, expired when the UI thread is about to run it.
    final JComboBox<String> combo = createCombo();
    final ComboBoxModel<String> model = combo.getModel();
    final AtomicBoolean askedOnUiThread = new AtomicBoolean();

    FlutterSdkUtil.addKnownSDKPathsToCombo(combo, o -> {
      final boolean onUiThread = ApplicationManager.getApplication().isDispatchThread();
      if (onUiThread) askedOnUiThread.set(true);
      return onUiThread;
    });
    PlatformTestUtil.waitWithEventsDispatching("The update never became due", askedOnUiThread::get, 30);
    PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

    assertSame(model, combo.getModel());
  }

  public void testUpdateRunsWhileNotExpired() {
    final JComboBox<String> combo = createCombo();
    final ComboBoxModel<String> model = combo.getModel();

    FlutterSdkUtil.addKnownSDKPathsToCombo(combo, Conditions.alwaysFalse());

    PlatformTestUtil.waitWithEventsDispatching("The combo was never updated", () -> combo.getModel() != model, 30);
  }

  private static JComboBox<String> createCombo() {
    final JComboBox<String> combo = new JComboBox<>();
    combo.setEditable(true);
    return combo;
  }
}
