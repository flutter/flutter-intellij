/*
 * Copyright 2026 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
package io.flutter.survey;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.notification.Notification;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.jetbrains.lang.dart.analytics.AnalyticsData;
import io.flutter.analytics.AnalyticsConstants;

import java.util.ArrayList;
import java.util.List;

import static io.flutter.testing.NotificationTesting.assertClickEvent;
import static io.flutter.testing.NotificationTesting.click;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Checks the analytics events sent by the actions of the survey prompt.
 */
public class FlutterSurveyNotificationsTest extends BasePlatformTestCase {
  private static final String SURVEY_ID = "survey-2026-q4";
  private static final String SURVEY_URL = "https://example.com/survey";

  private final List<String> browsed = new ArrayList<>();
  private PropertiesComponent properties;
  private Notification notification;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    // A mock, so the tests don't write to the IDE's real properties.
    properties = mock(PropertiesComponent.class);
    final FlutterSurvey survey =
      new FlutterSurvey(SURVEY_ID, "2026-10-01T00:00:00Z", "2026-12-31T00:00:00Z", "Help improve Flutter", SURVEY_URL);
    // Recorded, so the test opens no browser.
    notification = new FlutterSurveyNotifications(getProject()).createSurveyNotification(survey, properties, browsed::add);
  }

  public void testTakeSurveyReportsAndOpensTheSurvey() {
    final List<AnalyticsData> events = click(notification, "Take survey");

    // Not which survey, or its URL.
    assertClickEvent(FlutterSurveyNotifications.TAKE_SURVEY_ID, FlutterSurveyNotifications.PLACE, events);
    assertSame(getProject(), events.get(0).getProject());
    assertTrue(assertOneElement(browsed).startsWith(SURVEY_URL + "?Source="));
    verify(properties).setValue(SURVEY_ID, true);
    assertTrue(notification.isExpired());
  }

  public void testNoThanksReportsAndRemembersTheAnswer() {
    final List<AnalyticsData> events = click(notification, "No thanks");

    assertClickEvent(AnalyticsConstants.NOTIFICATION_DISMISS_ID, FlutterSurveyNotifications.PLACE, events);
    assertEmpty(browsed);
    verify(properties).setValue(SURVEY_ID, true);
    assertTrue(notification.isExpired());
  }
}
