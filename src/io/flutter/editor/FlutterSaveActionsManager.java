/*
 * Copyright 2018 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.editor;

import com.intellij.codeInsight.actions.AbstractLayoutCodeProcessor;
import com.intellij.codeInsight.actions.OptimizeImportsProcessor;
import com.intellij.codeInsight.actions.ReformatCodeProcessor;
import com.intellij.formatting.service.AsyncDocumentFormattingService;
import com.intellij.formatting.service.FormattingService;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationInfo;
import com.intellij.openapi.command.CommandProcessor;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileDocumentManagerListener;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.messages.MessageBus;
import com.intellij.util.messages.MessageBusConnection;
import io.flutter.FlutterUtils;
import io.flutter.dart.DartPlugin;
import io.flutter.settings.FlutterSettings;
import io.flutter.utils.OpenApiUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.VisibleForTesting;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A manager class to run actions on save (formatting, organize imports, ...).
 */
public class FlutterSaveActionsManager implements Disposable {

  /**
   * IntelliJ Platform baseline where {@code AbstractLayoutCodeProcessor} waits for
   * {@link AsyncDocumentFormattingService} tasks before invoking {@code postRunnable} (IJPL-29913).
   * TODO: Remove the deferred-save workaround once {@code sinceBuild >= 262}.
   */
  private static final int ASYNC_FORMAT_STRUCTURED_WAIT_BASELINE = 262;
  private static final long ASYNC_FORMAT_FALLBACK_SAVE_DELAY_MS = 1_000;
  private static final long ASYNC_FORMAT_LISTENER_TIMEOUT_MS = 5_000;

  /**
   * Initialize the save actions manager for the given project.
   */
  public static void init(@NotNull Project project) {
    // Call getInstance() will init FlutterSaveActionsManager for the given project by calling the constructor below.
    getInstance(project);
  }

  @Nullable
  public static FlutterSaveActionsManager getInstance(@NotNull Project project) {
    return project.getService(FlutterSaveActionsManager.class);
  }

  private final @NotNull Project myProject;
  private volatile boolean myDisposed;
  private final @NotNull Set<Document> myPendingDocuments =
    Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
  private final @NotNull Set<Document> mySavingDocuments =
    Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

  public FlutterSaveActionsManager(@NotNull Project project) {
    this.myProject = project;
    subscribeToDocumentSaves(project);
  }

  @VisibleForTesting
  FlutterSaveActionsManager(@NotNull Project project, @NotNull Disposable parentDisposable) {
    this.myProject = project;
    Disposer.register(parentDisposable, this);
    subscribeToDocumentSaves(project);
  }

  private void subscribeToDocumentSaves(@NotNull Project project) {
    final MessageBus bus = project.getMessageBus();
    final MessageBusConnection connection = bus.connect(this);
    connection.subscribe(FileDocumentManagerListener.TOPIC, new FileDocumentManagerListener() {
      @Override
      public void beforeDocumentSaving(@NotNull Document document) {
        // Don't try and format read only docs.
        if (!document.isWritable()) {
          return;
        }

        handleBeforeDocumentSaving(document);
      }
    });
  }

  @Override
  public void dispose() {
    myDisposed = true;
  }

  @VisibleForTesting
  void handleBeforeDocumentSaving(@NotNull Document document) {
    if (mySavingDocuments.contains(document) || myPendingDocuments.contains(document)) {
      return;
    }

    final FlutterSettings settings = FlutterSettings.getInstance();
    if (!settings.isFormatCodeOnSave() || myDisposed || !myProject.isInitialized() || myProject.isDisposed()) {
      return;
    }

    final PsiFile psiFile = getFormattablePsiFile(document);
    if (psiFile == null) {
      return;
    }

    scheduleFormatAndSave(document, psiFile, settings.isOrganizeImportsOnSave());
  }

  @Nullable
  private PsiFile getFormattablePsiFile(@NotNull Document document) {
    final VirtualFile file = FileDocumentManager.getInstance().getFile(document);
    if (file == null || !FlutterUtils.isDartFile(file)) {
      return null;
    }

    final PsiFile psiFile = PsiDocumentManager.getInstance(myProject).getPsiFile(document);
    if (psiFile == null || !psiFile.isValid()) {
      return null;
    }

    final Module module = ModuleUtil.findModuleForFile(file, myProject);
    if (module == null || !isDartSdkEnabled(module) || hasSyntaxErrors(psiFile)) {
      return null;
    }

    return psiFile;
  }

  private void scheduleFormatAndSave(@NotNull Document document, @NotNull PsiFile psiFile, boolean organizeImports) {
    final VirtualFile file = psiFile.getVirtualFile();
    myPendingDocuments.add(document);
    OpenApiUtils.safeInvokeLater(() -> {
      myPendingDocuments.remove(document);
      if (myDisposed || myProject.isDisposed() || !psiFile.isValid() || file == null || !file.isValid()) {
        return;
      }
      PsiDocumentManager.getInstance(myProject).commitDocument(document);
      if (hasSyntaxErrors(psiFile)) {
        return;
      }

      performFormatAndSave(document, psiFile, organizeImports);
    });
  }

  private static boolean hasSyntaxErrors(@NotNull PsiFile psiFile) {
    // Use PsiTreeUtil.hasErrorElements directly rather than PsiErrorElementUtil.hasErrors,
    // because DartHighlightingErrorFilter suppresses PSI error elements for in-project Dart files.
    return Boolean.TRUE.equals(OpenApiUtils.safeRunReadAction(() -> PsiTreeUtil.hasErrorElements(psiFile)));
  }

  @VisibleForTesting
  void performFormatAndSave(@NotNull Document document, @NotNull PsiFile psiFile, boolean organizeImports) {
    final AbstractLayoutCodeProcessor processor = createProcessor(psiFile, organizeImports);
    final Runnable postRunnable = shouldDeferSaveForAsyncFormatting(psiFile)
                                  ? () -> saveAfterAsyncFormat(document)
                                  : () -> saveDocumentWithGuard(document);
    runProcessor(processor, postRunnable);
  }

  private void saveAfterAsyncFormat(@NotNull Document document) {
    if (myDisposed || myProject.isDisposed()) {
      return;
    }
    final long stampAtStart = document.getModificationStamp();
    final Disposable disposable = Disposer.newDisposable("FlutterSaveActionsManager.asyncSave");
    Disposer.register(this, disposable);

    final AtomicBoolean done = new AtomicBoolean(false);

    // Fallback: if formatting returns no edits (e.g. only OptimizeImports changed the file),
    // save after a short delay as long as the user hasn't modified the document. Keep the
    // listener active until the listener timeout expires so slower formatting edits are still
    // saved when they arrive.
    final ScheduledFuture<?> fallback = AppExecutorUtil.getAppScheduledExecutorService().schedule(
      () -> OpenApiUtils.safeInvokeLater(() -> {
        if (!done.get()
            && document.getModificationStamp() == stampAtStart
            && FileDocumentManager.getInstance().isDocumentUnsaved(document)) {
          saveDocumentWithGuard(document);
        }
      }),
      getAsyncFormatFallbackSaveDelayMs(),
      TimeUnit.MILLISECONDS
    );
    final ScheduledFuture<?> listenerTimeout = AppExecutorUtil.getAppScheduledExecutorService().schedule(
      () -> OpenApiUtils.safeInvokeLater(() -> {
        if (done.compareAndSet(false, true)) {
          Disposer.dispose(disposable);
        }
      }),
      getAsyncFormatListenerTimeoutMs(),
      TimeUnit.MILLISECONDS
    );
    Disposer.register(disposable, () -> {
      done.set(true);
      fallback.cancel(false);
      listenerTimeout.cancel(false);
    });

    // AsyncDocumentFormattingService applies formatted text inside runUndoTransparentAction.
    // Save once that edit arrives, or cancel if the user starts typing a normal edit.
    document.addDocumentListener(new DocumentListener() {
      @Override
      public void documentChanged(@NotNull DocumentEvent event) {
        if (!done.compareAndSet(false, true)) {
          return;
        }
        Disposer.dispose(disposable);
        if (!CommandProcessor.getInstance().isUndoTransparentActionInProgress()) {
          return;
        }
        final long stampAfterFormat = document.getModificationStamp();
        OpenApiUtils.safeInvokeLater(() -> {
          if (document.getModificationStamp() == stampAfterFormat
              && FileDocumentManager.getInstance().isDocumentUnsaved(document)) {
            saveDocumentWithGuard(document);
          }
        });
      }
    }, disposable);
  }

  private void saveDocumentWithGuard(@NotNull Document document) {
    if (myDisposed || myProject.isDisposed() || !document.isWritable()) {
      return;
    }
    mySavingDocuments.add(document);
    try {
      FileDocumentManager.getInstance().saveDocument(document);
    }
    finally {
      mySavingDocuments.remove(document);
    }
  }

  /**
   * Returns true on IntelliJ Platform builds older than {@value #ASYNC_FORMAT_STRUCTURED_WAIT_BASELINE}
   * (before IJPL-29913) when the active {@link FormattingService} for {@code psiFile} is an
   * {@link AsyncDocumentFormattingService} (such as {@code LspFormattingService}).
   * <p>
   * On those builds, {@link ReformatCodeProcessor} runs its {@code postRunnable} before async
   * formatting applies its edits to the document. Saving immediately inside {@code postRunnable}
   * both leaves the formatted file unsaved and clears its content overlay mid-request, which causes
   * the Dart analysis server to abort {@code textDocument/formatting} with {@code ContentModified}
   * when imports were just modified by {@link OptimizeImportsProcessor}.
   */
  @VisibleForTesting
  boolean shouldDeferSaveForAsyncFormatting(@NotNull PsiFile psiFile) {
    if (getPlatformBaselineVersion() >= ASYNC_FORMAT_STRUCTURED_WAIT_BASELINE) {
      return false;
    }
    return isAsyncFormattingService(psiFile);
  }

  @VisibleForTesting
  int getPlatformBaselineVersion() {
    return ApplicationInfo.getInstance().getBuild().getBaselineVersion();
  }

  @VisibleForTesting
  boolean isAsyncFormattingService(@NotNull PsiFile psiFile) {
    return Boolean.TRUE.equals(OpenApiUtils.safeRunReadAction(() -> {
      for (FormattingService service : FormattingService.EP_NAME.getExtensionList()) {
        if (service.canFormat(psiFile)) {
          return service instanceof AsyncDocumentFormattingService;
        }
      }
      return false;
    }));
  }

  @VisibleForTesting
  long getAsyncFormatFallbackSaveDelayMs() {
    return ASYNC_FORMAT_FALLBACK_SAVE_DELAY_MS;
  }

  @VisibleForTesting
  long getAsyncFormatListenerTimeoutMs() {
    return ASYNC_FORMAT_LISTENER_TIMEOUT_MS;
  }

  @VisibleForTesting
  @NotNull
  AbstractLayoutCodeProcessor createProcessor(@NotNull PsiFile psiFile, boolean organizeImports) {
    if (organizeImports) {
      return new ReformatCodeProcessor(createOptimizeImportsProcessor(psiFile), false);
    }
    return new ReformatCodeProcessor(psiFile, false);
  }

  @VisibleForTesting
  @NotNull
  OptimizeImportsProcessor createOptimizeImportsProcessor(@NotNull PsiFile psiFile) {
    return new OptimizeImportsProcessor(myProject, psiFile);
  }

  @VisibleForTesting
  void runProcessor(@NotNull AbstractLayoutCodeProcessor processor, @NotNull Runnable postRunnable) {
    processor.setPostRunnable(postRunnable);
    processor.run();
  }

  @VisibleForTesting
  boolean isDartSdkEnabled(@NotNull Module module) {
    return DartPlugin.isDartSdkEnabled(module);
  }
}
