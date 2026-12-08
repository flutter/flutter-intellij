/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.utils;

import com.intellij.util.system.OS;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * Unit tests for {@link SystemUtils}.
 */
public class SystemUtilsTest {

  @Test
  public void getOsNameAndVersion_includesCurrentOsNameAndVersion() {
    final String version = OS.CURRENT.version();
    final String actual = SystemUtils.getOsNameAndVersion();

    assertFalse("OS version should not be blank", version.isBlank());
    assertEquals(OS.CURRENT.name() + " " + version, actual);
  }
}
