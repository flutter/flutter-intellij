/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.actions;

import com.intellij.openapi.actionSystem.ActionUiKind;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.project.Project;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.Analytics;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.analytics.AnalyticsConstants;
import io.flutter.run.FlutterDevice;
import io.flutter.run.daemon.DeviceService;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Checks the analytics event sent when a device is picked in the device selector menu.
 */
public class SelectDeviceAnalyticsTest extends BasePlatformTestCase {

  private static final FlutterDevice ANDROID_EMULATOR =
    new FlutterDevice("emulator-5554", "sdk gphone64", "android-arm64", true, "mobile", "android", true);
  private static final FlutterDevice LINUX_DESKTOP =
    new FlutterDevice("linux-device", "Linux box", "linux-x64", false, "desktop", "linux", false);

  private DeviceService deviceService;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    deviceService = mock(DeviceService.class);
    ServiceContainerUtil.replaceService(getProject(), DeviceService.class, deviceService, getTestRootDisposable());
  }

  public void testPickingAnotherDeviceSelectsItAndReports() {
    selectionBeforeAndAfterPick(LINUX_DESKTOP, ANDROID_EMULATOR);

    final AnalyticsData event = assertOneElement(pick(ANDROID_EMULATOR, getProject()));

    verify(deviceService).setSelectedDevice(ANDROID_EMULATOR);
    assertEquals(AnalyticsConstants.SELECT_DEVICE_ID, event.getId());
    assertEquals("action", event.getData().get("type"));
    assertEquals("popup", event.getData().get("place"));
    assertEquals("android", event.getData().get("platformType"));
    assertEquals("mobile", event.getData().get("deviceCategory"));
    assertEquals(Boolean.TRUE, event.getData().get("isEmulator"));
    assertEquals(Boolean.TRUE, event.getData().get("selectionChanged"));
    assertSame(getProject(), event.getProject());
  }

  public void testFirstPickChangesTheSelection() {
    selectionBeforeAndAfterPick(null, ANDROID_EMULATOR);

    assertEquals(Boolean.TRUE, assertOneElement(pick(ANDROID_EMULATOR, getProject())).getData().get("selectionChanged"));
  }

  public void testPickingTheSelectedDeviceReportsNoChange() {
    selectionBeforeAndAfterPick(ANDROID_EMULATOR, ANDROID_EMULATOR);

    assertEquals(Boolean.FALSE, assertOneElement(pick(ANDROID_EMULATOR, getProject())).getData().get("selectionChanged"));
  }

  public void testPickingADisconnectedDeviceReportsNoChange() {
    // The device service keeps the old selection when the picked device is gone.
    selectionBeforeAndAfterPick(LINUX_DESKTOP, LINUX_DESKTOP);

    assertEquals(Boolean.FALSE, assertOneElement(pick(ANDROID_EMULATOR, getProject())).getData().get("selectionChanged"));
  }

  public void testEventNeverCarriesTheDeviceIdOrName() {
    selectionBeforeAndAfterPick(LINUX_DESKTOP, ANDROID_EMULATOR);

    final AnalyticsData event = assertOneElement(pick(ANDROID_EMULATOR, getProject()));

    for (Object value : event.getData().values()) {
      final String text = String.valueOf(value);
      assertFalse(text, text.contains(ANDROID_EMULATOR.deviceId()));
      assertFalse(text, text.contains(ANDROID_EMULATOR.deviceName()));
      assertFalse(text, text.contains(String.valueOf(ANDROID_EMULATOR.platform())));
    }
  }

  public void testDesktopDeviceOmitsIsEmulator() {
    final AnalyticsData event = assertOneElement(pick(LINUX_DESKTOP, getProject()));

    assertEquals("linux", event.getData().get("platformType"));
    assertEquals("desktop", event.getData().get("deviceCategory"));
    assertFalse(event.getData().containsKey("isEmulator"));
  }

  public void testPickWithoutAProjectReportsNothing() {
    assertEmpty(pick(ANDROID_EMULATOR, null));

    verifyNoInteractions(deviceService);
  }

  /** Stubs the selected device the action sees before and after it asks the device service to select the pick. */
  private void selectionBeforeAndAfterPick(@Nullable FlutterDevice before, @Nullable FlutterDevice after) {
    when(deviceService.getSelectedDevice()).thenReturn(before, after);
  }

  private static @NotNull List<AnalyticsData> pick(@NotNull FlutterDevice device, @Nullable Project project) {
    final AnAction action = new DeviceSelectorAction.SelectDeviceAction(device, List.of(device));
    final DataContext context = dataId -> CommonDataKeys.PROJECT.is(dataId) ? project : null;
    final AnActionEvent event = AnActionEvent.createEvent(action, context, null, "popup", ActionUiKind.NONE, null);
    final List<AnalyticsData> events = new ArrayList<>();
    Analytics.withReportObserver(events::add, () -> action.actionPerformed(event));
    return events;
  }
}
