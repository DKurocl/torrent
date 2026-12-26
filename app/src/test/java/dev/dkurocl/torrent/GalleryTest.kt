package dev.dkurocl.torrent

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.Density
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w411dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun light() = render("light", 1f)
    @Test @Config(qualifiers = "+night") fun dark() = render("dark", 1f)
    @Test fun large() = render("large", 2f)

    private fun render(mode: String, scale: Float) {
        val model = TorrentModel(RuntimeEnvironment.getApplication())
        model.store.tasks.value = emptyList()
        model.store.meter.value = null
        model.chooseTracker(Tracker.X)
        val folder = File("build/reports/ui-previews").apply { mkdirs() }
        val files = listOf(Entry(0, "Big Buck Bunny/Film.mkv", 850_000_000),
            Entry(1, "Big Buck Bunny/English.srt", 12450), Entry(2, "License.txt", 1024))
        fun capture(screen: String) {
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            folder.resolve("$screen-$mode.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                TorrentApp(model)
            }
        }
        capture("Home")
        compose.runOnIdle {
            model.screen = "Search"
            model.query = "Big Buck Bunny"
            model.history = listOf("Debian", "Ubuntu")
            if ("Blender" !in model.savedQueries) model.pinQuery("Blender")
        }
        capture("Search")
        compose.runOnIdle {
            model.chooseTracker(null)
            model.searched = model.query
            model.results.putAll(listOf(
                SourceResults(Tracker.X, listOf(Hit("Big Buck Bunny (2008) 2160p", Tracker.X, "1", "6.2 GB", 530, 42, "https://example.org"))),
                SourceResults(Tracker.NYAA, listOf(Hit("Big Buck Bunny [1080p] WebM", Tracker.NYAA, "2", "3.7 GiB", 128, 6, "https://example.org"))),
                SourceResults(Tracker.RU, listOf(Hit("Big Buck Bunny 720p", Tracker.RU, "3", "8.2 GiB", 61, 4)))
            ).associateBy { it.source })
        }
        capture("Results")
        compose.runOnIdle {
            model.chooseTracker(Tracker.X)
            model.results[Tracker.X] = SourceResults(Tracker.X, emptyList(), "Site verification required", needsBrowser = true)
        }
        capture("Verification")
        compose.runOnIdle { model.screen = "Settings" }
        capture("Settings")
        compose.onNodeWithText("Download limit").performScrollTo().performClick()
        capture("Limits")
        compose.onNodeWithText("Download limit").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.runOnIdle { model.screen = "Transfers"; model.adding = true }
        capture("Add")
        compose.runOnIdle {
            model.draft = Draft(byteArrayOf(1), "Big Buck Bunny", files)
            model.selected = setOf(0, 1)
            model.category = Category.Movies
            model.folders = mapOf(Category.Movies to "content://test/tree/Movies")
        }
        capture("Files")
        compose.runOnIdle {
            model.closeAdd()
            val task = Task("1", "Big Buck Bunny", Category.Movies, "Movies", files, Phase.Downloading)
            model.store.tasks.value = listOf(task, task.copy(id = "2", name = "Debian Live", phase = Phase.Ready, category = Category.Other, folder = "Downloads"))
            model.store.meter.value = Meter(task.id, 512_000_000, task.size, 4_200_000, 24, 9, 512_000)
        }
        capture("Transfers")
        compose.onNodeWithTag("transfers")
            .performScrollToNode(hasText("Open"))
        compose.onNodeWithText("Open").performScrollTo().performClick()
        compose.onNodeWithText("Open file").assertExists()
        capture("Open")
        model.store.tasks.value = emptyList()
        model.store.meter.value = null
    }
}
