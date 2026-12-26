package dev.dkurocl.torrent

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.util.UUID

enum class Category { Series, Movies, Other }
enum class Phase { Queued, Downloading, Moving, Paused, Failed, Ready }
data class Entry(val index: Int, val path: String, val size: Long, val uri: String = "", val copied: Boolean = false)
data class Draft(val bytes: ByteArray, val name: String, val entries: List<Entry>)
data class Task(val id: String, val name: String, val category: Category, val folder: String,
    val files: List<Entry>, val phase: Phase, val error: String = "", val verified: Boolean = false) {
    val size = files.sumOf { it.size }
}
data class Meter(val id: String, val bytes: Long, val total: Long, val speed: Int = 0)
val Phase.active get() = this == Phase.Queued || this == Phase.Downloading || this == Phase.Moving

fun safeParts(path: String): List<String> = path.split('/').also { parts ->
    require(parts.isNotEmpty() && parts.all { it.isNotBlank() && it != "." && it != ".." &&
        '\\' !in it && it.none(Char::isISOControl) }) { "Unsupported file path in torrent" }
}
fun folderLabel(uri: String) = Uri.decode(uri.substringAfterLast('/')).substringAfter(':').ifBlank { "Selected folder" }

private class QueueDb(context: Context) : SQLiteOpenHelper(context, "queue.db", null, 1) {
    init { setWriteAheadLoggingEnabled(true) }
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE job (id TEXT PRIMARY KEY, name TEXT, category TEXT, folder TEXT, phase TEXT, error TEXT, verified INTEGER)")
        db.execSQL("CREATE TABLE entry (job TEXT REFERENCES job(id) ON DELETE CASCADE, idx INTEGER, path TEXT, size INTEGER, uri TEXT, copied INTEGER, PRIMARY KEY(job, idx))")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    fun load(): List<Task> {
        val entries = mutableMapOf<String, MutableList<Entry>>()
        readableDatabase.rawQuery("SELECT job,idx,path,size,uri,copied FROM entry ORDER BY job,idx", null).use { c ->
            while (c.moveToNext()) entries.getOrPut(c.getString(0)) { mutableListOf() } +=
                Entry(c.getInt(1), c.getString(2), c.getLong(3), c.getString(4), c.getInt(5) != 0)
        }
        return buildList {
            readableDatabase.rawQuery("SELECT id,name,category,folder,phase,error,verified FROM job ORDER BY rowid", null).use { c ->
                while (c.moveToNext()) add(Task(c.getString(0), c.getString(1), Category.valueOf(c.getString(2)),
                    c.getString(3), entries[c.getString(0)].orEmpty(), Phase.valueOf(c.getString(4)), c.getString(5), c.getInt(6) != 0))
            }
        }
    }
    fun delete(id: String) { writableDatabase.delete("job", "id=?", arrayOf(id)) }
    fun write(task: Task, previous: Task?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val row = ContentValues().apply {
                put("id", task.id); put("name", task.name); put("category", task.category.name); put("folder", task.folder)
                put("phase", task.phase.name); put("error", task.error); put("verified", task.verified)
            }
            if (previous == null) db.insertOrThrow("job", null, row)
            else db.update("job", row, "id=?", arrayOf(task.id))
            if (previous?.files !== task.files) task.files.forEachIndexed { pos, e ->
                if (previous?.files?.getOrNull(pos) != e) {
                    val values = ContentValues().apply {
                        put("job", task.id); put("idx", e.index); put("path", e.path); put("size", e.size)
                        put("uri", e.uri); put("copied", e.copied)
                    }
                    check(db.insertWithOnConflict("entry", null, values, SQLiteDatabase.CONFLICT_REPLACE) >= 0)
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}

class Store internal constructor(val context: Context) {
    val prefs = context.getSharedPreferences("torrent", Context.MODE_PRIVATE)
    private val db = QueueDb(context)
    val tasks = MutableStateFlow(db.load())
    val meter = MutableStateFlow<Meter?>(null)
    fun dir(id: String) = File(context.filesDir, "jobs/$id")
    fun stage(id: String) = File(dir(id), "payload")
    @Synchronized fun change(id: String, edit: (Task) -> Task) {
        val old = tasks.value.firstOrNull { it.id == id } ?: return
        val updated = edit(old)
        if (old === updated) return
        db.write(updated, old)
        tasks.value = tasks.value.map { if (it.id == id) updated else it }
    }
    private var runningId: String? = null
    @Synchronized fun claim(id: String): Boolean {
        if (runningId != null || tasks.value.none { it.id == id && it.phase.active }) return false
        runningId = id
        return true
    }
    @Synchronized fun release(id: String) {
        if (runningId == id) runningId = null
        if (tasks.value.none { it.id == id }) dir(id).deleteRecursively()
    }
    @Synchronized fun remove(id: String) {
        if (tasks.value.none { it.id == id && !it.phase.active }) return
        db.delete(id)
        tasks.value = tasks.value.filterNot { it.id == id }
        if (runningId != id) dir(id).deleteRecursively()
    }
    @Synchronized fun add(draft: Draft, files: List<Entry>, category: Category, folder: String) {
        require(files.isNotEmpty() && folder.isNotBlank())
        val id = UUID.randomUUID().toString()
        check(dir(id).mkdirs())
        try {
            File(dir(id), "metadata").writeBytes(draft.bytes)
            val task = Task(id, draft.name, category, folder, files, Phase.Queued)
            db.write(task, null)
            tasks.value = tasks.value + task
        } catch (e: Exception) { dir(id).deleteRecursively(); throw e }
    }
    companion object {
        @Volatile private var instance: Store? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }
}
