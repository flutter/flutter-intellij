/*
 * Copyright 2016 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.sdk;

import com.intellij.execution.process.CapturingProcessAdapter;
import com.intellij.execution.process.ColoredProcessHandler;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.icons.AllIcons;
import com.intellij.ide.actions.ShowSettingsUtilImpl;
import com.intellij.ide.actionsOnSave.ActionsOnSaveConfigurable;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.FixedSizeButton;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.util.io.FileUtilRt;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.fields.ExtendableTextComponent;
import com.intellij.ui.components.fields.ExtendableTextField;
import com.intellij.util.PlatformIcons;
import icons.FlutterIcons;
import io.flutter.FlutterBundle;
import io.flutter.FlutterConstants;
import io.flutter.FlutterMessages;
import io.flutter.analytics.Analytics;
import io.flutter.font.FontPreviewProcessor;
import io.flutter.pub.PubRoot;
import io.flutter.pub.PubRoots;
import io.flutter.settings.FlutterSettings;
import io.flutter.utils.OpenApiUtils;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.plaf.basic.BasicComboBoxEditor;
import javax.swing.text.JTextComponent;
import java.awt.datatransfer.StringSelection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

// Note: when updating the settings here, update FlutterSearchableOptionContributor as well, and the reported settings in
// io.flutter.analytics.Analytics.settingValues.

public class FlutterSettingsConfigurable implements SearchableConfigurable {

  public static final String FLUTTER_SETTINGS_PAGE_NAME = FlutterBundle.message("flutter.title");
  private static final String FLUTTER_SETTINGS_HELP_TOPIC = "flutter.settings.help";

  private JPanel mainPanel;
  private ComboBox<String> mySdkCombo;
  private JBLabel myVersionLabel;
  private JCheckBox myHotReloadOnSaveCheckBox;
  private JCheckBox myEnableVerboseLoggingCheckBox;
  private JCheckBox myOpenInspectorOnAppLaunchCheckBox;
  private JCheckBox myFormatCodeOnSaveCheckBox;
  private JCheckBox myOrganizeImportsOnSaveCheckBox;
  private JCheckBox myShowStructuredErrors;
  private JCheckBox myIncludeAllStackTraces;

  private JCheckBox myEnableJcefBrowserCheckBox;
  private JCheckBox myShowBuildMethodGuides;
  private JCheckBox myShowClosingLabels;
  private FixedSizeButton myCopyButton;
  private JTextArea myFontPackagesTextArea; // This should be changed to a structured list some day.
  private JCheckBox myAllowTestsInSourcesRoot;
  private ActionLink settingsLink;
  private JCheckBox myEnableLogsPreserveAfterHotReloadOrRestart;
  private @NotNull JCheckBox myEnableFilePathLogging;

  private final @NotNull Project myProject;

  private boolean ignoringSdkChanges = false;

  /**
   * Whether the page was disposed since it was last reset: work it scheduled before then is skipped or cancelled.
   * ({@link #reset()} clears it, in case the platform shows the same instance again.)
   */
  private volatile boolean myUiDisposed = false;
  private String fullVersionString;
  private FlutterSdkVersion previousSdkVersion;

  private final AtomicReference<Process> activeVersionProcess = new AtomicReference<>();

  FlutterSettingsConfigurable(@NotNull Project project) {
    this.myProject = project;
    init();
    myVersionLabel.setText(" ");
  }

  private void init() {
    final FlutterSdk sdk = FlutterSdk.getFlutterSdk(myProject);
    if (sdk != null) {
      previousSdkVersion = sdk.getVersion();
    }
    mySdkCombo.setEditable(true);

    myCopyButton.setSize(ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE);
    myCopyButton.setIcon(PlatformIcons.COPY_ICON);
    myCopyButton.addActionListener(e -> {
      if (fullVersionString != null) {
        CopyPasteManager.getInstance().setContents(new StringSelection(fullVersionString));
      }
    });

    final JTextComponent sdkEditor = (JTextComponent)mySdkCombo.getEditor().getEditorComponent();
    sdkEditor.getDocument().addDocumentListener(new DocumentAdapter() {
      @Override
      protected void textChanged(@NotNull final DocumentEvent e) {
        if (!ignoringSdkChanges) {
          onVersionChanged();
        }
      }
    });
    myFormatCodeOnSaveCheckBox.addChangeListener(
      (e) -> myOrganizeImportsOnSaveCheckBox.setEnabled(myFormatCodeOnSaveCheckBox.isSelected()));
    myShowStructuredErrors.addChangeListener(
      (e) -> myIncludeAllStackTraces.setEnabled(myShowStructuredErrors.isSelected()));
  }

  private void createUIComponents() {
    //noinspection DialogTitleCapitalization
    ExtendableTextComponent.Extension browseExtension =
      ExtendableTextComponent.Extension.create(
        AllIcons.General.OpenDisk,
        AllIcons.General.OpenDiskHover,
        "Select Flutter SDK Path",
        () -> {
          FileChooserDescriptor descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor();
          VirtualFile file = FileChooser.chooseFile(descriptor, mySdkCombo, null, null);
          if (file != null) {
            //noinspection DataFlowIssue (sure to be set before the extension is invoked)
            mySdkCombo.setItem(file.getPath());
          }
        });
    mySdkCombo = new ComboBox<>();
    mySdkCombo.setEditor(new BasicComboBoxEditor() {
      @Override
      protected JTextField createEditorComponent() {
        ExtendableTextField ecbEditor = new ExtendableTextField();
        ecbEditor.addExtension(browseExtension);
        ecbEditor.setBorder(null);
        return ecbEditor;
      }
    });
    settingsLink = ActionsOnSaveConfigurable.createGoToActionsOnSavePageLink();
  }

  @Override
  @NotNull
  public String getId() {
    return FlutterConstants.FLUTTER_SETTINGS_PAGE_ID;
  }

  @Nullable
  @Override
  public JComponent createComponent() {
    return mainPanel;
  }

  @Override
  public boolean isModified() {

    final FlutterSdk sdk = FlutterSdk.getFlutterSdk(myProject);
    final FlutterSettings settings = FlutterSettings.getInstance();
    final String sdkPathInModel = sdk == null ? "" : sdk.getHomePath();
    final String sdkPathInUI = FileUtilRt.toSystemIndependentName(getSdkPathText());

    if (!sdkPathInModel.equals(sdkPathInUI)) {
      return true;
    }

    if (settings.isReloadOnSave() != myHotReloadOnSaveCheckBox.isSelected()) {
      return true;
    }

    if (settings.isFormatCodeOnSave() != myFormatCodeOnSaveCheckBox.isSelected()) {
      return true;
    }

    if (settings.isOrganizeImportsOnSave() != myOrganizeImportsOnSaveCheckBox.isSelected()) {
      return true;
    }

    if (settings.isShowBuildMethodGuides() != myShowBuildMethodGuides.isSelected()) {
      return true;
    }

    if (settings.isShowClosingLabels() != myShowClosingLabels.isSelected()) {
      return true;
    }

    if (settings.isShowStructuredErrors() != myShowStructuredErrors.isSelected()) {
      return true;
    }

    if (settings.isIncludeAllStackTraces() != myIncludeAllStackTraces.isSelected()) {
      return true;
    }

    if (settings.isOpenInspectorOnAppLaunch() != myOpenInspectorOnAppLaunchCheckBox.isSelected()) {
      return true;
    }

    if (settings.isPerserveLogsDuringHotReloadAndRestart() != myEnableLogsPreserveAfterHotReloadOrRestart.isSelected()) {
      return true;
    }

    if (settings.isVerboseLogging() != myEnableVerboseLoggingCheckBox.isSelected()) {
      return true;
    }

    if (settings.isAllowTestsInSourcesRoot() != myAllowTestsInSourcesRoot.isSelected()) {
      return true;
    }

    if (!Objects.equals(settings.getFontPackages(), myFontPackagesTextArea.getText())) {
      return true;
    }

    if (settings.isFilePathLoggingEnabled() != myEnableFilePathLogging.isSelected()) {
      return true;
    }

    return settings.isEnableJcefBrowser() != myEnableJcefBrowserCheckBox.isSelected();
  }

  @Override
  public void apply() throws ConfigurationException {
    final String errorMessage = FlutterSdkUtil.getErrorMessageIfWrongSdkRootPath(getSdkPathText());
    if (errorMessage != null) {
      throw new ConfigurationException(errorMessage);
    }

    final String sdkHomePath = getSdkPathText();
    if (FlutterSdkUtil.isFlutterSdkHome(sdkHomePath)) {
      OpenApiUtils.safeRunWriteAction(() -> {
        FlutterSdkUtil.setFlutterSdkPath(myProject, sdkHomePath);
        FlutterSdkUtil.enableDartSdk(myProject);
      });
    }

    final FlutterSettings settings = FlutterSettings.getInstance();
    final Map<String, Boolean> oldSettingValues = Analytics.settingValues(settings);
    final String oldFontPackages = settings.getFontPackages();
    settings.setReloadOnSave(myHotReloadOnSaveCheckBox.isSelected());
    settings.setFormatCodeOnSave(myFormatCodeOnSaveCheckBox.isSelected());
    settings.setOrganizeImportsOnSave(myOrganizeImportsOnSaveCheckBox.isSelected());

    settings.setShowBuildMethodGuides(myShowBuildMethodGuides.isSelected());
    settings.setShowClosingLabels(myShowClosingLabels.isSelected());
    settings.setShowStructuredErrors(myShowStructuredErrors.isSelected());
    settings.setIncludeAllStackTraces(myIncludeAllStackTraces.isSelected());
    settings.setOpenInspectorOnAppLaunch(myOpenInspectorOnAppLaunchCheckBox.isSelected());
    settings.setPerserveLogsDuringHotReloadAndRestart(myEnableLogsPreserveAfterHotReloadOrRestart.isSelected());
    settings.setVerboseLogging(myEnableVerboseLoggingCheckBox.isSelected());
    settings.setAllowTestsInSourcesRoot(myAllowTestsInSourcesRoot.isSelected());
    settings.setFontPackages(myFontPackagesTextArea.getText());
    settings.setEnableJcefBrowser(myEnableJcefBrowserCheckBox.isSelected());
    settings.setFilePathLoggingEnabled(myEnableFilePathLogging.isSelected());
    Analytics.reportSettingsChanges(myProject, oldSettingValues, Analytics.settingValues(settings));

    reset(); // because we rely on remembering initial state
    checkFontPackages(settings.getFontPackages(), oldFontPackages);
  }

  // Reset is run when opening settings, clicking cancel, or right after apply.
  @Override
  public void reset() {
    myUiDisposed = false;
    final FlutterSdk sdk = FlutterSdk.getFlutterSdk(myProject);
    resetSdkSelection(sdk);

    final FlutterSettings settings = FlutterSettings.getInstance();
    myHotReloadOnSaveCheckBox.setSelected(settings.isReloadOnSave());
    myFormatCodeOnSaveCheckBox.setSelected(settings.isFormatCodeOnSave());
    myOrganizeImportsOnSaveCheckBox.setSelected(settings.isOrganizeImportsOnSave());

    myShowBuildMethodGuides.setSelected(settings.isShowBuildMethodGuides());
    myShowClosingLabels.setSelected(settings.isShowClosingLabels());

    myShowStructuredErrors.setSelected(settings.isShowStructuredErrors());
    myIncludeAllStackTraces.setSelected(settings.isIncludeAllStackTraces());
    myOpenInspectorOnAppLaunchCheckBox.setSelected(settings.isOpenInspectorOnAppLaunch());
    myEnableLogsPreserveAfterHotReloadOrRestart.setSelected(settings.isPerserveLogsDuringHotReloadAndRestart());
    myEnableVerboseLoggingCheckBox.setSelected(settings.isVerboseLogging());

    myAllowTestsInSourcesRoot.setSelected(settings.isAllowTestsInSourcesRoot());
    myOrganizeImportsOnSaveCheckBox.setEnabled(myFormatCodeOnSaveCheckBox.isSelected());
    myIncludeAllStackTraces.setEnabled(myShowStructuredErrors.isSelected());

    myEnableJcefBrowserCheckBox.setSelected(settings.isEnableJcefBrowser());
    myFontPackagesTextArea.setText(settings.getFontPackages());
    myEnableFilePathLogging.setSelected(settings.isFilePathLoggingEnabled());
  }

  private void resetSdkSelection(@Nullable FlutterSdk sdk) {
    final String path = sdk != null ? sdk.getHomePath() : "";

    try {
      ignoringSdkChanges = true;
      mySdkCombo.getEditor().setItem(FileUtil.toSystemDependentName(path));
      FlutterSdkUtil.addKnownSDKPathsToCombo(mySdkCombo, o -> myUiDisposed);
    }
    finally {
      ignoringSdkChanges = false;
    }

    // This is to show the version below the SDK selection box.
    onVersionChanged();
    updatePubGetOnSdkChange(sdk);
  }

  private void updatePubGetOnSdkChange(@Nullable FlutterSdk sdk) {
    if (sdk == null) {
      previousSdkVersion = null;
      return;
    }

    if (previousSdkVersion != null && previousSdkVersion.compareTo(sdk.getVersion()) != 0) {
      final List<PubRoot> roots = PubRoots.forProject(myProject);
      OpenApiUtils.safeInvokeLater(() -> {
        for (PubRoot root : roots) {
          sdk.startPubGet(root, myProject);
        }
      });
      previousSdkVersion = sdk.getVersion();
    }
  }

  private void cancelActiveVersionProcess() {
    final Process previous = activeVersionProcess.getAndSet(null);
    if (previous != null && previous.isAlive()) {
      previous.destroy();
    }
  }

  private void onVersionChanged() {
    mySdkCombo.setEnabled(true);
    cancelActiveVersionProcess();

    final FlutterSdk sdk = FlutterSdk.forPath(getSdkPathText());
    if (sdk == null) {
      // Clear the label out with a non-empty string, so that the layout doesn't give this element 0 height.
      myVersionLabel.setText(" ");
      fullVersionString = null;
      return;
    }

    final ModalityState modalityState = ModalityState.current();
    ApplicationManager.getApplication().executeOnPooledThread(() -> {
      if (myUiDisposed) return;

      // "flutter --version" can take a long time on a slow network.
      final Process process = sdk.flutterVersion().start();
      if (process == null) {
        return;
      }
      activeVersionProcess.set(process);
      if (myUiDisposed) {
        // Disposed while the process was starting, so disposeUIResources() couldn't cancel it. Destroy this process
        // only: a newer lookup may have replaced it as the active one.
        activeVersionProcess.compareAndSet(process, null);
        process.destroy();
        return;
      }

      final ColoredProcessHandler handler = new ColoredProcessHandler(process, null);
      final CapturingProcessAdapter listener = new CapturingProcessAdapter();
      handler.addProcessListener(listener);
      handler.startNotify();
      handler.waitFor();

      final ProcessOutput output = listener.getOutput();
      final String stdout = output.getStdout();
      final String[] lines = StringUtil.splitByLines(stdout);
      final String singleLineVersion = lines.length > 0 ? lines[0] : "";

      OpenApiUtils.safeInvokeLater(() -> {
        // A newer version lookup may have started (and cancelled this process)
        // while this one was running. Only apply the result if this process is
        // still the active one, so stale output can't overwrite newer results.
        if (!activeVersionProcess.compareAndSet(process, null)) {
          return;
        }
        fullVersionString = stdout;
        updateVersionTextIfCurrent(sdk, singleLineVersion);
      }, modalityState);
    });
  }

  @Override
  public void disposeUIResources() {
    // Set before cancelling, so that a version lookup that's just starting cancels itself.
    myUiDisposed = true;
    cancelActiveVersionProcess();
  }

  /***
   * Sets the version text but only if we don't have stale data.
   *
   * @param sdk the SDK that was current at the time.
   */
  private void updateVersionTextIfCurrent(@NotNull FlutterSdk sdk, @NotNull String value) {
    final FlutterSdk current = FlutterSdk.forPath(getSdkPathText());
    if (current == null || !current.getHomePath().equals(sdk.getHomePath())) {
      myVersionLabel.setText(" ");
    }
    else {
      myVersionLabel.setText(value);
    }
  }

  @Override
  @Nls
  public String getDisplayName() {
    return FLUTTER_SETTINGS_PAGE_NAME;
  }

  @Nullable
  @Override
  public String getHelpTopic() {
    return FLUTTER_SETTINGS_HELP_TOPIC;
  }

  @NotNull
  private String getSdkPathText() {
    final Object item = mySdkCombo.getEditor().getItem();
    return item != null ? FileUtilRt.toSystemIndependentName(item.toString().trim()) : "";
  }

  private void checkFontPackages(String value, String previous) {
    if (value != null) {
      final String[] packages = value.split(FontPreviewProcessor.PACKAGE_SEPARATORS);
      for (String name : packages) {
        final String message = FontPreviewProcessor.UNSUPPORTED_PACKAGES.get(name.trim());
        if (message != null) {
          displayNotification(message);
        }
      }
      if (!value.equals(previous)) {
        FontPreviewProcessor.reanalyze(myProject);
      }
    }
  }

  private void displayNotification(String message) {
    final Notification notification = new Notification(
      FlutterMessages.FLUTTER_LOGGING_NOTIFICATION_GROUP_ID,
      FlutterBundle.message("icon.preview.disallow.package.title"),
      message,
      NotificationType.INFORMATION);
    notification.setIcon(FlutterIcons.Flutter);
    Notifications.Bus.notify(notification, myProject);
  }

  public static void openFlutterSettings(@NotNull final Project project) {
    ShowSettingsUtilImpl.showSettingsDialog(project, FlutterConstants.FLUTTER_SETTINGS_PAGE_ID, "");
  }
}
