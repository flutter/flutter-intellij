/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.run;

import io.flutter.dart.DartPluginVersion;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class LaunchStateTest {

  @Test
  public void displaySetterIsAvailable() {
    assertNotNull(
      "setDisplayName not found on RunContentDescriptor — JetBrains may have removed or renamed it",
      LaunchState.getDisplaySetter()
    );
  }

  @Test
  public void analysisIssuesMessageOmitsInlineLinkForModernDartPlugin() {
    assertEquals(
      "Analysis issues may affect the execution of 'main.dart'.",
      LaunchState.getAnalysisIssuesMessage("main.dart", new DartPluginVersion("508.1.0"))
    );
    assertEquals(
      "Analysis issues may affect the execution of 'main.dart'.",
      LaunchState.getAnalysisIssuesMessage("main.dart", new DartPluginVersion("512.0.0"))
    );
  }

  @Test
  public void analysisIssuesMessageKeepsInlineLinkForLegacyDartPlugin() {
    assertEquals(
      "<a href='open.dart.analysis'>Analysis issues</a> may affect the execution of 'main.dart'.",
      LaunchState.getAnalysisIssuesMessage("main.dart", new DartPluginVersion("508.0.0"))
    );
    assertEquals(
      "<a href='open.dart.analysis'>Analysis issues</a> may affect the execution of 'main.dart'.",
      LaunchState.getAnalysisIssuesMessage("main.dart", new DartPluginVersion(null))
    );
  }
}
