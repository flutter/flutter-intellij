/*
 * Copyright 2021 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.editor;

import com.intellij.codeInsight.daemon.GutterName;
import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProviderDescriptor;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.Pair;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileVisitor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.ResolveState;
import com.intellij.psi.impl.source.tree.AstBufferUtil;
import com.intellij.psi.util.CachedValue;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.jetbrains.lang.dart.DartTokenTypes;
import com.jetbrains.lang.dart.psi.*;
import com.jetbrains.lang.dart.psi.impl.DartCallExpressionImpl;
import com.jetbrains.lang.dart.resolve.DartResolveProcessor;
import com.jetbrains.lang.dart.util.DartPsiImplUtil;
import com.jetbrains.lang.dart.util.DartResolveUtil;
import io.flutter.FlutterBundle;
import io.flutter.logging.PluginLogger;
import io.flutter.sdk.FlutterSdk;
import io.flutter.sdk.FlutterSdkUtil;
import io.flutter.utils.IconPreviewGenerator;
import io.flutter.utils.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.VisibleForTesting;

import javax.swing.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static io.flutter.dart.DartPsiUtil.*;

// Style note: Normally we put control flow changing statements on a separate line in a block.
// When working with PSI elements nearly everything can return null. There are a lot of null checks
// that could return null, but they seldom trigger, so the return is on the same line as the if statement.
public class FlutterIconLineMarkerProvider extends LineMarkerProviderDescriptor {

  public static final Map<String, Set<String>> KnownPaths = new HashMap<>();
  private static final Map<String, String> BuiltInPaths = new HashMap<>();
  private static final @NotNull Logger LOG = PluginLogger.createLogger(FlutterIconLineMarkerProvider.class);
  private static final Key<CachedValue<Map<String, List<VirtualFile>>>> RESOLVED_LIBRARIES_CACHE_KEY =
    Key.create("flutter.icon.resolved.libraries");
  private static final String MaterialRelativeAssetPath = "/bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf";
  private static final String MaterialRelativeIconsPath = "/packages/flutter/lib/src/material/icons.dart";
  private static final String CupertinoRelativeAssetPath = "/assets/CupertinoIcons.ttf";
  private static final String CupertinoRelativeIconsPath = "/packages/flutter/lib/src/cupertino/icons.dart";

  private static boolean instantiated = false;

  FlutterIconLineMarkerProvider() {
    // Extension point implementations can't use static initializers so we keep track of the
    // first instantiation to make sure #initialize is called to set up initial state. (Note that this state
    // may get reset with a subsequent explicit call to #initialize.)
    if (!instantiated) {
      initialize();
    }
    instantiated = true;
  }

  public static void initialize() {
    KnownPaths.clear();
    KnownPaths.put("Icons", new HashSet<>(Collections.singleton("packages/flutter/lib/src/material")));
    KnownPaths.put("IconData", new HashSet<>(Collections.singleton("packages/flutter/lib/src/widgets")));
    KnownPaths.put("CupertinoIcons", new HashSet<>(Collections.singleton("packages/flutter/lib/src/cupertino")));
    BuiltInPaths.clear();
    BuiltInPaths.put("Icons", MaterialRelativeIconsPath);
    BuiltInPaths.put("IconData", MaterialRelativeIconsPath);
    BuiltInPaths.put("CupertinoIcons", CupertinoRelativeIconsPath);
  }

  @Nullable("null means disabled")
  @Override
  public @GutterName String getName() {
    return FlutterBundle.message("flutter.icon.preview.title");
  }

  @Override
  @Nullable
  public LineMarkerInfo<?> getLineMarkerInfo(@NotNull PsiElement element) {
    final FlutterSdk sdk = FlutterSdk.getFlutterSdk(element.getProject());
    return sdk == null ? null : getLineMarkerInfo(element, sdk);
  }

  @VisibleForTesting
  @Nullable
  LineMarkerInfo<?> getLineMarkerInfo(@NotNull PsiElement element, @NotNull FlutterSdk sdk) {
    if ((element.getNode() != null ? element.getNode().getElementType() : null) != DartTokenTypes.IDENTIFIER) return null;

    final String name = element.getText();
    assert name != null;
    if (!KnownPaths.containsKey(name)) return null;

    final PsiElement refExpr = topmostReferenceExpression(element);
    if (refExpr == null) return null;
    PsiElement parent = refExpr.getParent();
    if (parent == null) return null;
    // Resolve the class reference via local PSI/index lookup and check that it is one of the known classes.
    final PsiElement symbol = "IconData".equals(name) ? refExpr : refExpr.getFirstChild();
    if (!(symbol instanceof DartReference) || !name.equals(symbol.getText())) return null;
    final VirtualFile knownFile = resolveKnownFile(element, name);
    if (knownFile == null) return null;

    final ASTNode parentNode = parent.getNode();
    assert parentNode != null;
    if (parentNode.getElementType() == DartTokenTypes.CALL_EXPRESSION) {
      // Check font family and package
      final DartArguments arguments = DartPsiImplUtil.getArguments((DartCallExpression)parent);
      if (arguments == null) return null;
      final String family = getValueOfNamedArgument(arguments, "fontFamily");
      final PsiElement fontPackage = getNamedArgumentExpression(arguments, "fontPackage");
      final String argument = getValueOfPositionalArgument(arguments, 0);
      if (argument == null) return null;
      final Icon icon = getIconFromPackage(fontPackage, family, argument, element.getProject(), sdk, parent);
      if (icon != null) {
        return createLineMarker(element, icon);
      }
    }
    else if (parentNode.getElementType() == DartTokenTypes.SIMPLE_TYPE) {
      parent = getNewExprFromType(parent);
      if (parent == null) return null;
      final DartArguments arguments = DartPsiImplUtil.getArguments((DartNewExpression)parent);
      if (arguments == null) return null;
      final String family = getValueOfNamedArgument(arguments, "fontFamily");
      final PsiElement fontPackage = getNamedArgumentExpression(arguments, "fontPackage");
      final String argument = getValueOfPositionalArgument(arguments, 0);
      if (argument == null) return null;
      final Icon icon = getIconFromPackage(fontPackage, family, argument, element.getProject(), sdk, parent);
      if (icon != null) {
        return createLineMarker(element, icon);
      }
    }
    else {
      final PsiElement idNode = refExpr.getFirstChild();
      if (idNode == null) return null;
      if (name.equals(idNode.getText())) {
        final PsiElement selectorNode = refExpr.getLastChild();
        if (selectorNode == null) return null;
        assert selectorNode.getNode() != null;
        final String selector = AstBufferUtil.getTextSkippingWhitespaceComments(selectorNode.getNode());
        final Icon icon;
        if (name.equals("Icons")) {
          icon = FlutterMaterialIcons.getIconForName(selector);
        }
        else if (name.equals("CupertinoIcons")) {
          icon = FlutterCupertinoIcons.getIconForName(selector);
        }
        else {
          // Note: I want to keep this code until I'm sure we won't use pubspec.yaml.
          //final DartComponent result = DartResolveUtil.findReferenceAndComponentTarget(idNode);
          //if (result != null) {
          //  final VirtualFile map = IconPreviewGenerator.findAssetMapFor(result);
          //  if (map == null) {
          //    return null;
          //  }
          //  final FileViewProvider provider = PsiManager.getInstance(result.getProject()).findViewProvider(map);
          //  if (provider != null) {
          //    final PsiFile psi = provider.getPsi(YAMLLanguage.INSTANCE);
          //    final YamlAssetMapVisitor visitor = new YamlAssetMapVisitor();
          //    psi.accept(visitor);
          //    final HashMap<String, String> assetMap = visitor.assetMap;
          //  }
          //}
          final PsiElement iconElement = refExpr.getLastChild();
          if (iconElement == null) return null; // TODO check for instance creation with codepoint
          final String iconName = iconElement.getText();
          assert iconName != null;
          final IconInfo iconDef = findDefinition(iconName, element.getProject(), knownFile);
          if (iconDef == null) return null;
          icon = findIconFromDef(iconDef, knownFile);
        }
        if (icon != null) {
          return createLineMarker(element, icon);
        }
      }
    }
    return null;
  }

  @Nullable
  private IconInfo findStandardDefinition(@NotNull String className,
                                          @NotNull String iconName,
                                          @NotNull Project project,
                                          @Nullable String path,
                                          @NotNull FlutterSdk sdk) {
    if (path != null) {
      return findDefinition(className, iconName, project, path);
    }
    assert Objects.requireNonNull(ApplicationManager.getApplication()).isUnitTestMode();
    return findDefinition(className, iconName, project, sdk.getHomePath() + BuiltInPaths.get(className));
  }

  @Nullable
  private Icon findStandardIconFromDef(@NotNull String name, @NotNull IconInfo iconDef, @NotNull String path) {
    final VirtualFile virtualFile = LocalFileSystem.getInstance().findFileByPath(path);
    if (virtualFile == null) return null;
    final IconPreviewGenerator generator = new IconPreviewGenerator(virtualFile.getPath());
    return generator.convert(iconDef.codepoint);
  }

  // Note: package flutter_icons is not currently supported because it takes forever to analyze it.
  @Nullable
  private Icon getIconFromPackage(@Nullable PsiElement aPackage, @Nullable String family, @NotNull String argument,
                                  @NotNull Project project, @NotNull FlutterSdk sdk, @NotNull PsiElement parent) {
    final int code;
    try {
      code = parseLiteralNumber(argument);
    }
    catch (NumberFormatException ignored) {
      return null;
    }
    if (family == null) {
      family = "MaterialIcons";
    }
    else if (family.isEmpty()) {
      // We have to work harder to determine the family. It was probably specified as a constant value, not a string literal.
      final PsiElement parent2 = parent.getParent();
      if (parent2 == null) return null;
      final PsiElement varDecl = parent2.getParent();
      if (varDecl == null) return null;
      final ASTNode node = varDecl.getNode();
      if (node == null) return null;
      final ASTNode firstChild = node.getFirstChildNode();
      if (firstChild == null) return null;
      final ASTNode lastChild = firstChild.getLastChildNode();
      if (lastChild == null) return null;
      final String iconName = lastChild.getFirstChildNode().getText();
      final VirtualFile containingVirtualFile = parent.getContainingFile().getVirtualFile();
      if (containingVirtualFile == null) return null;
      final FlutterIconLineMarkerProvider.IconInfo iconDef = findDefinition(iconName, project, containingVirtualFile);
      if (iconDef == null) return null;
      family = iconDef.familyName;
      if (family == null) return null;
      aPackage = null; // TODO Allow package to be specified.
    }
    if (aPackage == null) {
      // Looking for IconData with no package -- package specification not currently supported.
      final String relativeAssetPath = family.equals("MaterialIcons") ? MaterialRelativeAssetPath : CupertinoRelativeAssetPath;
      final String base = getBasePathForFamily(family, sdk, project);
      if (base == null) return null;
      final IconPreviewGenerator generator = new IconPreviewGenerator(base + relativeAssetPath);
      return generator.convert(code);
    }
    return null;
  }

  @Nullable
  private String getBasePathForFamily(@NotNull String family, @NotNull FlutterSdk sdk, @NotNull Project project) {
    if (family.equals("MaterialIcons")) {
      return sdk.getHomePath();
    }
    // TODO Generalize this to work with other icon packages from pub.
    return FlutterSdkUtil.getPathToCupertinoIconsPackage(project);
  }

  @Nullable
  private LineMarkerInfo<PsiElement> createLineMarker(@Nullable PsiElement element, @NotNull Icon icon) {
    if (element == null) return null;
    assert element.getTextRange() != null;
    return new LineMarkerInfo<>(element, element.getTextRange(), icon, null, null,
                                GutterIconRenderer.Alignment.LEFT, () -> "");
  }

  @Nullable
  private static VirtualFile resolveKnownFile(@NotNull PsiElement element, @NotNull String name) {
    final PsiFile psiFile = element.getContainingFile();
    if (psiFile == null) return null;

    final List<VirtualFile> resolvedFiles = resolveTopLevelLibraryFiles(psiFile, name);
    return findMatchingKnownFile(resolvedFiles, name);
  }

  @NotNull
  private static List<VirtualFile> resolveTopLevelLibraryFiles(@NotNull PsiFile psiFile, @NotNull String name) {
    final Project project = psiFile.getProject();
    if (DumbService.isDumb(project)) {
      return Collections.emptyList();
    }

    final Map<String, List<VirtualFile>> cache = CachedValuesManager.getCachedValue(psiFile, RESOLVED_LIBRARIES_CACHE_KEY, () ->
      CachedValueProvider.Result.create(
        new ConcurrentHashMap<>(),
        PsiModificationTracker.MODIFICATION_COUNT,
        ProjectRootManager.getInstance(project),
        DumbService.getInstance(project).getModificationTracker()
      )
    );

    return cache.computeIfAbsent(name, className -> {
      final List<DartComponentName> componentNames = resolveTopLevelDeclarations(psiFile, project, className);
      if (componentNames.isEmpty()) {
        return Collections.emptyList();
      }

      final PsiFile targetFile = componentNames.get(0).getContainingFile();
      if (targetFile == null) {
        return Collections.emptyList();
      }

      final LinkedHashSet<VirtualFile> result = new LinkedHashSet<>();
      final VirtualFile declaringFile = DartResolveUtil.getRealVirtualFile(targetFile);
      if (declaringFile != null) {
        result.add(declaringFile);
      }
      result.addAll(DartResolveUtil.findLibrary(targetFile));
      return List.copyOf(result);
    });
  }

  @NotNull
  private static List<DartComponentName> resolveTopLevelDeclarations(@NotNull PsiFile psiFile,
                                                                     @NotNull Project project,
                                                                     @NotNull String className) {
    final List<DartComponentName> componentNames = new ArrayList<>();
    final DartResolveProcessor processor = new DartResolveProcessor(componentNames, className);
    psiFile.processDeclarations(processor, ResolveState.initial(), null, psiFile);
    if (!componentNames.isEmpty()) {
      return componentNames;
    }

    final List<VirtualFile> contextLibraries = DartResolveUtil.findLibrary(psiFile);
    if (contextLibraries.isEmpty()) {
      return componentNames;
    }

    final VirtualFile psiVirtualFile = DartResolveUtil.getRealVirtualFile(psiFile);
    final PsiManager psiManager = PsiManager.getInstance(project);
    for (VirtualFile libraryFile : contextLibraries) {
      ProgressManager.checkCanceled();
      if (libraryFile != null && !libraryFile.equals(psiVirtualFile)) {
        final PsiFile libraryPsiFile = psiManager.findFile(libraryFile);
        if (libraryPsiFile != null) {
          libraryPsiFile.processDeclarations(processor, ResolveState.initial(), null, libraryPsiFile);
          if (!componentNames.isEmpty()) {
            return componentNames;
          }
        }
      }
    }

    DartResolveUtil.processTopLevelDeclarations(psiFile, processor, contextLibraries, className);
    return componentNames;
  }

  @Nullable
  private static VirtualFile findMatchingKnownFile(@NotNull List<VirtualFile> libraryFiles, @NotNull String name) {
    final Set<String> knownPaths = KnownPaths.get(name);
    if (knownPaths == null) return null;

    for (VirtualFile file : libraryFiles) {
      ProgressManager.checkCanceled();
      if (file == null || !file.isValid()) continue;
      final VirtualFile dir = file.getParent();
      if (dir == null) continue;

      final String filePath = file.getPath();
      final String dirPath = dir.getPath();
      final String trimmedPath = trimToLibDirectory(dirPath);
      if (knownPaths.contains(filePath) || knownPaths.contains(dirPath) || knownPaths.contains(trimmedPath)) {
        return file;
      }
      for (String knownPath : knownPaths) {
        ProgressManager.checkCanceled();
        if (knownPath != null && matchesKnownPath(dirPath, trimmedPath, knownPath)) {
          return file;
        }
      }
    }
    return null;
  }

  @NotNull
  private static String trimToLibDirectory(@NotNull String dirPath) {
    if (dirPath.endsWith("/lib")) {
      return dirPath;
    }
    final int index = dirPath.lastIndexOf("/lib/");
    return index >= 0 ? dirPath.substring(0, index + 4) : dirPath;
  }

  private static boolean matchesKnownPath(@NotNull String dirPath,
                                          @NotNull String trimmedPath,
                                          @NotNull String knownPath) {
    final String suffix = knownPath.startsWith("/") ? knownPath : "/" + knownPath;
    if (dirPath.endsWith(suffix) || trimmedPath.endsWith(suffix)) {
      return true;
    }
    return trimmedPath.endsWith("/lib") && knownPath.startsWith(trimmedPath + "/");
  }

  @Nullable
  private IconInfo findDefinition(@NotNull String className, @NotNull String iconName, @NotNull Project project, @NotNull String path) {
    final VirtualFile virtualFile = LocalFileSystem.getInstance().findFileByPath(path);
    return virtualFile == null ? null : findDefinition(iconName, project, virtualFile);
  }

  @Nullable
  private IconInfo findDefinition(@NotNull String iconName, @NotNull Project project, @NotNull VirtualFile virtualFile) {
    final PsiFile psiFile = PsiManager.getInstance(project).findFile(virtualFile);
    if (psiFile == null) {
      return null;
    }
    final IconInfoVisitor visitor = new IconInfoVisitor(iconName);
    psiFile.accept(visitor);
    return visitor.info;
  }

  @Nullable
  private Icon findIconFromDef(@NotNull IconInfo iconDef, @NotNull VirtualFile virtualFile) {
    VirtualFile parent = virtualFile;
    while (parent != null && !parent.getName().equals("lib")) {
      parent = parent.getParent();
    }
    if (parent != null) parent = parent.getParent(); // We have to search the entire project.
    if (parent == null) {
      return null;
    }
    final List<VirtualFile> ttfFiles = new ArrayList<>();
    VfsUtilCore.visitChildrenRecursively(parent, new VirtualFileVisitor<Void>() {
      @Override
      public boolean visitFile(@NotNull VirtualFile file) {
        final String ext = file.getExtension();
        if ("ttf".equals(ext)) {
          ttfFiles.add(file);
          return false;
        }
        else {
          return super.visitFile(file);
        }
      }
    });
    double match = -1;
    final String family = iconDef.familyName;
    VirtualFile bestFileMatch = null;
    if (family != null) {
      for (VirtualFile file : ttfFiles) {
        assert file != null;
        final double n = findPattern(file.getNameWithoutExtension(), family);
        if (n > match) {
          match = n;
          bestFileMatch = file;
        }
      }
    } // If the family is null we could do a search for font files named similar to the package.
    if (bestFileMatch != null) {
      final IconPreviewGenerator generator = new IconPreviewGenerator(bestFileMatch.getPath());
      final Icon icon = generator.convert(iconDef.codepoint);
      if (icon != null) return icon;
    }
    for (VirtualFile file : ttfFiles) {
      assert file != null;
      final IconPreviewGenerator generator = new IconPreviewGenerator(file.getPath());
      final Icon icon = generator.convert(iconDef.codepoint);
      if (icon != null) return icon;
    }
    return null;
  }

  public double findPattern(@NotNull String t, @NotNull String p) {
    // Delegates to our in-tree implementation rather than info.debatty.java.stringsimilarity.JaroWinkler,
    // which is no longer exposed on the platform classpath in Android Studio 2026.2+ (see StringUtils).
    return StringUtils.jaroWinklerSimilarity(t, p);
  }

  record IconInfo(@NotNull String className, @NotNull String iconName, @Nullable String familyName, @NotNull String codepoint) {
  }

  static class IconInfoVisitor extends DartRecursiveVisitor {
    final HashMap<String, String> staticVars = new HashMap<>();
    final String iconName;
    IconInfo info;

    IconInfoVisitor(String iconName) {
      this.iconName = iconName;
    }

    @Nullable
    private String findFamilyName(@Nullable PsiElement expression, @Nullable DartType type) {
      if (expression == null && type != null) {
        LOG.info("Check superclass constructor for font family: " + type.getName());
        return null; // TODO Check superclass of <type> for a constructor that includes the family.
      }
      else if (expression instanceof DartStringLiteralExpression) {
        //noinspection ConstantConditions
        final Pair<String, TextRange> pair = DartPsiImplUtil.getUnquotedDartStringAndItsRange(expression.getText().trim());
        return pair.first;
      }
      else {
        if (expression != null) {
          assert expression.getNode() != null;
          if (expression.getNode().getElementType() == DartTokenTypes.REFERENCE_EXPRESSION) {
            assert expression.getText() != null;
            final Pair<String, TextRange> pair = DartPsiImplUtil.getUnquotedDartStringAndItsRange(expression.getText().trim());
            final String varName = pair.first;
            return staticVars.get(varName);
          }
        }
      }
      return null;
    }

    @Override
    public void visitVarAccessDeclaration(@NotNull DartVarAccessDeclaration o) {
      if (Objects.requireNonNull(o.getComponentName().getText()).trim().equals(iconName)) {
        assert o.getParent() != null;
        final DartVarInit init = (DartVarInit)o.getParent().getLastChild();
        assert init != null;
        final DartExpression expression = init.getExpression();
        String className = null;
        DartArguments arguments = null;
        DartType type = null;
        if (expression instanceof DartNewExpression newExpr) {
          type = newExpr.getType();
          if (type != null) {
            className = type.getText();
            arguments = newExpr.getArguments();
          }
        }
        else if (expression instanceof DartCallExpression) {
          // The Dart parser sometimes generates a call expression where we expect a new expression.
          final DartCallExpressionImpl callExpr = (DartCallExpressionImpl)expression;
          arguments = callExpr.getArguments();
          className = callExpr.getExpression().getText();
        }
        if (KnownPaths.containsKey(className)) {
          if (arguments != null) {
            final DartArgumentList argumentList = arguments.getArgumentList();
            if (argumentList != null) {
              final List<DartExpression> list = argumentList.getExpressionList();
              if (!list.isEmpty()) {
                final DartExpression dartExpression = list.get(0);
                assert dartExpression != null;
                final String codepoint = dartExpression.getText();
                final PsiElement family = getNamedArgumentExpression(arguments, "fontFamily");
                final String familyName = findFamilyName(family, type);
                assert className != null;
                assert codepoint != null;
                info = new IconInfo(className, iconName, familyName, codepoint);
              }
            }
          }
        }
      }
      else {
        final PsiElement firstChild = o.getFirstChild();
        assert firstChild != null;
        assert firstChild.getText() != null;
        if (firstChild.getText().trim().equals("static")) {
          // Fortunately, in all packages checked so far, static variables defining font family and
          // package names appear at the beginning of the file. So this simple visitor works, but it
          // will fail if the static variables are defined at the end of the file.
          final String varName = Objects.requireNonNull(o.getComponentName().getText()).trim();
          assert o.getParent() != null;
          final DartVarInit init = (DartVarInit)o.getParent().getLastChild();
          assert init != null;
          final DartExpression expression = init.getExpression();
          if (expression instanceof DartStringLiteralExpression) {
            assert expression.getText() != null;
            final Pair<String, TextRange> pair = DartPsiImplUtil.getUnquotedDartStringAndItsRange(expression.getText());
            staticVars.put(varName, pair.first);
          }
        }
      }
    }
  }

  //@Deprecated // This might be useful if we eliminate the preference pane that defines packages to analyze.
  //static class YamlAssetMapVisitor extends YamlRecursivePsiElementVisitor {
  //  final HashMap<String, String> assetMap = new HashMap<>();
  //  final List<String> iconClassNames = new ArrayList<>();
  //
  //  @Override
  //  public void visitCompoundValue(@NotNull YAMLCompoundValue compoundValue) {
  //    final PsiElement[] children = compoundValue.getChildren();
  //    if (children.length == 2 && Objects.requireNonNull(children[0].getFirstChild()).textMatches("asset")) {
  //      assert children[0].getLastChild() != null;
  //      final String fontFilePath = children[0].getLastChild().getText();
  //      assert children[1] != null;
  //      assert children[1].getLastChild() != null;
  //      final String className = children[1].getLastChild().getText();
  //      iconClassNames.add(className);
  //      assetMap.put(className, fontFilePath);
  //    }
  //    else {
  //      super.visitCompoundValue(compoundValue);
  //    }
  //  }
  //
  //  @Override
  //  public void visitKeyValue(@NotNull YAMLKeyValue keyValue) {
  //    if (keyValue.getKeyText().equals("icons")) {
  //      iconClassNames.add(keyValue.getValueText());
  //    }
  //    else {
  //      super.visitKeyValue(keyValue);
  //    }
  //  }
  //}
}
