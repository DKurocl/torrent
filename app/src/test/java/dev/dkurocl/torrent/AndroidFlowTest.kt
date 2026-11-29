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
        val store = Store.get(app)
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
            val out = File("build/reports/pixel/Transfers.png").apply { parentFile.mkdirs() }
            out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(out.length() > 4000)
        }
    }
}
