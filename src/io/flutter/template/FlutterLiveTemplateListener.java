/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.template;

import com.google.common.annotations.VisibleForTesting;
import com.intellij.codeInsight.template.TemplateManagerListener;
import com.intellij.codeInsight.template.impl.TemplateImpl;
import com.intellij.codeInsight.template.impl.TemplateState;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.analytics.Analytics;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.Set;

/**
 * Reports each use of one of the plugin's live templates as an action event: the id says which template, and the place is
 * {@link #PLACE}. Never the template's text, or what was typed into it.
 * <p>
 * Registered as a project listener in {@code plugin.xml}; the platform calls it for every live template it starts, in any language.
 */
public final class FlutterLiveTemplateListener implements TemplateManagerListener {
  /** The analytics place of the events. */
  @VisibleForTesting
  static final String PLACE = "FlutterLiveTemplate"; //NON-NLS

  /** What a template's abbreviation is appended to for the event's id. */
  private static final String ID_PREFIX = "flutter.liveTemplate."; //NON-NLS

  /** The group and abbreviations of the plugin's templates, as in {@code resources/liveTemplates/flutter_miscellaneous.xml}. */
  @VisibleForTesting
  static final String GROUP = "Flutter"; //NON-NLS
  @VisibleForTesting
  static final Set<String> KEYS = Set.of("stless", "stful", "inh", "stanim", "thof", "ihof", "mdof"); //NON-NLS

  @Override
  public void templateStarted(@NotNull TemplateState state) {
    // Fail-safe: this runs while the platform starts a template, and analytics should never fail that.
    try {
      analyticsIdFor(state.getTemplate()).ifPresent(id -> Analytics.report(AnalyticsData.forAction(id, PLACE, state.getProject())));
    }
    catch (Throwable t) {
      // Ignored.
    }
  }

  /**
   * The id of the event for a use of {@code template}, if it counts as one of the plugin's templates: its group is the plugin's and
   * its abbreviation is one of the plugin's seven, whatever its text.
   * <p>
   * So only one of seven fixed ids can be reported. A template a user adds to the group isn't reported, unless it takes one of the
   * seven abbreviations; a shipped template whose abbreviation or group a user changed isn't either.
   */
  @VisibleForTesting
  static @NotNull Optional<String> analyticsIdFor(@Nullable TemplateImpl template) {
    if (template == null || !GROUP.equals(template.getGroupName())) return Optional.empty();
    final String key = template.getKey();
    // (Set.of rejects a null lookup.)
    return key != null && KEYS.contains(key) ? Optional.of(ID_PREFIX + key) : Optional.empty();
  }
}
