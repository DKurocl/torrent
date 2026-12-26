package dev.dkurocl.torrent

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w411dp-h915dp-420dpi")
class AndroidFlowTest {
    @Test fun persistsDestinationSnapshotAndExportCheckpoint() {
        val app = RuntimeEnvironment.getApplication()
        val store = Store(app)
        val file = Entry(1, "Series/02.mkv", 100)
        val draft = Draft(byteArrayOf(3, 4), "Season", listOf(file))
        val original = "content://test/tree/series"
        store.add(draft, listOf(file), Category.Series, original)
        val task = store.tasks.value.last()
        store.prefs.edit().putString("Series", "content://test/tree/new").commit()
        val uri = "content://test/document/series/02.mkv"
        store.change(task.id) { it.copy(files = listOf(file.copy(uri = uri, copied = true)), verified = true, phase = Phase.Moving) }
        val db = app.openOrCreateDatabase("queue.db", Context.MODE_PRIVATE, null)
        db.use {
            val query = "SELECT folder,phase,verified,uri,copied FROM job JOIN entry ON job.id=entry.job WHERE job.id=?"
            it.rawQuery(query, arrayOf(task.id)).use { row ->
                assertTrue(row.moveToFirst())
                assertEquals(original, row.getString(0))
                assertEquals("Moving", row.getString(1))
                assertEquals(1, row.getInt(2))
                assertEquals(uri, row.getString(3))
                assertEquals(1, row.getInt(4))
            }
        }
        assertArrayEquals(draft.bytes, File(store.dir(task.id), "metadata").readBytes())
    }

    @Test fun bulkPauseAndResumeKeepFailuresAndCompletedJobsUntouched() {
        val app = RuntimeEnvironment.getApplication()
        val store = Store(app)
        val entry = Entry(0, "film.mkv", 1024)
        val files = listOf(entry)
        fun add(i: Int, phase: Phase) {
            store.add(Draft(byteArrayOf(i.toByte()), "Film $i", files), files, Category.Movies, "content://test/tree/main")
            store.change(store.tasks.value.last().id) { it.copy(phase = phase) }
        }
        add(1, Phase.Downloading)
        add(2, Phase.Queued)
        add(3, Phase.Failed)
        add(4, Phase.Ready)
        store.pauseQueue(true)
        assertEquals(listOf(Phase.Paused, Phase.Paused, Phase.Failed, Phase.Ready), store.tasks.value.takeLast(4).map { it.phase })
        store.pauseQueue(false)
        val restored = Store(app)
        assertEquals(listOf(Phase.Queued, Phase.Queued, Phase.Failed, Phase.Ready), restored.tasks.value.takeLast(4).map { it.phase })
    }

    @Test fun blocksDuplicateSelectionsButAllowsDifferentFilesAndDestinations() {
        val store = Store(RuntimeEnvironment.getApplication())
        val files = listOf(Entry(0, "1.mkv", 100), Entry(1, "2.mkv", 200))
        val draft = Draft(byteArrayOf(7), "Bundle", files)
        fun enqueue(i: Int, dest: String) = store.add(draft, listOf(files[i]), Category.Series, dest)
        enqueue(0, "first")
        assertThrows(IllegalArgumentException::class.java) { enqueue(0, "first") }
        enqueue(1, "first")
        enqueue(0, "other")
        assertEquals(3, store.tasks.value.count { it.name == draft.name })
    }

    @Test fun persistsIndependentSpeedLimits() {
        val app = RuntimeEnvironment.getApplication()
        val store = Store(app)
        val limits = RateLimits(5 * 1024 * 1024, 128 * 1024)
        store.setLimits(limits)
        assertEquals(limits, Store(app).limits.value)
        assertEquals("Unlimited", rateLabel(0))
        assertEquals("128 KiB/s", rateLabel(limits.upload))
        assertThrows(IllegalArgumentException::class.java) { RateLimits(-1) }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun opensPixelTransferScreen() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val root = controller.get().window.decorView
            val width = 1080; val height = 2400
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, width, height)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
            assertTrue(root.isShown)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val out = File("build/reports/pixel/Transfers.png").apply { parentFile!!.mkdirs() }
            out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(out.length() > 4000)
        }
    }
}
