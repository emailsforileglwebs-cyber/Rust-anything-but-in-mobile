package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `app name matches Rust Anything`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Rust Anything", appName)
    assertEquals("Created by: emailsforileglwebs-cyber", context.getString(R.string.author_credit))
  }

  @Test
  fun `main navigation switches across all five core screens`() {
    composeTestRule.mainClock.advanceTimeBy(1200)
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("home_screen").assertIsDisplayed()

    composeTestRule.onNodeWithTag("nav_tab_projects").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("projects_screen").assertIsDisplayed()

    composeTestRule.onNodeWithTag("nav_tab_transform").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("transform_empty_screen").assertIsDisplayed()

    composeTestRule.onNodeWithTag("nav_tab_build").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("build_screen").assertIsDisplayed()

    composeTestRule.onNodeWithTag("nav_tab_settings").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_screen").assertIsDisplayed()
    composeTestRule.onNodeWithText("Settings & Diagnostics").assertIsDisplayed()
  }
}
