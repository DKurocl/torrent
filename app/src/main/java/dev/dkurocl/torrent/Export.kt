package dev.dkurocl.torrent

import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File

fun mime(path: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
    path.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

class Exporter(private val store: Store) {
    fun copy(task: Task, checkActive: () -> Unit, report: (Long) -> Unit) {
        val root = DocumentFile.fromTreeUri(store.context, Uri.parse(task.folder))
        check(root != null && root.isDirectory) { "Folder unavailable. Restore folder access and retry." }
        val parent = store.stage(task.id).canonicalFile
        val dirs = mutableMapOf("" to root)
        val buffer = ByteArray(256 * 1024)
        var done = 0L
        for (entry in task.files) {
            checkActive()
            val parts = safeParts(entry.path)
            val existing = entry.uri.takeIf { it.isNotBlank() }?.let {
                DocumentFile.fromSingleUri(store.context, Uri.parse(it))
            }
            if (entry.copied && existing?.exists() == true && existing.length() == entry.size) {
                done += entry.size
                report(done)
                continue
            }
            val file = File(parent, entry.path).canonicalFile
            require(file.toPath().startsWith(parent.toPath()) && file.isFile && file.length() == entry.size) {
                "Downloaded file unavailable: ${entry.path}"
            }
            var folder: DocumentFile = root
            var key = ""
            for (part in parts.dropLast(1)) {
                key += "/$part"
                folder = dirs.getOrPut(key) {
                    folder.findFile(part)?.also { check(it.isDirectory) { "A file blocks the folder $part" } }
                        ?: folder.createDirectory(part) ?: error("Could not create $part")
                }
            }
            val document = existing?.takeIf { it.exists() } ?: run {
                val name = availableName(parts.last()) { folder.findFile(it) != null }
                folder.createFile(mime(name), name) ?: error("Could not create $name")
            }
            val target = entry.copy(uri = document.uri.toString(), copied = false)
            checkpoint(task.id, target)
            val stream = store.context.contentResolver.openOutputStream(document.uri, "wt")
                ?: error("Could not open destination")
            stream.use { out ->
                file.inputStream().use { input ->
                    while (true) {
                        checkActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        report(done)
                    }
                }
            }
            check(document.length() == entry.size) { "Destination size mismatch. Retry the transfer." }
            checkpoint(task.id, target.copy(copied = true))
        }
        checkActive()
        store.change(task.id) { if (it.phase.active) it.copy(phase = Phase.Ready) else it }
        if (store.tasks.value.any { it.id == task.id && it.phase == Phase.Ready }) parent.deleteRecursively()
    }
    private fun checkpoint(id: String, entry: Entry) = store.change(id) { current ->
        current.copy(files = current.files.map { if (it.index == entry.index) entry else it })
    }
}
internal fun availableName(name: String, exists: (String) -> Boolean): String {
    if (!exists(name)) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    var index = 2
    while (true) {
        val candidate = "${name.take(dot)} ($index)${name.drop(dot)}"
        if (!exists(candidate)) return candidate
        index++
    }
}
