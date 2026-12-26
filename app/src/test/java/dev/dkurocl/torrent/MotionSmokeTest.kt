package dev.dkurocl.torrent

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import org.junit.Assert.*
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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

    @Test fun offersTheSameSearchAfterClosingVerification() {
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[TorrentModel::class.java] }
        compose.runOnIdle {
            vm.chooseTracker(Tracker.X)
            vm.preferSite(true)
            vm.prepareSearch("Linux Mint")
            vm.runSearch()
            assertEquals("https://1337x.to/search/Linux%20Mint/1/", vm.site?.url)
            vm.closeSite()
            assertEquals("Linux Mint", vm.history.first())
        }
        compose.onNodeWithText("Open in Torrent").assertIsDisplayed()
        compose.onNodeWithText("Seeded only").assertDoesNotExist()
        compose.onNodeWithText("Open in browser").assertIsDisplayed()
    }

    @Test fun preparesSharedTitleWithoutSendingIt() {
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[TorrentModel::class.java] }
        compose.runOnIdle {
            vm.clearHistory()
            assertTrue(vm.history.isEmpty())
            vm.prepareSearch("  Big Buck Bunny  ")
            assertEquals("Search", vm.screen)
            assertEquals("Big Buck Bunny", vm.query)
            assertTrue(vm.pending.isEmpty())
            assertTrue(vm.searched.isEmpty())
            assertTrue(vm.history.isEmpty())
            assertFalse(vm.store.prefs.contains("recent"))
        }
        compose.onNodeWithText("Big Buck Bunny").assertIsDisplayed()
    }

    @Test fun narrowsReleasesLocallyAndPinsSearchIndependentlyOfHistory() {
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[TorrentModel::class.java] }
        compose.runOnIdle {
            vm.chooseTracker(Tracker.X)
            vm.screen = "Search"
            vm.query = "Blender"
            vm.searched = vm.query
            vm.results[Tracker.X] = SourceResults(Tracker.X, listOf(
                Hit("Film 2160p", Tracker.X, "1", seeds = 8), Hit("Film 720p", Tracker.X, "2", seeds = 2)))
        }
        compose.onNodeWithContentDescription("Pin search").performClick()
        compose.onNodeWithText("4K").performClick()
        compose.onNodeWithText("Film 2160p").assertIsDisplayed()
        compose.onNodeWithText("Film 720p").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(vm.pending.isEmpty())
            vm.clearHistory()
            vm.editSearch("")
            assertTrue(vm.savedQueries.contains("Blender"))
        }
        compose.onNodeWithContentDescription("Unpin Blender").performClick()
        compose.runOnIdle { assertFalse(vm.savedQueries.contains("Blender")) }
    }
}
