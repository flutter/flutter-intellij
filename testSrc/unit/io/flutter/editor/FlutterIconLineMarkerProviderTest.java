/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.editor;

import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.impl.source.tree.LeafPsiElement;
import com.intellij.testFramework.IndexingTestUtil;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.flutter.sdk.FlutterSdk;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;

public class FlutterIconLineMarkerProviderTest extends BasePlatformTestCase {

  private static final Path TEST_TTF = Path.of("testData/utils/CupertinoIcons.ttf");

  private FlutterIconLineMarkerProvider provider;
  private FlutterSdk flutterSdk;
  private File tempRoot;
  private File appDir;
  private File customIconsDeclFile;
  private int fileCounter;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    FlutterIconLineMarkerProvider.initialize();
    provider = new FlutterIconLineMarkerProvider();
    fileCounter = 0;

    tempRoot = FileUtil.createTempDirectory("flutter_icon_marker_test", null);
    Disposer.register(getTestRootDisposable(), () -> FileUtil.delete(tempRoot));

    final File sdkDir = createFakeFlutterSdk(new File(tempRoot, "flutter_sdk"));
    final File customPkgDir = createFakeCustomIconPackage(new File(tempRoot, "custom_icons"));
    appDir = createFakeApp(new File(tempRoot, "app"), new File(sdkDir, "packages/flutter"), customPkgDir);

    final VirtualFile rootVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(tempRoot);
    assertNotNull(rootVf);
    VfsUtil.markDirtyAndRefresh(false, true, true, rootVf);

    final VirtualFile flutterLibVf =
      LocalFileSystem.getInstance().findFileByIoFile(new File(sdkDir, "packages/flutter/lib"));
    final VirtualFile customLibVf =
      LocalFileSystem.getInstance().findFileByIoFile(new File(customPkgDir, "lib"));
    final VirtualFile appVf = LocalFileSystem.getInstance().findFileByIoFile(appDir);
    assertNotNull(flutterLibVf);
    assertNotNull(customLibVf);
    assertNotNull(appVf);

    // Mirror a real Flutter project: the app is a content root (not necessarily a Java source root),
    // and external packages (flutter, custom_icons) live in the module's Dart Packages library.
    PsiTestUtil.addContentRoot(getModule(), appVf);
    Disposer.register(getTestRootDisposable(), () -> PsiTestUtil.removeContentEntry(getModule(), appVf));
    PsiTestUtil.addLibrary(
      getTestRootDisposable(),
      getModule(),
      "Dart Packages",
      tempRoot.getPath(),
      "flutter_sdk/packages/flutter/lib",
      "custom_icons/lib"
    );
    IndexingTestUtil.waitUntilIndexesAreReady(getProject());

    flutterSdk = FlutterSdk.forPath(sdkDir.getPath());
    assertNotNull("Fake Flutter SDK was not recognized", flutterSdk);
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      FlutterIconLineMarkerProvider.initialize();
    }
    finally {
      super.tearDown();
    }
  }

  @NotNull
  private File createFakeFlutterSdk(@NotNull File sdkDir) throws IOException {
    writeFile(new File(sdkDir, "packages/flutter/pubspec.yaml"), "name: flutter\n");
    writeFile(new File(sdkDir, "bin/flutter"), "");
    assertTrue(new File(sdkDir, "bin/cache/dart-sdk/lib").mkdirs());

    final File materialFont = new File(sdkDir, "bin/cache/artifacts/material_fonts/MaterialIcons-Regular.otf");
    assertTrue(materialFont.getParentFile().mkdirs());
    Files.copy(TEST_TTF, materialFont.toPath());

    writeFile(new File(sdkDir, "packages/flutter/lib/material.dart"), """
      export 'src/material/icons.dart';
      export 'widgets.dart';
      """);
    writeFile(new File(sdkDir, "packages/flutter/lib/src/material/icons.dart"), """
      import '../widgets/icon_data.dart';
      abstract final class Icons {
        static const IconData add = IconData(0xe047, fontFamily: 'MaterialIcons');
      }
      """);
    writeFile(new File(sdkDir, "packages/flutter/lib/widgets.dart"), """
      export 'src/widgets/icon_data.dart';
      """);
    writeFile(new File(sdkDir, "packages/flutter/lib/src/widgets/icon_data.dart"), """
      class IconData {
        const IconData(int codePoint, {String? fontFamily, String? fontPackage});
      }
      """);
    writeFile(new File(sdkDir, "packages/flutter/lib/cupertino.dart"), """
      export 'src/cupertino/icons.dart';
      export 'widgets.dart';
      """);
    writeFile(new File(sdkDir, "packages/flutter/lib/src/cupertino/icons.dart"), """
      import '../widgets/icon_data.dart';
      abstract final class CupertinoIcons {
        static const IconData book = IconData(0xf3e7, fontFamily: 'CupertinoIcons');
      }
      """);
    return sdkDir;
  }

  @NotNull
  private File createFakeCustomIconPackage(@NotNull File pkgDir) throws IOException {
    writeFile(new File(pkgDir, "pubspec.yaml"), "name: custom_icons\n");
    writeFile(new File(pkgDir, "lib/custom_icons.dart"), """
      export 'src/my_custom_icons.dart';
      """);
    customIconsDeclFile = new File(pkgDir, "lib/src/my_custom_icons.dart");
    writeFile(customIconsDeclFile, """
      import 'package:flutter/widgets.dart';
      class MyCustomIcons {
        static const String _kFontFam = 'CustomIcons';
        static const IconData star = IconData(0xf489, fontFamily: _kFontFam);
      }
      """);
    final File fontFile = new File(pkgDir, "fonts/CustomIcons.ttf");
    assertTrue(fontFile.getParentFile().mkdirs());
    Files.copy(TEST_TTF, fontFile.toPath());
    return pkgDir;
  }

  @NotNull
  private File createFakeApp(@NotNull File dir, @NotNull File flutterPkgDir, @NotNull File customPkgDir) throws IOException {
    writeFile(new File(dir, "pubspec.yaml"), """
      name: test_app
      dependencies:
        flutter:
          sdk: flutter
        custom_icons:
          path: ../custom_icons
      """);
    final String packageConfig = """
      {
        "configVersion": 2,
        "packages": [
          {
            "name": "flutter",
            "rootUri": "../../flutter_sdk/packages/flutter",
            "packageUri": "lib/"
          },
          {
            "name": "custom_icons",
            "rootUri": "../../custom_icons",
            "packageUri": "lib/"
          },
          {
            "name": "test_app",
            "rootUri": "../",
            "packageUri": "lib/"
          }
        ]
      }
      """;
    writeFile(new File(dir, ".dart_tool/package_config.json"), packageConfig);
    return dir;
  }

  private static void writeFile(@NotNull File file, @NotNull String content) throws IOException {
    final File parent = file.getParentFile();
    if (parent != null && !parent.exists()) {
      assertTrue(parent.mkdirs());
    }
    Files.writeString(file.toPath(), content, StandardCharsets.UTF_8);
  }

  @NotNull
  private PsiFile addAppDartFile(@NotNull String relativePath, @NotNull String content) throws IOException {
    final File ioFile = new File(appDir, relativePath);
    writeFile(ioFile, content);
    final VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ioFile);
    assertNotNull("Could not find virtual file for " + ioFile, vf);
    VfsUtil.markDirtyAndRefresh(false, false, false, vf);
    IndexingTestUtil.waitUntilIndexesAreReady(getProject());
    final PsiFile psiFile = PsiManager.getInstance(getProject()).findFile(vf);
    assertNotNull("Could not find PSI file for " + ioFile, psiFile);
    return psiFile;
  }

  @NotNull
  private PsiFile addUniqueAppDartFile(@NotNull String content) throws IOException {
    return addAppDartFile("lib/case_" + (++fileCounter) + ".dart", content);
  }

  @NotNull
  private PsiElement findIdentifier(@NotNull PsiFile file, @NotNull String snippet, @NotNull String identifier) {
    final String text = file.getText();
    final int snippetOffset = text.indexOf(snippet);
    assertTrue("Snippet not found: " + snippet, snippetOffset >= 0);
    final int idOffset = snippetOffset + snippet.indexOf(identifier);
    final PsiElement element = file.findElementAt(idOffset);
    assertNotNull("No element at offset " + idOffset, element);
    assertTrue("Expected LeafPsiElement, got " + element.getClass(), element instanceof LeafPsiElement);
    assertEquals(identifier, element.getText());
    return element;
  }

  public void testMaterialIconsResolvedViaPackageImport() throws Exception {
    final PsiFile file = addUniqueAppDartFile("""
      import 'package:flutter/material.dart';
      void main() {
        final a = Icons.add;
        final b = Icons . /* comment */ add;
        final c = Icons.notAnExistingMaterialIcon;
        final d = Icons;
      }
      """);

    final LineMarkerInfo<?> addMarker = provider.getLineMarkerInfo(findIdentifier(file, "Icons.add", "Icons"), flutterSdk);
    assertNotNull("Icons.add should produce a line marker", addMarker);
    assertNotNull(addMarker.getIcon());

    final LineMarkerInfo<?> commentMarker =
      provider.getLineMarkerInfo(findIdentifier(file, "Icons . /* comment */ add", "Icons"), flutterSdk);
    assertNotNull("Icons with whitespace/comment should produce a line marker", commentMarker);

    assertNull("Unknown icon name should not produce a line marker",
               provider.getLineMarkerInfo(findIdentifier(file, "Icons.notAnExistingMaterialIcon", "Icons"), flutterSdk));
    assertNull("Bare Icons reference without selector should not produce a line marker",
               provider.getLineMarkerInfo(findIdentifier(file, "final d = Icons;", "Icons"), flutterSdk));
  }

  public void testCupertinoIconsResolvedViaPackageImport() throws Exception {
    final PsiFile file = addUniqueAppDartFile("""
      import 'package:flutter/cupertino.dart';
      void main() {
        final a = CupertinoIcons.book;
        final b = CupertinoIcons.notAnExistingCupertinoIcon;
      }
      """);

    final LineMarkerInfo<?> bookMarker =
      provider.getLineMarkerInfo(findIdentifier(file, "CupertinoIcons.book", "CupertinoIcons"), flutterSdk);
    assertNotNull("CupertinoIcons.book should produce a line marker", bookMarker);
    assertNotNull(bookMarker.getIcon());

    assertNull("Unknown Cupertino icon should not produce a line marker",
               provider.getLineMarkerInfo(
                 findIdentifier(file, "CupertinoIcons.notAnExistingCupertinoIcon", "CupertinoIcons"), flutterSdk));
  }

  public void testIconDataCallAndConstExpressions() throws Exception {
    final PsiFile file = addUniqueAppDartFile("""
      import 'package:flutter/material.dart';
      void main() {
        final a = IconData(0xf489);
        const b = const IconData(0xf489);
        IconData? c;
        final d = holder.IconData(0xf489);
      }
      """);

    final LineMarkerInfo<?> callMarker =
      provider.getLineMarkerInfo(findIdentifier(file, "IconData(0xf489);", "IconData"), flutterSdk);
    assertNotNull("IconData(...) call should produce a line marker", callMarker);
    assertNotNull(callMarker.getIcon());

    final LineMarkerInfo<?> constMarker =
      provider.getLineMarkerInfo(findIdentifier(file, "const IconData(0xf489)", "IconData"), flutterSdk);
    assertNotNull("const IconData(...) should produce a line marker", constMarker);
    assertNotNull(constMarker.getIcon());

    assertNull("IconData type annotation should not produce a line marker",
               provider.getLineMarkerInfo(findIdentifier(file, "IconData? c;", "IconData"), flutterSdk));
    assertNull("Qualified holder.IconData(...) should not produce a line marker",
               provider.getLineMarkerInfo(findIdentifier(file, "holder.IconData(0xf489)", "IconData"), flutterSdk));
  }

  public void testUnimportedIconsReturnNull() throws Exception {
    final PsiFile file = addUniqueAppDartFile("""
      void main() {
        final a = Icons.add;
        final b = CupertinoIcons.book;
        final c = IconData(0xf489);
      }
      """);

    assertNull(provider.getLineMarkerInfo(findIdentifier(file, "Icons.add", "Icons"), flutterSdk));
    assertNull(provider.getLineMarkerInfo(findIdentifier(file, "CupertinoIcons.book", "CupertinoIcons"), flutterSdk));
    assertNull(provider.getLineMarkerInfo(findIdentifier(file, "IconData(0xf489)", "IconData"), flutterSdk));
  }

  public void testHideAndShowCombinatorsRespected() throws Exception {
    final PsiFile hiddenFile = addUniqueAppDartFile("""
      import 'package:flutter/material.dart' hide Icons;
      void main() {
        final a = Icons.add;
      }
      """);
    assertNull("Icons hidden via 'hide Icons' should not produce a line marker",
               provider.getLineMarkerInfo(findIdentifier(hiddenFile, "Icons.add", "Icons"), flutterSdk));

    final PsiFile showFile = addUniqueAppDartFile("""
      import 'package:flutter/material.dart' show IconData;
      void main() {
        final a = Icons.add;
        final b = IconData(0xf489);
      }
      """);
    assertNull("Icons excluded by 'show IconData' should not produce a line marker",
               provider.getLineMarkerInfo(findIdentifier(showFile, "Icons.add", "Icons"), flutterSdk));
    assertNotNull("IconData included by 'show IconData' should produce a line marker",
                  provider.getLineMarkerInfo(findIdentifier(showFile, "IconData(0xf489)", "IconData"), flutterSdk));
  }

  public void testShadowingAndUnrelatedIconsClassReturnNull() throws Exception {
    // Local class Icons shadows imported package:flutter/material.dart.
    final PsiFile shadowedFile = addUniqueAppDartFile("""
      import 'package:flutter/material.dart';
      class Icons {
        static const add = 1;
      }
      void main() {
        final a = Icons.add;
      }
      """);
    assertNull("Local class Icons should shadow Flutter's Icons",
               provider.getLineMarkerInfo(findIdentifier(shadowedFile, "Icons.add", "Icons"), flutterSdk));

    // Imported class Icons from an unrelated package/file should not match KnownPaths.
    addAppDartFile("lib/fake_icons.dart", """
      class Icons {
        static const add = 1;
      }
      """);
    final PsiFile unrelatedImportFile = addUniqueAppDartFile("""
      import 'fake_icons.dart';
      void main() {
        final a = Icons.add;
      }
      """);
    assertNull("Unrelated imported Icons class should not produce a line marker",
               provider.getLineMarkerInfo(findIdentifier(unrelatedImportFile, "Icons.add", "Icons"), flutterSdk));
  }

  public void testPrefixedImportReturnsNull() throws Exception {
    final PsiFile file = addUniqueAppDartFile("""
      import 'package:flutter/material.dart' as m;
      void main() {
        final a = m.Icons.add;
        final b = m.IconData(0xf489);
      }
      """);

    assertNull(provider.getLineMarkerInfo(findIdentifier(file, "m.Icons.add", "Icons"), flutterSdk));
    assertNull(provider.getLineMarkerInfo(findIdentifier(file, "m.IconData(0xf489)", "IconData"), flutterSdk));
  }

  public void testPartFileResolvesParentLibraryImports() throws Exception {
    addAppDartFile("lib/part_lib.dart", """
      import 'package:flutter/material.dart';
      part 'part_child.dart';
      """);
    final PsiFile partFile = addAppDartFile("lib/part_child.dart", """
      part of 'part_lib.dart';
      void buildIcon() {
        final a = Icons.add;
      }
      """);

    final LineMarkerInfo<?> marker =
      provider.getLineMarkerInfo(findIdentifier(partFile, "Icons.add", "Icons"), flutterSdk);
    assertNotNull("Part file should resolve Icons via its parent library's imports", marker);

    // A top-level Icons declaration in the parent library should shadow Flutter's Icons in the part file too.
    addAppDartFile("lib/shadowed_part_lib.dart", """
      import 'package:flutter/material.dart';
      part 'shadowed_part_child.dart';
      class Icons {
        static const add = 1;
      }
      """);
    final PsiFile shadowedPartFile = addAppDartFile("lib/shadowed_part_child.dart", """
      part of 'shadowed_part_lib.dart';
      void buildIcon() {
        final a = Icons.add;
      }
      """);
    assertNull("Parent library's local class Icons should shadow Flutter's Icons in part file",
               provider.getLineMarkerInfo(findIdentifier(shadowedPartFile, "Icons.add", "Icons"), flutterSdk));
  }

  public void testCustomIconFontPackageResolutionAndKnownPathsUpdates() throws Exception {
    final PsiFile importedFile = addUniqueAppDartFile("""
      import 'package:custom_icons/custom_icons.dart';
      void main() {
        final a = MyCustomIcons.star;
      }
      """);
    final PsiFile unimportedFile = addUniqueAppDartFile("""
      void main() {
        final a = MyCustomIcons.star;
      }
      """);

    final PsiElement importedId = findIdentifier(importedFile, "MyCustomIcons.star", "MyCustomIcons");
    final PsiElement unimportedId = findIdentifier(unimportedFile, "MyCustomIcons.star", "MyCustomIcons");

    // Before FontPreviewProcessor registers MyCustomIcons in KnownPaths, no marker is produced.
    assertNull(provider.getLineMarkerInfo(importedId, flutterSdk));

    // Register the custom icon declaration file in KnownPaths (as FontPreviewProcessor does).
    final VirtualFile customDeclVf = LocalFileSystem.getInstance().findFileByIoFile(customIconsDeclFile);
    assertNotNull(customDeclVf);
    FlutterIconLineMarkerProvider.KnownPaths.put(
      "MyCustomIcons",
      new HashSet<>(Collections.singleton(customDeclVf.getPath()))
    );

    final LineMarkerInfo<?> customMarker = provider.getLineMarkerInfo(importedId, flutterSdk);
    assertNotNull("Registered custom icon package should produce a line marker", customMarker);
    assertNotNull(customMarker.getIcon());

    assertNull("Unimported custom icon class should not produce a line marker",
               provider.getLineMarkerInfo(unimportedId, flutterSdk));

    // Resetting KnownPaths via initialize() must take effect immediately without stale cache hits.
    FlutterIconLineMarkerProvider.initialize();
    assertNull("Marker should disappear after KnownPaths is reset",
               provider.getLineMarkerInfo(importedId, flutterSdk));
  }

  public void testGetNameAndNonIdentifierElement() throws Exception {
    assertNotNull(provider.getName());
    final PsiFile file = addUniqueAppDartFile("""
      import 'package:flutter/material.dart';
      void main() {
        final a = Icons.add;
      }
      """);
    assertNull(provider.getLineMarkerInfo(file, flutterSdk));
  }
}
