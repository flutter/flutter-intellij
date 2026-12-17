<!--* freshness: { reviewed: '2026-11-03' } *-->
# Flutter Templates

## Overview
Provides Live Templates for Flutter and Dart code snippets to accelerate development. (There are no file templates in this package.)

## Interface
- [`io.flutter.template.DartToplevelTemplateContextType`](DartToplevelTemplateContextType.java) - Extends the Dart plugin's `DartTemplateContextType`; context id `DART_TOPLEVEL`, base context id `DART`, presentable name `Top-level`.
- `io.flutter.template.DartToplevelTemplateContextType.DartToplevelTemplateContextType()`
- [`io.flutter.template.FlutterLiveTemplateListener`](FlutterLiveTemplateListener.java) - A `TemplateManagerListener` that reports each use of one of the plugin's templates as an analytics action event (see [`analytics`](../analytics/ABOUT.md)).

## Resources & Registration
- Registered declaratively in [`plugin.xml`](../../../../resources/META-INF/plugin.xml) via `<defaultLiveTemplates file="liveTemplates/flutter_miscellaneous.xml"/>` and `<liveTemplateContext contextId="DART_TOPLEVEL" baseContextId="DART" implementation="io.flutter.template.DartToplevelTemplateContextType"/>`.
- `FlutterLiveTemplateListener` is registered in `plugin.xml` under `<projectListeners>`, for the topic `com.intellij.codeInsight.template.TemplateManagerListener`.
- Templates live in [`flutter_miscellaneous.xml`](../../../../resources/liveTemplates/flutter_miscellaneous.xml). Each template body is authored in a sibling `.txt` file (`stful.txt`, `stless.txt`, `stanim.txt`, `inh.txt`, `ihof.txt`, `mdof.txt`, `thof.txt`) and inlined into the XML by a regeneration step; see the [liveTemplates readme](../../../../resources/liveTemplates/readme.md).

## Invariants
- `DartToplevelTemplateContextType` considers an element to be in context if and only if it is inside a Dart file (`baseContextId="DART"`) and not inside a `DartClassDefinition` or a `PsiComment`.

- `FlutterLiveTemplateListener` is called for every live template the platform starts, in any language. It reports only templates in the `Flutter` group whose abbreviation is in its fixed list (`KEYS`), whatever their text, so only one of seven fixed ids can be sent. A template a user adds to the group isn't reported unless it takes one of those abbreviations, and a shipped template whose abbreviation or group a user changed isn't either. When a template is added to or removed from `flutter_miscellaneous.xml`, update `KEYS` too; `FlutterLiveTemplateAnalyticsTest` fails until they match.

## Side Effects
- Sends an analytics event when one of the plugin's live templates is used.
