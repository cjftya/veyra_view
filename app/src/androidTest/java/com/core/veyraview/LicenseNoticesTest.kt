package com.core.veyraview

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class LicenseNoticesTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun settingsOpensBundledNoticesAndRestoresDocumentNavigation() {
        compose.onNodeWithContentDescription(label(R.string.gallery_options)).performClick()
        compose.onNodeWithText(label(R.string.gallery_settings)).performClick()
        compose.onNodeWithText(label(R.string.licenses_title)).performClick()

        val fast = hasText("Smart Lens Fast")
        val list = compose.onNode(hasScrollToNodeAction())
        compose.waitUntilExactlyOneExists(hasText(label(R.string.licenses_models)), 10_000)
        list.performScrollToNode(fast)
        compose.onNode(fast).performClick()
        compose.onNodeWithText(label(R.string.licenses_license)).performClick()
        val copyright = hasText("Redistribution and use in source and binary forms", substring = true)
        compose.waitUntilDoesNotExist(hasText(label(R.string.licenses_loading)), 10_000)
        list.performScrollToNode(copyright)
        compose.onNode(copyright).assertExists()

        compose.runOnUiThread { activeActivity().recreate() }
        compose.waitUntilExactlyOneExists(copyright, 10_000)

        compose.runOnUiThread { activeActivity().onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(label(R.string.licenses_documents)).assertExists()
        compose.runOnUiThread { activeActivity().onBackPressedDispatcher.onBackPressed() }
        list.performScrollToNode(hasText("Smart Lens Ultra"))
        val onnx = hasText("ONNX Runtime")
        list.performScrollToNode(onnx)
        compose.onNode(onnx).performClick()
        val thirdParty = hasText(label(R.string.licenses_third_party))
        list.performScrollToNode(thirdParty)
        compose.onNode(thirdParty).performClick()
        compose.waitUntilExactlyOneExists(onnx, 10_000)
        compose.onNodeWithText(label(R.string.licenses_document_error)).assertDoesNotExist()

        compose.onNodeWithContentDescription(label(R.string.settings_back)).performClick()
        compose.onNodeWithContentDescription(label(R.string.settings_back)).performClick()
        compose.runOnUiThread { activeActivity().onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(label(R.string.settings_about)).performClick()
        compose.onNodeWithText(BuildConfig.VERSION_NAME).assertExists()
        compose.onNodeWithText(label(R.string.settings_permissions)).performClick()
        compose.onNodeWithText(label(R.string.settings_permission_manage)).assertExists()
        compose.runOnUiThread { activeActivity().onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(BuildConfig.VERSION_NAME).assertExists()
    }

    private fun activeActivity(): ComponentActivity = ActivityLifecycleMonitorRegistry.getInstance()
        .getActivitiesInStage(Stage.RESUMED).single() as ComponentActivity

    private fun label(id: Int): String = compose.activity.getString(id)
}
