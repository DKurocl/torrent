package dev.dkurocl.torrent

import android.util.Log
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.SaveResumeDataAlert
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Snapshot on the transfer worker. The alert callback copies data before its native lifetime ends. */
internal fun saveResume(session: SessionManager, handle: TorrentHandle, file: File) {
    val done = CountDownLatch(1)
    val bytes = AtomicReference<ByteArray>()
    val listener = object : AlertListener {
        override fun types() = intArrayOf(AlertType.SAVE_RESUME_DATA.swig(), AlertType.SAVE_RESUME_DATA_FAILED.swig())
        override fun alert(alert: Alert<*>) {
            try {
                if (alert is SaveResumeDataAlert) bytes.set(AddTorrentParams.writeResumeDataBuf(alert.params()))
            } finally { done.countDown() }
        }
    }
    session.addListener(listener)
    try {
        handle.saveResumeData(TorrentHandle.FLUSH_DISK_CACHE)
        if (!done.await(3, TimeUnit.SECONDS)) return
        val snapshot = bytes.get() ?: return
        val pending = File(file.parentFile, "resume.tmp")
        pending.writeBytes(snapshot)
        Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (e: Exception) {
        Log.w("Torrent", "Could not save fast-resume data", e)
    } finally { session.removeListener(listener) }
}
