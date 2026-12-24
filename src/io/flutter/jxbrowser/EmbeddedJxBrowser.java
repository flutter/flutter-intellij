/*
 * Copyright 2020 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.jxbrowser;

import com.google.common.annotations.VisibleForTesting;
import com.intellij.ide.ui.UISettingsUtils;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.serviceContainer.NonInjectable;
import com.intellij.ui.content.ContentManager;
import com.intellij.util.SmartList;
import com.teamdev.jxbrowser.browser.Browser;
import com.teamdev.jxbrowser.browser.UnsupportedRenderingModeException;
import com.teamdev.jxbrowser.browser.callback.AlertCallback;
import com.teamdev.jxbrowser.browser.callback.ConfirmCallback;
import com.teamdev.jxbrowser.browser.callback.input.PressKeyCallback;
import com.teamdev.jxbrowser.browser.event.ConsoleMessageReceived;
import com.teamdev.jxbrowser.engine.Engine;
import com.teamdev.jxbrowser.js.ConsoleMessage;
import com.teamdev.jxbrowser.permission.PermissionType;
import com.teamdev.jxbrowser.permission.callback.RequestPermissionCallback;
import com.teamdev.jxbrowser.ui.KeyCode;
import com.teamdev.jxbrowser.ui.event.KeyPressed;
import com.teamdev.jxbrowser.view.swing.BrowserView;
import com.teamdev.jxbrowser.view.swing.callback.DefaultAlertCallback;
import com.teamdev.jxbrowser.view.swing.callback.DefaultConfirmCallback;
import com.teamdev.jxbrowser.zoom.Zoom;
import com.teamdev.jxbrowser.zoom.ZoomLevel;
import io.flutter.analytics.Analytics;
import io.flutter.analytics.AnalyticsConstants;
import io.flutter.logging.PluginLogger;
import io.flutter.settings.FlutterSettings;
import io.flutter.utils.AsyncUtils;
import io.flutter.utils.JxBrowserUtils;
import io.flutter.utils.LabelInput;
import io.flutter.utils.OpenApiUtils;
import io.flutter.utils.ZoomLevelSelector;
import io.flutter.view.EmbeddedBrowser;
import io.flutter.view.EmbeddedTab;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.awt.Dimension;
import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

class EmbeddedJxBrowserTab implements EmbeddedTab {
  private final Engine engine;
  private Browser browser;
  private Zoom zoom;
  private final ZoomLevelSelector zoomSelector = new ZoomLevelSelector();
  private static final @NotNull Logger LOG = PluginLogger.createLogger(EmbeddedJxBrowserTab.class);

  public EmbeddedJxBrowserTab(Engine engine) {
    this.engine = engine;

    try {
      // Support copying text in the embedded browser to the clipboard. The following was copied from:
      // https://teamdev.com/jxbrowser/docs/guides/clipboard/#necessary-permissions
      this.engine.permissions().set(RequestPermissionCallback.class, (params, tell) -> {
        var type = params.permissionType();
        if (type == PermissionType.CLIPBOARD_READ_WRITE
            || type == PermissionType.CLIPBOARD_SANITIZED_WRITE) {
          tell.grant();
        }
        else {
          tell.deny();
        }
      });

      this.browser = engine.newBrowser();
      this.zoom = this.browser.zoom();
      this.browser.settings().enableTransparentBackground();
      this.browser.on(ConsoleMessageReceived.class, event -> {
        final ConsoleMessage consoleMessage = event.consoleMessage();
        LOG.info("Browser message(" + consoleMessage.level().name() + "): " + consoleMessage.message());
      });
    }
    catch (UnsupportedRenderingModeException ex) {
      // Skip using a transparent background if an exception is thrown.
    }
    catch (Exception | Error ex) {
      PluginLogger.infoFilePath(LOG, "Exception when creating a new browser instance: " + ex.getMessage(), ex);
    }
  }

  @Override
  public void loadUrl(String url) {
    this.browser.navigation().loadUrl(url);
  }

  @Override
  public void close() {
    OpenApiUtils.safeExecuteOnPooledThread(() -> {
      try {
        this.browser.close();
      }
      catch (Exception ex) {
        PluginLogger.infoFilePath(LOG, "Exception when closing JX Browser instance: " + ex.getMessage(), ex);
      }
    });
  }

  @Override
  public void matchIdeZoom() {
    if (this.zoom != null) {
      final ZoomLevel zoomLevel = zoomSelector.getClosestZoomLevel(getIdeZoomPercent());
      this.zoom.level(zoomLevel);
    }
  }

  private int getIdeZoomPercent() {
    final UISettingsUtils uiSettingsUtils = UISettingsUtils.getInstance();
    final float ideScale = uiSettingsUtils.getCurrentIdeScale();
    return Math.round(ideScale * 100);
  }

  @Override
  public JComponent getTabComponent(ContentManager contentManager) {
    // Creating Swing component for rendering web content
    // loaded in the given Browser instance.
    final BrowserView view = BrowserView.newInstance(browser);
    view.setPreferredSize(new Dimension(contentManager.getComponent().getWidth(), contentManager.getComponent().getHeight()));

    // DevTools may show a confirm dialog to use a fallback version.
    browser.set(ConfirmCallback.class, new DefaultConfirmCallback(view));
    browser.set(AlertCallback.class, new DefaultAlertCallback(view));

    // This is for pulling up Chrome inspector for debugging purposes.
    browser.set(PressKeyCallback.class, params -> {
      KeyPressed keyEvent = params.event();
      boolean keyCodeC = keyEvent.keyCode() == KeyCode.KEY_CODE_J;
      boolean controlDown = keyEvent.keyModifiers().isControlDown();
      if (controlDown && keyCodeC) {
        browser.devTools().show();
      }
      return PressKeyCallback.Response.proceed();
    });

    return view;
  }
}

public class EmbeddedJxBrowser extends EmbeddedBrowser {
  private static final @NotNull Logger LOG = PluginLogger.createLogger(JxBrowserManager.class);
  private static final String INSTALLATION_IN_PROGRESS_LABEL = "Installing JxBrowser...";
  private static final String INSTALLATION_TIMED_OUT_LABEL =
    "Waiting for JxBrowser installation timed out. Restart your IDE to try again.";
  private static final String INSTALLATION_WAIT_FAILED = "The JxBrowser installation failed unexpectedly. Restart your IDE to try again.";
  private static final int INSTALLATION_WAIT_LIMIT_SECONDS = 30;

  @NotNull
  private final AtomicReference<Engine> engineRef = new AtomicReference<>(null);

  private final Project project;

  private final JxBrowserManager jxBrowserManager;
  private final JxBrowserUtils jxBrowserUtils;

  @NotNull
  public static EmbeddedJxBrowser getInstance(@NotNull Project project) {
    return Objects.requireNonNull(project.getService(EmbeddedJxBrowser.class));
  }

  private EmbeddedJxBrowser(@NotNull Project project) {
    this(project, JxBrowserManager.getInstance(), new JxBrowserUtils());
  }

  @VisibleForTesting
  @NonInjectable
  EmbeddedJxBrowser(@NotNull Project project, @NotNull JxBrowserManager jxBrowserManager, @NotNull JxBrowserUtils jxBrowserUtils) {
    super(project);
    this.project = project;

    this.jxBrowserManager = jxBrowserManager;
    this.jxBrowserUtils = jxBrowserUtils;
    final JxBrowserStatus jxBrowserStatus = jxBrowserManager.getStatus();

    if (jxBrowserStatus.equals(JxBrowserStatus.NOT_INSTALLED) || jxBrowserStatus.equals(JxBrowserStatus.INSTALLATION_SKIPPED)) {
      jxBrowserManager.setUp(project.getName());
    }

    System.setProperty("jxbrowser.force.dpi.awareness", "1.0");
    System.setProperty("jxbrowser.logging.level", "DEBUG");
    System.setProperty("jxbrowser.logging.file", PathManager.getLogPath() + File.separatorChar + "jxbrowser.log");
    if (FlutterSettings.getInstance().isVerboseLogging()) {
      System.setProperty("jxbrowser.logging.level", "ALL");
    }

    JxBrowserManager.installation.thenAccept((JxBrowserStatus status) -> {
      if (Objects.equals(status, JxBrowserStatus.INSTALLED)) {
        engineRef.compareAndSet(null, EmbeddedBrowserEngine.getInstance().getEngine());
      }
    });
  }

  @Override
  public @NotNull Logger logger() {
    return LOG;
  }

  @Override
  protected @NotNull String analyticsEngine() {
    return AnalyticsConstants.ENGINE_JXBROWSER;
  }

  @Override
  public @Nullable EmbeddedTab openEmbeddedTab(@NotNull ContentManager contentManager) {
    manageJxBrowserDownload(contentManager);
    // Do NOT initialize the JxBrowser Engine on the EDT.
    // Historically, we tried to 'fallback' and construct the Engine here when it's null:
    //   engineRef.compareAndSet(null, EmbeddedBrowserEngine.getInstance().getEngine());
    // That path synchronously triggers Engine.newInstance(...) which blocks (CountDownLatch.await)
    // and can freeze the Event Dispatch Thread (see #8394).
    //
    // Proceed only when the engine has been initialized by the async installation callback.
    final Engine engine = engineRef.get();
    if (engine == null) {
      // Show an "installation in progress" UX instead of attempting synchronous engine creation.
      handleJxBrowserInstallationInProgress(contentManager);
      return null;
    }
    return new EmbeddedJxBrowserTab(engine);
  }

  private @NotNull String jxBrowserErrorMessage() {
    final String defaultError = "JX Browser engine failed to start";
    if (jxBrowserManager == null) {
      return defaultError;
    }
    switch (jxBrowserManager.getStatus()) {
      case NOT_INSTALLED:
        return "JX Browser is not installed";
      case INSTALLATION_IN_PROGRESS:
        return "JX Browser installation in progress";
      case INSTALLATION_SKIPPED:
        return "JX Browser installation skipped";
      case INSTALLATION_FAILED:
        final InstallationFailedReason failedReason = jxBrowserManager.getLatestFailureReason();
        final @Nullable String errorFromFailedMessage = jxBrowserErrorFromFailedReason(failedReason);
        return errorFromFailedMessage != null ? errorFromFailedMessage : defaultError;
      default:
        return defaultError;
    }
  }

  private @Nullable String jxBrowserErrorFromFailedReason(@Nullable InstallationFailedReason failedReason) {
    if (failedReason == null) return null;
    final FailureType failureType = failedReason.failureType;
    return switch (failureType) {
      case SYSTEM_INCOMPATIBLE -> "System is incompatible with JX Browser";
      case FILE_DOWNLOAD_FAILED -> "JX Browser file download failed";
      case MISSING_KEY -> "JX Browser license key is missing";
      case DIRECTORY_CREATION_FAILED -> "JX Browser directory creation failed";
      case MISSING_PLATFORM_FILES -> "JX Browser platform files are missing";
      case CLASS_LOAD_FAILED -> "JX Browser class load failed";
      case CLASS_NOT_FOUND -> "JX Browser class not found";
    };
  }

  private void manageJxBrowserDownload(@NotNull ContentManager contentManager) {
    final JxBrowserStatus jxBrowserStatus = jxBrowserManager.getStatus();

    if (jxBrowserStatus.equals(JxBrowserStatus.INSTALLED)) {
      return;
    }
    else if (jxBrowserStatus.equals(JxBrowserStatus.INSTALLATION_IN_PROGRESS)) {
      handleJxBrowserInstallationInProgress(contentManager);
    }
    else if (jxBrowserStatus.equals(JxBrowserStatus.INSTALLATION_FAILED)) {
      handleJxBrowserInstallationFailed(contentManager);
    }
    else if (jxBrowserStatus.equals(JxBrowserStatus.NOT_INSTALLED) || jxBrowserStatus.equals(JxBrowserStatus.INSTALLATION_SKIPPED)) {
      jxBrowserManager.setUp(project.getName());
      handleJxBrowserInstallationInProgress(contentManager);
    }
  }

  protected void handleJxBrowserInstallationInProgress(ContentManager contentManager) {
    showMessageWithUrlLink(INSTALLATION_IN_PROGRESS_LABEL, contentManager);

    if (jxBrowserManager.getStatus().equals(JxBrowserStatus.INSTALLED)) {
      return;
    }
    else {
      waitForJxBrowserInstallation(contentManager);
    }
  }

  protected void waitForJxBrowserInstallation(ContentManager contentManager) {
    try {
      final JxBrowserStatus newStatus = jxBrowserManager.waitForInstallation(INSTALLATION_WAIT_LIMIT_SECONDS);

      handleUpdatedJxBrowserStatusOnEventThread(newStatus, contentManager);
    }
    catch (TimeoutException e) {
      showMessageWithUrlLink(INSTALLATION_TIMED_OUT_LABEL, contentManager);
    }
  }

  protected void handleUpdatedJxBrowserStatusOnEventThread(JxBrowserStatus jxBrowserStatus, ContentManager contentManager) {
    AsyncUtils.invokeLater(() -> handleUpdatedJxBrowserStatus(jxBrowserStatus, contentManager));
  }

  protected void handleUpdatedJxBrowserStatus(JxBrowserStatus jxBrowserStatus, ContentManager contentManager) {
    if (Objects.equals(jxBrowserStatus, JxBrowserStatus.INSTALLED)) {
      return;
    }
    else if (jxBrowserStatus.equals(JxBrowserStatus.INSTALLATION_FAILED)) {
      handleJxBrowserInstallationFailed(contentManager);
    }
    else {
      // newStatus can be null if installation is interrupted or stopped for another reason.
      showMessageWithUrlLink(INSTALLATION_WAIT_FAILED, contentManager);
    }
  }

  protected void handleJxBrowserInstallationFailed(@NotNull ContentManager contentManager) {
    final List<LabelInput> inputs = new SmartList<>();

    final InstallationFailedReason latestFailureReason = jxBrowserManager.getLatestFailureReason();

    if (!jxBrowserUtils.licenseIsSet()) {
      // If the license isn't available, allow the user to open the equivalent page in a non-embedded browser window.
      inputs.add(new LabelInput("The JxBrowser license could not be found."));
    }
    else if (latestFailureReason != null && Objects.equals(latestFailureReason.failureType, FailureType.SYSTEM_INCOMPATIBLE)) {
      // If we know the system is incompatible, skip retry link and offer to open in browser.
      inputs.add(new LabelInput(latestFailureReason.detail));
    }
    else {
      // Allow the user to manually restart or open the equivalent page in a non-embedded browser window.
      inputs.add(new LabelInput("JxBrowser installation failed."));
      inputs.add(new LabelInput("Retry installation?", (linkLabel, data) -> {
        Analytics.reportClick(project, JxBrowserManager.RETRY_INSTALL_ID, FALLBACK_PLACE);
        jxBrowserManager.retryFromFailed(project);
        handleJxBrowserInstallationInProgress(contentManager);
      }));
    }

    showLabelsWithUrlLink(inputs, contentManager);
  }
}
