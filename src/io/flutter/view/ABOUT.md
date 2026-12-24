<!--* freshness: { reviewed: '2026-10-25' } *-->
# Flutter View

## Overview
Manages the Inspector View UI and DevTools embedding within the IDE using embedded browser instances.

## Interface
- [`BrowserUrlProvider`](BrowserUrlProvider.java)
- [`DevToolsUrlProvider`](DevToolsUrlProvider.java)
- [`EmbeddedBrowser`](EmbeddedBrowser.java) - Abstract base. Besides `openPanel`, exposes `updatePanelToWidget`, `updateVmServiceUri` and `refresh(toolWindowId)`.
- `EmbeddedBrowser.BrowserTab`
- [`EmbeddedJcefBrowser`](EmbeddedJcefBrowser.java) - JCEF implementation (project service). The same file holds the package-private `EmbeddedJcefBrowserTab`.
- [`EmbeddedTab`](EmbeddedTab.java)
- [`FlutterViewMessages`](FlutterViewMessages.java)
- `FlutterViewMessages.FlutterDebugNotifier`
- `FlutterViewMessages.FlutterDebugEvent`
- [`InspectorView`](InspectorView.java) - Project service that fills the "Flutter Inspector" tool window.
- [`InspectorViewFactory`](InspectorViewFactory.java) - `ToolWindowFactory` registered in [`plugin.xml`](../../../../resources/META-INF/plugin.xml); `init` is called from [`FlutterInitializer`](../FlutterInitializer.java).
- [`ViewUtils`](ViewUtils.java)
- [`WidgetPreviewUrlProvider`](WidgetPreviewUrlProvider.java)

The other `EmbeddedBrowser` implementation is [`EmbeddedJxBrowser`](../jxbrowser/EmbeddedJxBrowser.java). `FlutterUtils.embeddedBrowser(project)` picks JCEF or JxBrowser based on `FlutterSettings.isEnableJcefBrowser()`.

## Invariants
- Each `EmbeddedBrowser` implementation is a project service, so there is one instance per implementation per project, managing tabs across multiple tool windows.
- EmbeddedBrowser instances close all associated EmbeddedTabs when their bound Project closes. For JCEF, `EmbeddedJcefBrowserTab.close()` (and `matchIdeZoom()`) are no-ops, so the `JBCefBrowser` is not explicitly disposed.
- InspectorView updates its content dynamically based on debug connection states. It carries a `@State(... $WORKSPACE_FILE$)` annotation but does not implement `PersistentStateComponent`, so nothing is actually persisted.
- `InspectorViewFactory.init` activates the window if the `flutter.view.tool.window.visible` property is set, but nothing in `src/` writes that property.
- BrowserUrlProvider implementors encapsulate UI theme variations (e.g., widget preview themes). `DevToolsUrlProvider` also tracks VM service URI and widget id changes; `WidgetPreviewUrlProvider` ignores both (`setVmServiceUri` returns `false`, `setWidgetId` is a no-op).

## Side Effects
- Registers ProjectManagerListeners to handle IDE lifecycle events like project closing (EmbeddedBrowser).
- Each `EmbeddedBrowser.openPanel` call reports one `embedded_browser` analytics event: `opened` once the URL is loaded into a tab, or `failed` with a reason at each early exit. A later `openPanel` for an existing tab (e.g. a Widget Preview theme reload) reports `newTab=false`; `refresh()` and the URL updates don't call `openPanel`. See [analytics](../analytics/ABOUT.md) for how to read these events.
- A click on a link of a fallback panel (the labels and links shown in a tool window in place of an embedded browser that can't be used) reports an action event with `place=FlutterEmbeddedBrowserFallback` (`EmbeddedBrowser.FALLBACK_PLACE`), before the link does its work. "Open DevTools in the browser?" reports `flutter.devtools.open` (`OpenDevToolsAction.ID`); the link is built in one place, `EmbeddedBrowser.openInBrowserLink`. `EmbeddedBrowser.showLabelsWithUrlLink` adds it to the panels of [`EmbeddedJxBrowser`](../jxbrowser/ABOUT.md), where it opens the URL of the latest `openPanel` call in the system browser, and `InspectorView.openDevToolsLabel` to InspectorView's own panels, where it opens the inspector with DevTools in the system browser. InspectorView's "Retry installation?" reports `flutter.jxbrowser.retryInstall` (`JxBrowserManager.RETRY_INSTALL_ID`). Showing a panel reports nothing, so these are click counts, not rates; see [analytics](../analytics/ABOUT.md).
- Modifies tool window contents dynamically, adding, removing, or replacing panels, UI components, and browser tabs (EmbeddedBrowser, InspectorView, ViewUtils). InspectorView also sets a `RefreshToolWindowAction` title action.
- `FlutterViewMessages.sendDebugActive` creates a `VMServiceManager`, registers it with `Disposer` under the `VmServiceWrapper`, calls `app.setVmServices`, and publishes a synchronous `FlutterDebugEvent` on the IDE's MessageBus.
- InspectorView calls `DevToolsUtils.registerDevToolsVmServiceListener` for the app.
- Initiates background processes and pooled threads for downloading, installing, or waiting for JxBrowser and DevTools components (InspectorView). When JxBrowser is NOT_INSTALLED or INSTALLATION_SKIPPED, InspectorView triggers `JxBrowserManager.setUp`.
- Spawns standard external browsers via BrowserLauncher when embedded environments fail or are explicitly requested (InspectorView, EmbeddedBrowser).
