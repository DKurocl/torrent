package dev.dkurocl.torrent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w411dp-h915dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionSmokeTest {
    @Test fun interruptedNavigationSettlesOnTheSelectedTab() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val model = ViewModelProvider(activity)[TorrentModel::class.java]
            val view = activity.window.decorView
            fun frameAfter(ms: Long): Bitmap {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
                view.measure(View.MeasureSpec.makeMeasureSpec(840, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, 840, 1920)
                return Bitmap.createBitmap(840, 1920, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
            }
            val transfers = frameAfter(500)
            model.screen = "Search"
            val search = frameAfter(800)
            assertFalse(search.sameAs(transfers))
            model.screen = "Transfers"
            frameAfter(32)
            model.screen = "Search"
            frameAfter(32)
            model.adding = true
            frameAfter(32)
            model.closeAdd()
            frameAfter(32)
            model.screen = "Transfers"
            val settled = frameAfter(1000)
            assertTrue(settled.sameAs(transfers))
        }
    }
}
