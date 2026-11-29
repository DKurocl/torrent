package dev.dkurocl.torrent

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w411dp-h915dp-420dpi")
class MotionSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun interruptedNavigationSettlesOnTheSelectedTab() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[TorrentModel::class.java] }
        compose.onNodeWithText("No transfers yet").assertIsDisplayed()
        compose.runOnUiThread { model.screen = "Search" }
        compose.onNodeWithText("Search Internet Archive and your RSS source.").assertIsDisplayed()

        compose.mainClock.autoAdvance = false
        fun interrupt(action: () -> Unit) {
            compose.runOnUiThread(action)
            compose.mainClock.advanceTimeBy(32)
        }
        interrupt { model.screen = "Transfers" }
        interrupt { model.screen = "Search" }
        interrupt { model.adding = true }
        interrupt { model.closeAdd() }
        interrupt { model.screen = "Transfers" }

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("No transfers yet").assertIsDisplayed()
        compose.onNodeWithText("Search Internet Archive and your RSS source.").assertDoesNotExist()
        compose.onNodeWithText("Magnet or torrent URL").assertDoesNotExist()
    }
}
