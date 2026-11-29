package dev.dkurocl.torrent

import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.content.ContentProvider
import android.content.ContentValues
import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExportFlowTest {
    @Test fun partialCopyRetriesWithoutReplacingAnExistingEpisode() {
        val app = RuntimeEnvironment.getApplication()
        val authority = "dev.dkurocl.torrent.test.files"
        val provider = TestFiles()
        val info = ProviderInfo().apply {
            this.authority = authority; exported = true; grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        }
        provider.attachInfo(app, info)
        ShadowContentResolver.registerProviderInternal(authority, provider)
        val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
        app.grantUriPermission(app.packageName, tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        val store = Store(app)
        val payload = ByteArray(512 * 1024) { (it % 251).toByte() }
        val entry = Entry(1, "Season/02.mkv", payload.size.toLong())
        store.add(Draft(byteArrayOf(1), "Season", listOf(entry)), listOf(entry), Category.Series, tree.toString())
        val id = store.tasks.value.last().id
        store.change(id) { it.copy(phase = Phase.Moving, verified = true) }
        val stage = File(store.stage(id), entry.path)
        stage.parentFile!!.mkdirs(); stage.writeBytes(payload)
        val existing = File(provider.root, entry.path)
        existing.parentFile!!.mkdirs(); existing.writeText("original")
        val exporter = Exporter(store)
        val first = store.tasks.value.last()
        assertThrows(InterruptedException::class.java) {
            exporter.copy(first, {}, { throw InterruptedException("Paused") })
        }
        val interrupted = store.tasks.value.last()
        assertTrue(stage.isFile)
        assertFalse(interrupted.files.single().copied)
        assertTrue(interrupted.files.single().uri.isNotEmpty())
        exporter.copy(interrupted, {}, {})
        assertEquals("original", existing.readText())
        assertArrayEquals(payload, File(existing.parentFile, "02 (2).mkv").readBytes())
        assertEquals(2, existing.parentFile!!.listFiles()!!.size)
        assertFalse(stage.exists())
        assertEquals(Phase.Ready, store.tasks.value.last().phase)
    }
}

private class TestFiles : ContentProvider() {
    lateinit var root: File
    override fun onCreate(): Boolean { root = File(context!!.cacheDir, "export-test").apply { mkdirs() }; return true }
    private fun file(id: String): File = if (id == "root") root else File(root, id.removePrefix("root/"))
    private fun id(file: File) = if (file == root) "root" else "root/" + file.relativeTo(root).invariantSeparatorsPath
    private fun rows(projection: Array<out String>?, files: List<File>): Cursor {
        val cols = projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS, Document.COLUMN_SIZE)
        return MatrixCursor(cols).apply {
            for (f in files.filter(File::exists)) addRow(cols.map { column -> when (column) {
                Document.COLUMN_DOCUMENT_ID -> id(f)
                Document.COLUMN_DISPLAY_NAME -> f.name
                Document.COLUMN_MIME_TYPE -> if (f.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream"
                Document.COLUMN_FLAGS -> if (f.isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
                Document.COLUMN_SIZE -> f.length()
                else -> null
            } })
        }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
        val f = file(DocumentsContract.getDocumentId(uri))
        return rows(projection, if (uri.lastPathSegment == "children") f.listFiles().orEmpty().toList() else listOf(f))
    }
    override fun getType(uri: Uri): String = if (file(DocumentsContract.getDocumentId(uri)).isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream"
    override fun openFile(uri: Uri, mode: String) = ParcelFileDescriptor.open(file(DocumentsContract.getDocumentId(uri)), ParcelFileDescriptor.parseMode(mode))
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        require(method == "android:createDocument")
        val parent = extras!!.getParcelable("uri", Uri::class.java)!!
        val output = File(file(DocumentsContract.getDocumentId(parent)), extras.getString(Document.COLUMN_DISPLAY_NAME)!!)
        check(if (extras.getString(Document.COLUMN_MIME_TYPE) == Document.MIME_TYPE_DIR) output.mkdir() else output.createNewFile())
        return Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(parent, id(output))) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = error("unsupported")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
}
