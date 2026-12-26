package dev.dkurocl.torrent

import android.app.Application
import android.content.Context
import androidx.core.database.sqlite.transaction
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
data class Meter(
    val id: String, val bytes: Long, val total: Long, val speed: Int = 0,
    val peers: Int? = null, val seeds: Int = 0, val upload: Int = 0,
)

data class RateLimits(val download: Int = 0, val upload: Int = 0) {
    init { require(download >= 0 && upload >= 0) }
}

internal val rateOptions = listOf(0, 128, 256, 512, 1024, 2048, 5120, 10240, 20480, 51200).map { it * 1024 }
internal fun rateLabel(rate: Int) = if (rate == 0) "Unlimited" else "${amount(rate.toLong())}/s"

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
    fun updatePhases(changed: List<Task>) {
        writableDatabase.transaction {
            for (task in changed) {
                val values = ContentValues().apply {
                    put("phase", task.phase.name)
                    put("error", task.error)
                }
                check(update("job", values, "id=?", arrayOf(task.id)) == 1)
            }
        }
    }

    fun write(task: Task, previous: Task?) {
        val db = writableDatabase
        db.transaction {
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
        }
    }
}

class TorrentApplication : Application() {
    val store by lazy { Store(this) }
}

class Store internal constructor(val context: Context) {
    val prefs = context.getSharedPreferences("torrent", Context.MODE_PRIVATE)
    private val db = QueueDb(context)
    val tasks = MutableStateFlow(db.load())
    val meter = MutableStateFlow<Meter?>(null)
    val limits = MutableStateFlow(RateLimits(prefs.getInt("downloadRate", 0), prefs.getInt("uploadRate", 0)))

    fun setLimits(next: RateLimits) {
        prefs.edit().putInt("downloadRate", next.download).putInt("uploadRate", next.upload).apply()
        limits.value = next
    }

    @Synchronized fun pauseQueue(pause: Boolean, reason: String = "") {
        val changed = tasks.value.mapNotNull { task ->
            when {
                pause && task.phase.active -> task.copy(phase = Phase.Paused, error = reason)
                !pause && task.phase == Phase.Paused -> task.copy(phase = Phase.Queued, error = "")
                else -> null
            }
        }
        if (changed.isEmpty()) return
        db.updatePhases(changed)
        val byId = changed.associateBy { it.id }
        tasks.value = tasks.value.map { byId[it.id] ?: it }
    }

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
        val duplicate = tasks.value.any { task ->
            task.phase != Phase.Ready && task.name == draft.name && task.folder == folder &&
                task.files.size == files.size && task.files.indices.all { task.files[it].index == files[it].index } &&
                File(dir(task.id), "metadata").let { it.isFile && it.length() == draft.bytes.size.toLong() &&
                    it.readBytes().contentEquals(draft.bytes) }
        }
        require(!duplicate) { "These files are already in the queue" }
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
        fun get(context: Context): Store = (context.applicationContext as TorrentApplication).store
    }
}
