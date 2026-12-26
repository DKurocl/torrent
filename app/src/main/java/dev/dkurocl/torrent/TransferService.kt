package dev.dkurocl.torrent

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import kotlinx.coroutines.*
import org.libtorrent4j.*
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.util.concurrent.CancellationException

class TransferService : Service() {
    private val store by lazy { Store.get(this) }
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var worker: Job? = null
    private var latestStart = 0
    private var lastNotice = 0L
    private var noticeState: Triple<String, Phase, Int>? = null
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Transfers", NotificationManager.IMPORTANCE_LOW))
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStart = startId
        if (worker?.isActive != true) {
            startForeground(NOTICE, notification(null, null))
            noticeState = null
        }
        if (intent?.action == PAUSE) {
            val id = intent.getStringExtra("id")
            if (id != null) store.change(id) { if (it.phase.active) it.copy(phase = Phase.Paused) else it }
        }
        if (worker?.isActive != true) worker = scope.launch {
            while (true) {
                val next = store.tasks.value.firstOrNull { it.phase.active } ?: break
                withContext(Dispatchers.IO) {
                    if (store.claim(next.id)) try { runTransfer(next) } finally { store.release(next.id) }
                }
            }
            store.meter.value = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelfResult(latestStart)
        }
        return START_STICKY
    }
    private suspend fun runTransfer(task: Task) {
        val context = currentCoroutineContext()
        fun checkActive() {
            context.ensureActive()
            if (store.tasks.value.none { it.id == task.id && it.phase.active }) throw InterruptedException()
        }
        try {
            checkActive()
            if (!task.verified) {
                store.change(task.id) { if (it.phase.active) it.copy(phase = Phase.Downloading) else it }
                download(task, ::checkActive)
                checkActive()
                store.change(task.id) { it.copy(verified = true) }
            }
            store.change(task.id) { if (it.phase.active) it.copy(phase = Phase.Moving) else it }
            checkActive()
            val moving = store.tasks.value.firstOrNull { it.id == task.id && it.phase == Phase.Moving } ?: return
            update(moving, Meter(task.id, 0, task.size), true)
            var previous = 0L
            Exporter(store).copy(moving, ::checkActive) { bytes ->
                val now = SystemClock.elapsedRealtime()
                if (now - previous >= 500 || bytes == task.size) {
                    update(moving, Meter(task.id, bytes, task.size))
                    previous = now
                }
            }
        } catch (e: InterruptedException) { /* User paused; keep staging. */ }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { store.change(task.id) {
            if (it.phase.active) it.copy(phase = Phase.Failed, error = e.message ?: "Transfer failed") else it
        } }
    }
    private suspend fun download(task: Task, checkActive: () -> Unit) {
        val info = TorrentInfo(File(store.dir(task.id), "metadata"))
        val selected = task.files.map { it.index }.toSet()
        val priorities = Array(info.numFiles()) { if (it in selected) Priority.DEFAULT else Priority.IGNORE }
        val directory = store.stage(task.id).apply { mkdirs() }
        val session = SessionManager()
        val resumeFile = File(store.dir(task.id), "resume")
        var activeHandle: TorrentHandle? = null
        var finished = false
        var lastSnapshot = SystemClock.elapsedRealtime()
        val downloading = task.copy(phase = Phase.Downloading)
        var applied: RateLimits? = null
        fun applyLimits() {
            val next = store.limits.value
            if (next == applied) return
            session.downloadRateLimit(next.download)
            session.uploadRateLimit(next.upload)
            applied = next
        }
        try {
            session.start()
            applyLimits()
            session.startDht()
            session.download(info, directory, resumeFile.takeIf { it.isFile }, priorities, null, torrent_flags_t())
            var missing = 0
            while (true) {
                checkActive()
                applyLimits()
                val handle = activeHandle ?: session.find(info.infoHash())
                if (handle != null && handle.isValid) {
                    activeHandle = handle
                    val status = handle.status(true)
                    check(!status.errorCode().isError) { status.errorCode().message }
                    update(downloading, Meter(task.id, status.totalWantedDone(), task.size, status.downloadPayloadRate(),
                        status.numPeers(), status.numSeeds(), status.uploadPayloadRate()))
                    if (status.isFinished && status.totalWantedDone() >= task.size) {
                        finished = true
                        break
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastSnapshot >= 90_000 && handle.needSaveResumeData()) {
                        saveResume(session, handle, resumeFile)
                        lastSnapshot = now
                    }
                } else { check(++missing < 30) { "Could not start the torrent session" } }
                delay(1000)
            }
        } finally {
            try {
                if (!finished) activeHandle?.takeIf { it.isValid }?.let { saveResume(session, it, resumeFile) }
            } finally { session.stop() }
        }
    }
    private fun update(task: Task, meter: Meter, force: Boolean = false) {
        store.meter.value = meter
        val now = SystemClock.elapsedRealtime()
        val state = Triple(task.id, task.phase, percent(meter.bytes, meter.total))
        if (force || state.first != noticeState?.first || state.second != noticeState?.second ||
            (state != noticeState && now - lastNotice >= 2000) || now - lastNotice >= 10000) {
            manager.notify(NOTICE, notification(task, meter))
            noticeState = state
            lastNotice = now
        }
    }
    private fun notification(task: Task?, meter: Meter?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_transfer)
            .setContentTitle(task?.name ?: "Torrent").setContentIntent(open).setOnlyAlertOnce(true)
            .setOngoing(true).addExtras(android.os.Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
        if (task != null && meter != null) {
            val pct = percent(meter.bytes, meter.total)
            val detail = if (task.phase == Phase.Downloading) rateLabelForTransfer(meter) else folderLabel(task.folder)
            builder.setShortCriticalText("$pct%").setStyle(Notification.ProgressStyle()
                .addProgressSegment(Notification.ProgressStyle.Segment(100)).setProgress(pct))
                .setContentText("${task.phase.name} · $pct% · $detail")
            val pause = Intent(this, TransferService::class.java).setAction(PAUSE).putExtra("id", task.id)
            builder.addAction(Notification.Action.Builder(null, "Pause",
                PendingIntent.getService(this, 1, pause, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
        }
        return builder.build()
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        store.pauseQueue(true, "Android paused background transfers. Resume when ready.")
        stopSelf()
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    companion object {
        private const val NOTICE = 9
        private const val CHANNEL = "transfers"
        private const val PAUSE = "pause"
        fun wake(context: Context) { context.startForegroundService(Intent(context, TransferService::class.java)) }
    }
}
internal fun percent(done: Long, total: Long) = if (total <= 0) 0 else (done.toDouble() / total * 100).toInt().coerceIn(0, 100)

internal fun rateLabelForTransfer(meter: Meter): String = when {
    meter.speed > 0 -> "${amount(meter.speed.toLong())}/s"
    meter.peers == 0 -> "Finding peers"
    else -> "Waiting for data"
}
