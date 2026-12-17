/*
 * Copyright 2021 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.editor;

import com.google.common.annotations.VisibleForTesting;
import com.intellij.openapi.command.CommandProcessor;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.ElementColorProvider;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.impl.PsiFileFactoryImpl;
import com.intellij.psi.impl.source.tree.AstBufferUtil;
import com.jetbrains.lang.dart.DartLanguage;
import com.jetbrains.lang.dart.DartTokenTypes;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import com.jetbrains.lang.dart.psi.*;
import io.flutter.FlutterBundle;
import io.flutter.analytics.Analytics;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.*;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import static io.flutter.dart.DartPsiUtil.getNewExprFromType;
import static io.flutter.dart.DartPsiUtil.topmostReferenceExpression;

/**
 * Shows the colors of Flutter color expressions in the gutter, and writes a color picked there back to the source.
 * <p>
 * A color changed from the gutter reports an action event with {@link #PLACE} as its place and {@link #CHANGE_ID} as its id: never
 * the color, or the code.
 */
public class FlutterColorProvider implements ElementColorProvider {
  /** The analytics place of a color change made with the gutter's color picker. */
  static final String PLACE = "FlutterColorGutter"; //NON-NLS

  /** The analytics id of a color change made with the gutter's color picker. */
  static final String CHANGE_ID = "flutter.color.change"; //NON-NLS

  /**
   * The longest gap, in milliseconds, between two changes of one run when they can't be told to come from the same picker popup.
   * <p>
   * The platform's picker calls {@link #setColorTo} for every color it passes through while the user drags, so a run of changes to
   * the same color expression is reported once: changes from the same popup, and otherwise (the picker's dialog, or a platform that
   * no longer says which popup a change is from) changes with no longer gap than this between them.
   */
  static final long MAX_RUN_GAP_MILLIS = 5_000;

  private final @NotNull LongSupplier myMillisClock;

  // The last change: its color expression, the picker popup it came from if known, and when. It is the run of changes that the next
  // change may continue. Only used on the EDT, where the platform calls setColorTo.
  private @Nullable WeakReference<PsiElement> myLastChanged;
  private @Nullable WeakReference<Object> myLastPopup;
  private long myLastChangeMillis;

  public FlutterColorProvider() {
    this(() -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
  }

  /** @param millisClock the time in milliseconds, from any fixed origin; it never goes back. */
  @VisibleForTesting
  FlutterColorProvider(@NotNull LongSupplier millisClock) {
    myMillisClock = millisClock;
  }

  @Nullable
  @Override
  public Color getColorFrom(@NotNull PsiElement element) {
    // This must return null for non-leaf nodes and any language other than Dart.
    if (element.getNode().getElementType() != DartTokenTypes.IDENTIFIER) return null;

    final String name = element.getText();
    if (name == null) return null;

    final PsiElement refExpr = topmostReferenceExpression(element);
    if (refExpr == null) return null;
    PsiElement parent = refExpr.getParent();
    if (parent == null) return null;

    if (parent.getNode().getElementType() == DartTokenTypes.ARRAY_ACCESS_EXPRESSION) {
      // Colors.blue[200]
      if (!refExpr.getFirstChild().getText().equals("Colors") && !refExpr.getFirstChild().getText().equals("CupertinoColors")) {
        return null;
      }
      if (name.equals(refExpr.getFirstChild().getText()) && refExpr.getChildren().length > 1) {
        // Avoid duplicate resolves.
        return null;
      }
      final String code = AstBufferUtil.getTextSkippingWhitespaceComments(parent.getNode());
      return parseColorText(code.substring(code.indexOf(name)), name);
    }
    else if (parent.getNode().getElementType() == DartTokenTypes.CALL_EXPRESSION) {
      // foo(Color.fromRGBO(0, 255, 0, 0.5))
      if (name.matches("fromARGB") || name.matches("fromRGBO")) {
        // Avoid duplicate resolves.
        return null;
      }
      if (parent.getLastChild() instanceof DartArguments && !name.matches("(Cupertino)?Color")) {
        final DartArgumentList argumentList = ((DartArguments)parent.getLastChild()).getArgumentList();
        if (argumentList == null) {
          return null;
        }
        // Avoid duplicate resolves.
        Color color = null;
        final List<DartExpression> expressionList = argumentList.getExpressionList();
        if (!expressionList.isEmpty()) {
          final DartExpression colorExpression = expressionList.get(0);
          color = parseColorElements(colorExpression, colorExpression.getFirstChild());
        }
        if (color != null) return null;
      }
      // Color.fromRGBO(0, 255, 0, 0.5)
      return parseColorElements(parent, refExpr);
    }
    else if (parent.getNode().getElementType() == DartTokenTypes.SIMPLE_TYPE) {
      // const Color.fromARGB(100, 255, 0, 0)
      if (name.matches("fromARGB") || name.matches("fromRGBO")) {
        // Avoid duplicate resolves.
        return null;
      }
      // parent.getParent().getParent() is a new expr
      parent = getNewExprFromType(parent);
      if (parent == null) return null;
      return parseColorElements(parent, refExpr);
    }
    else {
      if (parent.getNode().getElementType() == DartTokenTypes.VAR_INIT ||
          parent.getNode().getElementType() == DartTokenTypes.FUNCTION_BODY) {
        if (name.equals(refExpr.getFirstChild().getText()) && refExpr.getChildren().length > 1) {
          // Avoid duplicate resolves.
          return null;
        }
        final PsiElement reference = resolveReferencedElement(refExpr);
        if (reference != null && reference.getLastChild() != null) {
          Color tryParseColor;
          if (reference instanceof DartCallExpression) {
            final DartExpression expression = ((DartCallExpression)reference).getExpression();
            if (expression != null && expression.getLastChild() instanceof DartReferenceExpression) {
              tryParseColor = parseColorElements(reference, expression);
              if (tryParseColor != null) return tryParseColor;
            }
          }
          final PsiElement lastChild = reference.getLastChild();
          if (lastChild instanceof DartArguments && reference.getParent() != null) {
            tryParseColor = parseColorElements(reference, reference.getParent());
          }
          else {
            tryParseColor = parseColorElements(reference, reference.getLastChild());
          }
          if (tryParseColor != null) return tryParseColor;
        }
      }
      // name.equals(refExpr.getFirstChild().getText()) -> Colors.blue
      final PsiElement idNode = refExpr.getFirstChild();
      if (idNode == null) return null;
      if ((name.equals("Colors") || name.equals("CupertinoColors")) && name.equals(idNode.getText())) {
        final PsiElement selectorNode = refExpr.getLastChild();
        if (selectorNode == null) return null;
        final String code = AstBufferUtil.getTextSkippingWhitespaceComments(selectorNode.getNode());
        return parseColorText(code, name);
      }
      // refExpr.getLastChild().getText().startsWith("shade") -> Colors.blue.shade200
      final PsiElement child = refExpr.getLastChild();
      if (child == null) return null;
      if (child.getText().startsWith("shade")) {
        if (idNode.getText().contains(name)) return null; // Avoid duplicate resolves.
        String code = AstBufferUtil.getTextSkippingWhitespaceComments(refExpr.getNode());
        code = code.replaceFirst("(Cupertino)?Colors\\.", "");
        return parseColorText(code, name);
      }
    }
    return null;
  }

  @Nullable
  private PsiElement resolveReferencedElement(@NotNull PsiElement element) {
    if (element instanceof DartCallExpression && Objects.equals(element.getFirstChild().getText(), "Color")) {
      return element;
    }
    final PsiElement symbol = element.getLastChild();
    final PsiElement result;
    if (symbol instanceof DartReference) {
      result = ((DartReference)symbol).resolve();
    }
    else if (element instanceof DartReference) {
      result = ((DartReference)element).resolve();
    }
    else {
      return null;
    }
    if (!(result instanceof DartComponentName) || result.getParent() == null) return null;
    final PsiElement declaration = result.getParent().getParent();
    if (declaration instanceof DartClassMembers) return declaration;
    if (!(declaration instanceof DartVarDeclarationList)) return null;
    final PsiElement lastChild = declaration.getLastChild();
    if (!(lastChild instanceof DartVarInit)) return null;

    final PsiElement effectiveElement = lastChild.getLastChild();
    // Recursively determine reference if the initialization is still a `DartReference`.
    if (effectiveElement instanceof DartReference && !(effectiveElement instanceof DartCallExpression)) {
      return resolveReferencedElement(effectiveElement);
    }
    return effectiveElement;
  }

  @Nullable
  private Color parseColorElements(@NotNull PsiElement parent, @NotNull PsiElement refExpr) {
    final PsiElement selectorNode = refExpr.getLastChild();
    if (selectorNode == null) return null;
    final String selector = selectorNode.getText();
    final boolean isFromARGB = "fromARGB".equals(selector);
    final boolean isFromRGBO = "fromRGBO".equals(selector);
    try {
      if (isFromARGB || isFromRGBO) {
        String code = AstBufferUtil.getTextSkippingWhitespaceComments(parent.getNode());
        if (code.startsWith("constColor(") || code.startsWith("constColor.")) {
          code = code.substring(5);
        }
        return ExpressionParsingUtils.parseColorComponents(code.substring(code.indexOf(selector)), selector + "(", isFromARGB);
      }
      final PsiElement args = parent.getLastChild();
      if (args != null && args.getNode().getElementType() == DartTokenTypes.ARGUMENTS) {
        String code = AstBufferUtil.getTextSkippingWhitespaceComments(parent.getNode());
        if (code.startsWith("constColor(")) {
          code = code.substring(5);
        }
        return ExpressionParsingUtils.parseColor(code);
      }
    }
    catch (IndexOutOfBoundsException e) {
      // This is rare but possible in 2023.3, see https://github.com/flutter/flutter-intellij/issues/7285
      // from the call to AstBufferUtil.getTextSkippingWhitespaceComments()
      return null;
    }
    return null;
  }

  @Nullable
  private Color parseColorText(@NotNull String text, @NotNull String platform) {
    final FlutterColors.FlutterColor color;
    if ("CupertinoColors".equals(platform)) {
      color = FlutterCupertinoColors.getColor(text);
    }
    else {
      color = FlutterColors.getColor(text);
    }
    if (color != null) {
      return color.getAWTColor();
    }
    return null;
  }

  @Override
  public void setColorTo(@NotNull PsiElement element, @NotNull Color color) {
    // Not trying to look up Material or Cupertino colors.
    // Unfortunately, there is no way to prevent the color picker from showing (if clicked) for those expressions.
    if (!Objects.equals(element.getText(), "Color")) return;
    final Document document = PsiDocumentManager.getInstance(element.getProject()).getDocument(element.getContainingFile());
    final CharSequence textBefore = document == null ? null : document.getImmutableCharSequence();
    final Runnable command = () -> {
      final PsiElement refExpr = topmostReferenceExpression(element);
      if (refExpr == null) return;
      PsiElement parent = refExpr.getParent();
      if (parent == null) return;
      if (parent.getNode().getElementType() == DartTokenTypes.CALL_EXPRESSION) {
        // foo(Color.fromRGBO(0, 255, 0, 0.5))
        replaceColor(parent, refExpr, color);
      }
      else if (parent.getNode().getElementType() == DartTokenTypes.SIMPLE_TYPE) {
        // const Color.fromARGB(100, 255, 0, 0)
        // parent.getParent().getParent() is a new expr
        parent = getNewExprFromType(parent);
        if (parent == null) return;
        replaceColor(parent, refExpr, color);
      }
    };
    CommandProcessor.getInstance()
      .executeCommand(element.getProject(), command, FlutterBundle.message("change.color.command.text"), null, document);
    // Only a pick that changed the source counts: not one on an expression this doesn't rewrite, or one that leaves its text as it was.
    if (document != null && !StringUtil.equals(textBefore, document.getImmutableCharSequence())) {
      reportChange(element);
    }
  }

  /**
   * Reports that a color was changed from the gutter, unless this change continues a run of changes to the same color expression
   * (see {@link #MAX_RUN_GAP_MILLIS}), which was reported when it started.
   */
  private void reportChange(@NotNull PsiElement element) {
    // Fail-safe: this runs while the picker changes the source, and analytics should never fail that.
    try {
      // The platform's popup picker makes each change in a command, and gives all the commands of one popup the same group id. Its
      // dialog makes its one change outside a command, so there is no id then.
      if (startsRun(element, CommandProcessor.getInstance().getCurrentCommandGroupId())) {
        Analytics.report(AnalyticsData.forAction(CHANGE_ID, PLACE, element.getProject()));
      }
    }
    catch (Throwable t) {
      // Ignored.
    }
  }

  /**
   * Records a change to {@code element} now, and says whether it starts a run of changes rather than continuing the last one.
   *
   * @param popup what identifies the picker popup that the change comes from, or null if that isn't known
   */
  private boolean startsRun(@NotNull PsiElement element, @Nullable Object popup) {
    final long now = myMillisClock.getAsLong();
    final boolean sameColor = myLastChanged != null && myLastChanged.get() == element;
    final boolean samePopup = popup != null && myLastPopup != null && myLastPopup.get() == popup;
    final boolean continues = sameColor && (samePopup || now - myLastChangeMillis <= MAX_RUN_GAP_MILLIS);
    if (!sameColor) {
      myLastChanged = new WeakReference<>(element);
    }
    if (!samePopup) {
      myLastPopup = popup == null ? null : new WeakReference<>(popup);
    }
    myLastChangeMillis = now;
    return !continues;
  }

  private void replaceColor(@NotNull PsiElement parent, @NotNull PsiElement refExpr, Color color) {
    final PsiElement selectorNode = refExpr.getLastChild();
    if (selectorNode == null) return;
    final String selector = selectorNode.getText();
    final boolean isFromARGB = "fromARGB".equals(selector);
    final boolean isFromRGBO = "fromRGBO".equals(selector);
    final PsiElement args = parent.getLastChild();
    if (args == null || args.getNode().getElementType() != DartTokenTypes.ARGUMENTS) return;
    final DartArgumentList list = ((DartArguments)args).getArgumentList();
    if (list == null) return;
    if (isFromARGB) {
      replaceARGB(list.getExpressionList(), color);
    }
    else if (isFromRGBO) {
      replaceRGBO(list.getExpressionList(), color);
    }
    else {
      replaceArg(list.getExpressionList(), color);
    }
  }

  private void replaceARGB(@NotNull List<DartExpression> args, Color color) {
    if (args.size() != 4) return;
    final List<Integer> colors = Arrays.asList(color.getAlpha(), color.getRed(), color.getGreen(), color.getBlue());
    for (int i = 0; i < args.size(); i++) {
      replaceInt(args.get(i), colors.get(i));
    }
  }

  private void replaceRGBO(@NotNull List<DartExpression> args, Color color) {
    if (args.size() != 4) return;
    final List<Integer> colors = Arrays.asList(color.getRed(), color.getGreen(), color.getBlue());
    for (int i = 0; i < colors.size(); i++) {
      replaceInt(args.get(i), colors.get(i));
    }
    replaceDouble(args.get(3), (double)color.getAlpha() / 255.0);
  }

  private void replaceArg(@NotNull List<DartExpression> args, Color color) {
    if (args.size() != 1) return;
    replaceInt(args.get(0), color.getRGB());
  }

  private void replaceInt(DartExpression expr, Integer value) {
    if (expr instanceof DartLiteralExpression) {
      final String source = expr.getText();
      final String number = source.substring(Math.min(2, source.length()));
      // Preserve case of 0x separate from hex string, eg. 0xFFEE00DD.
      final boolean isHex = source.startsWith("0x") || source.startsWith("0X");
      final boolean isUpper = isHex && number.toUpperCase().equals(number);
      final String newValue = isHex ? Integer.toHexString(value) : Integer.toString(value);
      final String num = isUpper ? newValue.toUpperCase() : newValue;
      final String hex = isHex ? source.substring(0, 2) + num : num;
      final PsiFileFactoryImpl factory = new PsiFileFactoryImpl(expr.getManager());
      final PsiElement newPsi =
        factory.createElementFromText(hex, DartLanguage.INSTANCE, DartTokenTypes.LITERAL_EXPRESSION, expr.getContext());
      if (newPsi != null) {
        expr.replace(newPsi);
      }
    }
  }

  private void replaceDouble(DartExpression expr, Double value) {
    if (expr instanceof DartLiteralExpression) {
      final PsiFileFactoryImpl factory = new PsiFileFactoryImpl(expr.getManager());
      final String number = Double.toString(value);
      final PsiElement newPsi =
        factory.createElementFromText(number, DartLanguage.INSTANCE, DartTokenTypes.LITERAL_EXPRESSION, expr.getContext());
      if (newPsi != null) {
        expr.replace(newPsi);
      }
    }
  }
}