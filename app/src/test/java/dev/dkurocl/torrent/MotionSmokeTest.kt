package dev.dkurocl.torrent

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import org.junit.Assert.*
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
        compose.onNodeWithText("Search torrents").assertIsDisplayed()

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
        compose.onNodeWithText("Search torrents").assertDoesNotExist()
        compose.onNodeWithText("Magnet or torrent URL").assertDoesNotExist()
    }

    @Test fun filtersLoadedSourcesWithoutAnotherRequestAndClearsStaleResults() {
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[TorrentModel::class.java] }
        compose.runOnIdle {
            vm.screen = "Search"
            vm.query = "Linux"
            vm.chooseTracker(null)
            vm.searched = vm.query
            vm.results[Tracker.X] = SourceResults(Tracker.X, emptyList(), "Server returned HTTP 403")
            vm.results[Tracker.NYAA] = SourceResults(Tracker.NYAA, listOf(
                Hit("Live ISO", Tracker.NYAA, "1", seeds = 5), Hit("Old ISO", Tracker.NYAA, "2", seeds = 0)))
        }
        compose.onNodeWithText("Website").assertIsDisplayed()
        compose.onNodeWithText("Nyaa").performClick()
        compose.onNodeWithText("Website").assertDoesNotExist()
        compose.onNodeWithText("Old ISO").assertIsDisplayed()
        compose.onNodeWithText("Seeded only").performClick()
        compose.onNodeWithText("Old ISO").assertDoesNotExist()
        compose.onNodeWithText("Live ISO").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(vm.pending.isEmpty())
            vm.editSearch("New")
            assertTrue(vm.results.isEmpty())
            assertTrue(vm.searched.isEmpty())
        }
        compose.onNodeWithText("Live ISO").assertDoesNotExist()
    }
}
