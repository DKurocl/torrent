package dev.dkurocl.torrent

import android.content.Context
import android.net.Uri
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.FileStorage
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

fun InputStream.readLimited(limit: Int): ByteArray = use { input ->
    val out = ByteArrayOutputStream()
    val block = ByteArray(16384)
    while (true) {
        val count = input.read(block)
        if (count < 0) break
        require(out.size() + count <= limit) { "Response exceeds the size limit" }
        out.write(block, 0, count)
    }
    out.toByteArray()
}

internal class BrowserRequired(message: String = "Site verification required") : java.io.IOException(message)

fun getBytes(url: String, limit: Int): ByteArray {
    require(Uri.parse(url).scheme == "https") { "Use an HTTPS address" }
    val conn = URL(url).openConnection() as HttpURLConnection
    return try {
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        conn.setRequestProperty("User-Agent", "Torrent-Pixel/0.4")
        if (conn.responseCode == 403 || conn.getHeaderField("cf-mitigated") == "challenge") throw BrowserRequired()
        check(conn.responseCode in 200..299) { "Server returned HTTP ${conn.responseCode}" }
        conn.inputStream.readLimited(limit)
    } finally { conn.disconnect() }
}
fun preview(context: Context, source: String): Draft {
    val limit = 8 * 1024 * 1024
    val bytes = when (Uri.parse(source).scheme) {
        "magnet" -> {
            val temp = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "metadata").toFile()
            val session = SessionManager()
            try {
                session.start()
                session.startDht()
                session.fetchMagnet(source, 60, temp) ?: error("No peer supplied metadata. Try again or open a .torrent file.")
            } finally { session.stop(); temp.deleteRecursively() }
        }
        "content" -> context.contentResolver.openInputStream(Uri.parse(source))?.readLimited(limit)
            ?: error("Cannot read this document")
        "https" -> getBytes(source, limit)
        else -> error("Enter a magnet link or an HTTPS link to a torrent file")
    }
    require(bytes.size <= limit)
    return parseMetadata(bytes)
}

internal fun parseMetadata(bytes: ByteArray): Draft {
    val info = TorrentInfo(bytes)
    require(info.isValid) { "Invalid torrent metadata" }
    val storage = info.files()
    require(storage.numFiles() in 1..20000) { "Unsupported number of files" }
    val entries = (0 until storage.numFiles()).mapNotNull { i ->
        require(!storage.fileFlags(i).and_(FileStorage.FLAG_SYMLINK).non_zero()) { "Linked paths are unsupported" }
        if (storage.padFileAt(i)) null else {
            val path = storage.filePath(i)
            safeParts(path)
            Entry(i, path, storage.fileSize(i))
        }
    }
    require(entries.isNotEmpty()) { "Torrent has no selectable files" }
    return Draft(bytes, info.name(), entries)
}
