/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.editor;

import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.CommandProcessor;
import com.intellij.openapi.editor.ElementColorProvider;
import com.intellij.psi.PsiElement;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import org.jetbrains.annotations.NotNull;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Checks the analytics events sent when a color is changed from the gutter, through {@link FlutterColorProvider#setColorTo}.
 */
public class FlutterColorProviderAnalyticsTest extends BasePlatformTestCase {
  private static final Color RED = new Color(0xFF, 0x00, 0x00);
  private static final Color GREEN = new Color(0x00, 0xFF, 0x00);
  private static final Color BLUE = new Color(0x00, 0x00, 0xFF);

  // The time that the provider sees, in milliseconds.
  private long now;
  private FlutterColorProvider provider;
  // What the platform's popup picker groups the commands of one popup by: the popup that the next change comes from.
  private Object popup;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    now = 1_000_000;
    provider = new FlutterColorProvider(() -> now);
    popup = new Object();
  }

  public void testTheProviderIsStillRegistered() {
    // It has a second constructor, for these tests: the platform must still be able to create it.
    assertNotNull(ElementColorProvider.EP_NAME.findExtension(FlutterColorProvider.class));
  }

  public void testAChangeReportsAndRewritesTheSource() {
    final PsiElement color = colorIn("main() { Color(0xFF000000); }");

    final List<AnalyticsData> events = change(color, RED);

    // Not the color, or the code.
    final AnalyticsData event = assertOneElement(events);
    assertEquals(FlutterColorProvider.CHANGE_ID, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals(FlutterColorProvider.PLACE, event.getData().get("place"));
    assertEquals(Set.of("id", "type", "place"), event.getData().keySet());
    assertSame(getProject(), event.getProject());
    // The pick still does its job.
    assertEquals("main() { Color(0xFFFF0000); }", source());
  }

  public void testAChangeFromTheDialogReportsToo() {
    final PsiElement color = colorIn("main() { Color(0xFF000000); }");

    assertSize(1, changeFromDialog(color, RED));
    assertEquals("main() { Color(0xFFFF0000); }", source());
  }

  public void testTheOtherColorFormsReportToo() {
    assertSize(1, change(colorIn("main() { const Color(0xFF000000); }"), RED));
    assertEquals("main() { const Color(0xFFFF0000); }", source());

    startAnotherRun();
    assertSize(1, change(colorIn("main() { const Color.fromARGB(255, 0, 0, 0); }"), RED));
    assertEquals("main() { const Color.fromARGB(255, 255, 0, 0); }", source());

    startAnotherRun();
    assertSize(1, change(colorIn("main() { Color.fromRGBO(0, 0, 0, 1.0); }"), GREEN));
    assertEquals("main() { Color.fromRGBO(0, 255, 0, 1.0); }", source());
  }

  public void testAllTheChangesOfOnePopupReportOnce() {
    final PsiElement color = colorIn("main() { Color(0xFF000000); }");

    // As the popup does while the user drags: one call for each color on the way.
    assertSize(1, change(color, RED));
    for (Color next : List.of(GREEN, BLUE, RED, GREEN)) {
      // However long the user pauses in between.
      now += 10 * FlutterColorProvider.MAX_RUN_GAP_MILLIS;
      assertEmpty(change(color, next));
    }
    assertEquals("main() { Color(0xFF00FF00); }", source());
  }

  public void testAnotherPopupReportsAgainAfterAGap() {
    final PsiElement color = colorIn("main() { Color(0xFF000000); }");
    assertSize(1, change(color, RED));

    // Another popup on the same color continues the run if it follows closely enough...
    popup = new Object();
    now += FlutterColorProvider.MAX_RUN_GAP_MILLIS;
    assertEmpty(change(color, GREEN));

    // ...and one after a longer gap starts a new run.
    popup = new Object();
    now += FlutterColorProvider.MAX_RUN_GAP_MILLIS + 1;
    assertSize(1, change(color, BLUE));
    assertEmpty(change(color, RED));
  }

  public void testWithoutAPopupARunEndsAfterAGap() {
    final PsiElement color = colorIn("main() { Color(0xFF000000); }");
    assertSize(1, changeFromDialog(color, RED));

    // The run goes on for as long as no gap in it is too long, however long it gets.
    for (Color next : List.of(GREEN, BLUE, RED)) {
      now += FlutterColorProvider.MAX_RUN_GAP_MILLIS;
      assertEmpty(changeFromDialog(color, next));
    }

    now += FlutterColorProvider.MAX_RUN_GAP_MILLIS + 1;
    assertSize(1, changeFromDialog(color, GREEN));
    assertEmpty(changeFromDialog(color, BLUE));
  }

  public void testAChangeToAnotherColorReportsAgain() {
    final String code = "main() { Color(0xFF000000); Color(0xFF111111); }";
    final PsiElement first = colorIn(code);
    final PsiElement second = colorAt(code.lastIndexOf("Color"));
    assertNotSame(first, second);

    assertSize(1, changeFromDialog(first, RED));
    assertSize(1, changeFromDialog(second, GREEN));
    // Going back to the first one starts a run again: only the last color changed is remembered.
    assertSize(1, changeFromDialog(first, BLUE));
    assertEquals("main() { Color(0xFF0000FF); Color(0xFF00FF00); }", source());
  }

  public void testAPickThatChangesNothingReportsNothing() {
    // The color that the expression already has.
    assertEmpty(change(colorIn("main() { Color(0xFFFF0000); }"), RED));
    assertEquals("main() { Color(0xFFFF0000); }", source());

    // The same, where the rewrite keeps the case of the digits.
    assertEmpty(change(colorIn("main() { Color(0xffff0000); }"), RED));
    assertEquals("main() { Color(0xffff0000); }", source());

    // A named color, which has a swatch but isn't rewritten.
    final String named = "main() { Colors.blue; }";
    myFixture.configureByText("main.dart", named);
    assertEmpty(change(colorAt(named.indexOf("Colors")), RED));
    assertEquals(named, source());
  }

  public void testAPickThatChangesNothingDoesNotStartARun() {
    final PsiElement color = colorIn("main() { Color(0xFFFF0000); }");
    assertEmpty(change(color, RED));

    // The first change that does something is the one reported.
    assertSize(1, change(color, GREEN));
  }

  public void testAPickThatChangesNothingDoesNotExtendARun() {
    final PsiElement color = colorIn("main() { Color(0xFF000000); }");
    assertSize(1, changeFromDialog(color, RED));

    now += FlutterColorProvider.MAX_RUN_GAP_MILLIS;
    assertEmpty(changeFromDialog(color, RED));

    // The gap is counted from the last change, not from the pick that changed nothing.
    now += 1;
    assertSize(1, changeFromDialog(color, GREEN));
  }

  /** Opens a Dart file with {@code code} and returns the {@code Color} identifier of its first color expression. */
  private @NotNull PsiElement colorIn(@NotNull String code) {
    myFixture.configureByText("main.dart", code);
    return colorAt(code.indexOf("Color"));
  }

  /** The identifier at {@code offset} of the open file: what the gutter's picker passes to the provider. */
  private @NotNull PsiElement colorAt(int offset) {
    final PsiElement element = myFixture.getFile().findElementAt(offset);
    assertNotNull(element);
    // The provider shows a color for this element, so the gutter has a swatch for it.
    assertNotNull(provider.getColorFrom(element));
    return element;
  }

  /** Makes the next change one that can't continue the last run, whatever it is made to: another popup, after a long gap. */
  private void startAnotherRun() {
    popup = new Object();
    now += FlutterColorProvider.MAX_RUN_GAP_MILLIS + 1;
  }

  /**
   * Sets the color of {@code element} as the gutter's popup picker does, and returns the analytics events reported meanwhile: in a
   * write action, inside a command that has the popup's group id.
   */
  private @NotNull List<AnalyticsData> change(@NotNull PsiElement element, @NotNull Color color) {
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, () -> CommandProcessor.getInstance().executeCommand(
      getProject(), () -> WriteAction.run(() -> provider.setColorTo(element, color)), "Apply Color", popup));
    return events;
  }

  /** The same as the picker's dialog does, which sets the chosen color once: in a write action, with no command around it. */
  private @NotNull List<AnalyticsData> changeFromDialog(@NotNull PsiElement element, @NotNull Color color) {
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, () -> WriteAction.run(() -> provider.setColorTo(element, color)));
    return events;
  }

  private @NotNull String source() {
    return myFixture.getEditor().getDocument().getText();
  }
}
