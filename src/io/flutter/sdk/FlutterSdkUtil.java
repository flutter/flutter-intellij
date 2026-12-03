/*
 * Copyright 2016 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.sdk;

import com.google.common.annotations.VisibleForTesting;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.execution.ExecutionException;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ApplicationNamesInfo;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.util.Condition;
import com.intellij.openapi.util.Conditions;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.ArrayUtil;
import com.intellij.util.Url;
import com.intellij.util.Urls;
import com.jetbrains.lang.dart.sdk.DartSdkUpdateOption;
import io.flutter.FlutterBundle;
import io.flutter.dart.DartPlugin;
import io.flutter.pub.PubRoot;
import io.flutter.pub.PubRoots;
import io.flutter.utils.FlutterModuleUtils;
import io.flutter.utils.JsonUtils;
import io.flutter.utils.OpenApiUtils;
import io.flutter.utils.SystemUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class FlutterSdkUtil {
  /**
   * The environment variable to use to tell the flutter tool which app is driving it.
   */
  public static final String FLUTTER_HOST_ENV = "FLUTTER_HOST";

  private static final String FLUTTER_SDK_KNOWN_PATHS = "FLUTTER_SDK_KNOWN_PATHS";
  private static final String FLUTTER_SNAP_SDK_PATH = "/snap/flutter/common/flutter";

  public FlutterSdkUtil() {
  }

  /**
   * Return the environment variable value to use when shelling out to the Flutter command-line tool.
   */
  public String getFlutterHostEnvValue() {
    final String clientId = ApplicationNamesInfo.getInstance().getFullProductName().replaceAll(" ", "-");
    final String existingVar = java.lang.System.getenv(FLUTTER_HOST_ENV);
    return existingVar == null ? clientId : (existingVar + ":" + clientId);
  }

  public static void updateKnownSdkPaths(@NotNull final String newSdkPath) {
    updateKnownPaths(FLUTTER_SDK_KNOWN_PATHS, newSdkPath);
  }

  private static void updateKnownPaths(@SuppressWarnings("SameParameterValue") @NotNull final String propertyKey,
                                       @NotNull final String newPath) {
    final Set<String> allPaths = new LinkedHashSet<>();

    // Add the new value first; this ensures that it's the 'default' flutter sdk.
    allPaths.add(newPath);

    final PropertiesComponent props = PropertiesComponent.getInstance();

    // Add the existing known paths.
    final List<String> oldPaths = props.getList(propertyKey);
    if (oldPaths != null) {
      allPaths.addAll(oldPaths);
    }

    // Store the values back.
    if (allPaths.isEmpty()) {
      props.unsetValue(propertyKey);
    }
    else {
      props.setValues(propertyKey, ArrayUtil.toStringArray(allPaths));
    }
  }

  /**
   * Adds the current path and other known paths to the combo, most recently used first.
   */
  public static void addKnownSDKPathsToCombo(@NotNull JComboBox combo) {
    addKnownSDKPathsToCombo(combo, Conditions.alwaysFalse());
  }

  /**
   * Adds the current path and other known paths to the combo, most recently used first. The paths are looked up in the
   * background and the combo is updated later; that update is skipped if {@code expired} holds by then (for example
   * because the combo's owner was disposed).
   */
  public static void addKnownSDKPathsToCombo(@NotNull JComboBox combo, @NotNull Condition<?> expired) {
    // First, get the current path from the combo box on the EDT.
    final Object initialItem = combo.getEditor().getItem();
    final String currentPath = initialItem != null ? initialItem.toString().trim() : "";
    final Set<String> initialPaths = new LinkedHashSet<>();
    if (!currentPath.isEmpty()) {
      initialPaths.add(currentPath);
    }

    // Resolve on the EDT while combo is safe to query. Requires combo to already be showing,
    // otherwise this falls back to non-modal and the update below never runs under a dialog.
    final ModalityState modalityState = combo.isShowing()
      ? ModalityState.stateForComponent(combo)
      : ModalityState.nonModal();

    // Now, run the slow operation (finding valid SDK paths) on a background thread.
    OpenApiUtils.safeExecuteOnPooledThread(() -> {
      final String[] knownPaths = getKnownFlutterSdkPaths();
      final Set<String> validPaths = new LinkedHashSet<>();
      for (String path : knownPaths) {
        // The call to forPath() is on a background thread.
        if (FlutterSdk.forPath(path) != null) {
          validPaths.add(FileUtil.toSystemDependentName(path));
        }
      }

      // After the slow operation is complete, switch back to the EDT to update the UI.
      // Without an explicit ModalityState, invokeLater uses the non-modal default, which the platform only
      // runs once no modal dialog is open. When the wizard's dialog is already showing (e.g. the user switched
      // to Flutter from another language), the update would stay queued until the dialog closed, leaving the
      // dropdown empty. Using the combo's own modality state lets it run while that dialog is open.
      OpenApiUtils.safeInvokeLater(() -> {
        // This code runs on the EDT.
        final Object currentEditorItem = combo.getEditor().getItem();
        final String activePath = currentEditorItem != null ? currentEditorItem.toString().trim() : "";

        final Set<String> pathsToShow = new LinkedHashSet<>();
        if (!activePath.isEmpty()) {
          pathsToShow.add(activePath);
        }
        pathsToShow.addAll(initialPaths);
        pathsToShow.addAll(validPaths);

        // Update the combo box model with the new paths.
        //noinspection unchecked
        combo.setModel(new DefaultComboBoxModel<>(ArrayUtil.toStringArray(pathsToShow)));

        // Preserve active editor content or select the first item if none is selected.
        if (!activePath.isEmpty()) {
          combo.getEditor().setItem(activePath);
        }
        else if (combo.getSelectedIndex() == -1 && combo.getItemCount() > 0) {
          combo.setSelectedIndex(0);
        }
      }, modalityState, o -> isApplicationDisposed() || expired.value(null));
    });
  }

  /** What a plain {@code invokeLater} checks before it runs a queued update. */
  private static boolean isApplicationDisposed() {
    final Application application = ApplicationManager.getApplication();
    return application == null || application.isDisposed();
  }

  @NotNull
  public static String[] getKnownFlutterSdkPaths() {
    final Set<String> paths = new HashSet<>();

    // scan current projects for existing flutter sdk settings
    for (Project project : ProjectManager.getInstance().getOpenProjects()) {
      final FlutterSdk flutterSdk = FlutterSdk.getFlutterSdk(project);
      if (flutterSdk != null) {
        paths.add(flutterSdk.getHomePath());
      }
    }

    // use the list of paths they've entered in the past
    final List<String> knownPaths = PropertiesComponent.getInstance().getList(FLUTTER_SDK_KNOWN_PATHS);
    if (knownPaths != null) {
      paths.addAll(knownPaths);
    }

    // search the user's path
    final String fromUserPath = locateSdkFromPath();
    if (fromUserPath != null) {
      paths.add(fromUserPath);
    }

    // Add the snap SDK path if it exists; note that this path is standard on all Linux platforms.
    final File snapSdkPath = new File(System.getenv("HOME") + FLUTTER_SNAP_SDK_PATH);
    if (snapSdkPath.exists()) {
      paths.add(snapSdkPath.getAbsolutePath());
    }

    return paths.toArray(new String[0]);
  }

  @NotNull
  public static String pathToFlutterTool(@NotNull String sdkPath) throws ExecutionException {
    final String path = findDescendant(sdkPath, "/bin/" + flutterScriptName());
    if (path == null) {
      throw new ExecutionException("Flutter SDK is not configured");
    }
    return path;
  }

  @NotNull
  public static String flutterScriptName() {
    return SystemInfo.isWindows ? "flutter.bat" : "flutter";
  }

  /**
   * Returns the path to the Dart SDK within a Flutter SDK, or null if it doesn't exist.
   */
  @Nullable
  public static String pathToDartSdk(@NotNull String flutterSdkPath) {
    return findDescendant(flutterSdkPath, "/bin/cache/dart-sdk");
  }

  @Nullable
  private static String findDescendant(@NotNull String flutterSdkPath, @NotNull String path) {
    final VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByPath(flutterSdkPath + path);
    if (file == null || !file.exists()) {
      return null;
    }
    return file.getPath();
  }

  public static boolean isFlutterSdkHome(@NotNull final String path) {
    final File flutterPubspecFile = new File(path + "/packages/flutter/pubspec.yaml");
    final File flutterToolFile = new File(path + "/bin/flutter");
    final File dartLibFolder = new File(path + "/bin/cache/dart-sdk/lib");
    return flutterPubspecFile.isFile() && flutterToolFile.isFile() && dartLibFolder.isDirectory();
  }

  private static boolean isFlutterSdkHomeWithoutDartSdk(@NotNull final String path) {
    final File flutterPubspecFile = new File(path + "/packages/flutter/pubspec.yaml");
    final File flutterToolFile = new File(path + "/bin/flutter");
    final File dartLibFolder = new File(path + "/bin/cache/dart-sdk/lib");
    return flutterPubspecFile.isFile() && flutterToolFile.isFile() && !dartLibFolder.isDirectory();
  }
  
  public static boolean hasFlutterModules(@NotNull Project project) {
    return FlutterModuleUtils.hasFlutterModule(project);
  }

  @Nullable
  public static String getErrorMessageIfWrongSdkRootPath(final @NotNull String sdkRootPath) {
    if (sdkRootPath.isEmpty()) {
      return null;
    }

    final File sdkRoot = new File(sdkRootPath);
    if (!sdkRoot.isDirectory()) return FlutterBundle.message("error.folder.specified.as.sdk.not.exists");

    if (isFlutterSdkHomeWithoutDartSdk(sdkRootPath)) return FlutterBundle.message("error.flutter.sdk.without.dart.sdk");
    if (!isFlutterSdkHome(sdkRootPath)) return FlutterBundle.message("error.sdk.not.found.in.specified.location");

    return null;
  }

  public static void setFlutterSdkPath(@NotNull final Project project, @NotNull final String flutterSdkPath) {
    // In reality this method sets Dart SDK (that is inside the Flutter SDK).
    final String dartSdk = flutterSdkPath + "/bin/cache/dart-sdk";
    OpenApiUtils.safeRunWriteAction(() -> DartPlugin.ensureDartSdkConfigured(project, dartSdk));

    // Checking for updates doesn't make sense since the channels don't correspond to Flutter...
    DartSdkUpdateOption.setDartSdkUpdateOption(DartSdkUpdateOption.DoNotCheck);

    // Update the list of known sdk paths.
    FlutterSdkUtil.updateKnownSdkPaths(flutterSdkPath);

    // Fire events for a Flutter SDK change, which updates the UI.
    FlutterSdkManager.getInstance(project).checkForFlutterSdkChange();
  }

  // TODO(devoncarew): The Dart plugin supports specifying individual modules in the settings page.

  /**
   * Enable Dart support for the given project.
   */
  public static void enableDartSdk(@NotNull final Project project) {
    for (Module module : OpenApiUtils.getModules(project)) {
      if (!PubRoots.forModule(module).isEmpty()) {
        DartPlugin.enableDartSdk(module);
      }
    }
  }

  /**
   * Parse packages meta-data file and infer the location of the Flutter SDK from that.
   */
  @Nullable
  public static String guessFlutterSdkFromPackagesFile(@NotNull Module module) {
    // First, look for .dart_tool/package_config.json
    final JsonArray packages = getPackagesFromPackageConfig(PubRoots.forModule(module));
    for (int i = 0; i < packages.size(); i++) {
      final JsonObject pack = packages.get(i).getAsJsonObject();
      if ("flutter".equals(JsonUtils.getStringMember(pack, "name"))) {
        final String uri = JsonUtils.getStringMember(pack, "rootUri");
        if (uri == null) {
          continue;
        }
        final String path = extractSdkPathFromUri(uri, false);
        if (path == null) {
          continue;
        }
        return path;
      }
    }

    return null;
  }

  @Nullable
  public static String getPathToCupertinoIconsPackage(@NotNull Project project) {
    //noinspection ConstantConditions
    if (ApplicationManager.getApplication().isUnitTestMode()) {
      // TODO(messick): Configure the test framework to have proper pub data so we don't need this.
      return "testData/sdk";
    }
    final JsonArray packages = getPackagesFromPackageConfig(PubRoots.forProject(project));
    for (int i = 0; i < packages.size(); i++) {
      final JsonObject pack = packages.get(i).getAsJsonObject();
      if ("cupertino_icons".equals(JsonUtils.getStringMember(pack, "name"))) {
        final String uri = JsonUtils.getStringMember(pack, "rootUri");
        if (uri == null) {
          continue;
        }
        try {
          return new URI(uri).getPath();
        }
        catch (URISyntaxException ignored) {
        }
      }
    }
    return null;
  }

  private static JsonArray getPackagesFromPackageConfig(@NotNull List<PubRoot> pubRoots) {
    final JsonArray entries = new JsonArray();
    for (PubRoot pubRoot : pubRoots) {
      final VirtualFile configFile = pubRoot.getPackageConfigFile();
      if (configFile == null) {
        continue;
      }
      // parse it
      try {
        final String contents = new String(configFile.contentsToByteArray(true /* cache contents */));
        final JsonElement element = JsonParser.parseString(contents);
        if (element == null) {
          continue;
        }
        final JsonObject json = element.getAsJsonObject();
        if (JsonUtils.getIntMember(json, "configVersion") < 2) continue;
        final JsonArray packages = json.getAsJsonArray("packages");
        if (packages == null || packages.isEmpty()) {
          continue;
        }
        entries.addAll(packages);
      }
      catch (IOException ignored) {
      }
    }
    return entries;
  }

  @VisibleForTesting
  public static String parseFlutterSdkPath(String packagesFileContent) {
    for (String line : packagesFileContent.split("\n")) {
      // flutter:file:///Users/.../flutter/packages/flutter/lib/
      line = line.trim();

      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }

      final String flutterPrefix = "flutter:";
      if (line.startsWith(flutterPrefix)) {
        final String urlString = line.substring(flutterPrefix.length());
        final String path = extractSdkPathFromUri(urlString, true);
        if (path == null) {
          continue;
        }
        return path;
      }
    }
    return null;
  }

  private static String extractSdkPathFromUri(String urlString, boolean isLibIncluded) {
    if (urlString.startsWith("file:")) {
      final Url url = Urls.parseEncoded(urlString);
      if (url == null) {
        return null;
      }
      final String path = url.getPath();
      // go up three levels for .packages or two for .dart_tool/package_config.json
      File file = new File(url.getPath());
      file = file.getParentFile().getParentFile();
      if (isLibIncluded) {
        file = file.getParentFile();
      }
      return file.getPath();
    }
    return null;
  }

  /**
   * Locate the Flutter SDK using the user's PATH.
   */
  @Nullable
  public static String locateSdkFromPath() {
    final String flutterBinPath = SystemUtils.which("flutter");
    if (flutterBinPath == null) {
      return null;
    }

    final File flutterBinFile = new File(flutterBinPath);
    return flutterBinFile.getParentFile().getParentFile().getPath();
  }
}
