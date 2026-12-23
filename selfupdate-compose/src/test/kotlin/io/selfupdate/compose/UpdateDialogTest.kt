package io.selfupdate.compose

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.selfupdate.core.UpdateError
import io.selfupdate.core.UpdateErrorCode
import io.selfupdate.core.UpdateInfo
import io.selfupdate.core.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UpdateDialogTest {
    @get:Rule val compose = createComposeRule()
    private val clicks = mutableListOf<String>()
    private val state = mutableStateOf<UpdateState>(UpdateState.Idle)

    private val actions = object : UpdateActions {
        override fun onDownload() { clicks += "download" }
        override fun onInstall() { clicks += "install" }
        override fun onCancelDownload() { clicks += "cancel" }
        override fun onLater() { clicks += "later" }
        override fun onIgnore() { clicks += "ignore" }
    }

    private fun info(mandatory: Boolean = false) = UpdateInfo.Builder().setVersionCode(2).setVersionName("2.0")
        .setDownloadUrl("https://example.com/a.apk").setReleaseNotes("Better").setMandatory(mandatory).build()

    private fun click(text: String) = compose.onNodeWithText(text).performClick()
    private fun absent(text: String) = compose.onNodeWithText(text).assertDoesNotExist()

    @Test fun walksThroughTheStates() {
        compose.setContent { UpdateDialog(state.value, actions) }
        absent("Update available")

        state.value = UpdateState.UpdateAvailable(info())
        compose.onNodeWithText("Version 2.0").assertIsDisplayed()
        compose.onNodeWithText("Better").assertIsDisplayed()
        click("Download"); click("Later"); click("Skip this version")

        state.value = UpdateState.Downloading(info(), 1, 4)
        compose.onNodeWithText("25%").assertIsDisplayed()
        click("Cancel")

        state.value = UpdateState.ReadyToInstall(info())
        click("Install")

        state.value = UpdateState.Failed(UpdateError(UpdateErrorCode.NETWORK_ERROR, "x"), info())
        click("Try again")
        assertEquals(listOf("download", "later", "ignore", "cancel", "install", "download"), clicks)
    }

    @Test fun mandatoryUpdatesCannotBeDismissed() {
        state.value = UpdateState.UpdateAvailable(info(mandatory = true))
        compose.setContent { UpdateDialog(state.value, actions) }
        compose.onNodeWithText("Update required").assertIsDisplayed()
        absent("Later")
        absent("Skip this version")
    }
}
