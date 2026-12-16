/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.template;

import com.intellij.codeInsight.template.TemplateManager;
import com.intellij.codeInsight.template.impl.TemplateImpl;
import com.intellij.codeInsight.template.impl.TemplateManagerImpl;
import com.intellij.codeInsight.template.impl.TemplateSettings;
import com.intellij.codeInsight.template.impl.TemplateState;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Checks the analytics events sent when the plugin's live templates are used.
 */
public class FlutterLiveTemplateAnalyticsTest extends BasePlatformTestCase {

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    // Keep a started template open until the test ends it, as in the IDE.
    TemplateManagerImpl.setTemplateTesting(getTestRootDisposable());
    myFixture.configureByText("main.dart", "");
  }

  public void testEachFlutterTemplateReportsItsOwnId() {
    // In a fixed order: each template is inserted after the one before it.
    for (String key : FlutterLiveTemplateListener.KEYS.stream().sorted().toList()) {
      // The template as the plugin ships it: this also checks its key and group against the listener's list.
      final TemplateImpl template = TemplateSettings.getInstance().getTemplate(key, FlutterLiveTemplateListener.GROUP);
      assertNotNull("The plugin has no live template '" + key + "'", template);

      final AnalyticsData event = assertOneElement(start(template));

      assertEquals("flutter.liveTemplate." + key, event.getId());
      assertEquals("action", event.getData().get("type"));
      assertEquals("FlutterLiveTemplate", event.getData().get("place"));
      // Nothing else: not the template's text, or what was typed into it.
      assertEquals(Set.of("id", "type", "place"), event.getData().keySet());
      assertSame(getProject(), event.getProject());
    }
  }

  public void testEveryShippedFlutterTemplateIsInTheList() {
    final List<String> shipped =
      Arrays.stream(TemplateSettings.getInstance().getTemplates())
        .filter(template -> FlutterLiveTemplateListener.GROUP.equals(template.getGroupName()))
        .map(TemplateImpl::getKey)
        .sorted()
        .toList();

    assertEquals(FlutterLiveTemplateListener.KEYS.stream().sorted().toList(), shipped);
  }

  public void testOtherTemplatesAreNotReported() {
    // A user's own template, added to the plugin's group: its abbreviation could say anything.
    assertEmpty(start(new TemplateImpl("mySecretWidget", "class Secret {}", FlutterLiveTemplateListener.GROUP)));
    // A template in another group that happens to share an abbreviation.
    assertEmpty(start(new TemplateImpl("stless", "class Other {}", "My templates")));
  }

  public void testAnalyticsIdFor() {
    // The group and the abbreviation decide, not the text: a user's edit of a shipped template is still reported.
    assertEquals(Optional.of("flutter.liveTemplate.thof"),
                 FlutterLiveTemplateListener.analyticsIdFor(new TemplateImpl("thof", "My.of(context)", FlutterLiveTemplateListener.GROUP)));
    assertEquals(Optional.empty(),
                 FlutterLiveTemplateListener.analyticsIdFor(new TemplateImpl("other", "", FlutterLiveTemplateListener.GROUP)));
    assertEquals(Optional.empty(), FlutterLiveTemplateListener.analyticsIdFor(new TemplateImpl("thof", "", "Dart")));
    assertEquals(Optional.empty(), FlutterLiveTemplateListener.analyticsIdFor(null));
  }

  /**
   * Starts {@code template} in the editor through the platform, as expanding it does, and returns the analytics events reported
   * meanwhile. So this also checks that the listener is registered.
   */
  private @NotNull List<AnalyticsData> start(@NotNull TemplateImpl template) {
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, () -> {
      TemplateManager.getInstance(getProject()).startTemplate(myFixture.getEditor(), template);
      // End it, so the next one starts in an editor with no template in progress. (Ending a template with variables changes the
      // document, which needs a command, as the editor's own actions provide.)
      final TemplateState state = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
      if (state != null) {
        WriteCommandAction.runWriteCommandAction(getProject(), () -> state.gotoEnd(false));
      }
    });
    return events;
  }
}
