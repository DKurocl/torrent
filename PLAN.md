# Torrent for Pixel
A personal, English-language BitTorrent client for Pixel 10 Pro. The first release follows one job from search or a shared magnet through to a playable episode in the user's own folder.

## Delivery order

| Stage | Work | Acceptance |
|---|---|---|
| 1. File routing | Remember a system-picked destination for Series, Movies and Other. Snapshot that choice per job. Show selected files and total size before adding. | Two successive Series jobs use the same folder. A later category change leaves existing jobs pointed to their original destination. |
| 2. Transfers | Run one active payload download at a time. Queue additional jobs. Persist torrent metadata, selected indices, staging paths and routing state. Pause or resume from the transfer card. | Use atomic fast-resume snapshots on pause and during long downloads. A restarted process can recheck pieces on disk if needed. Unselected files never appear in the destination. Finished transfers stop consuming peer traffic. |
| 3. Publication | Preserve relative paths and subtitles, show move progress separately, verify the copied length, record each finished document and then remove staging. | A full or disconnected destination leaves the source available for retry. Existing destination files survive a collision. Only app-created documents can be resumed. |
| 4. Search | Ship independent Internet Archive and RSS adapters. Support a configurable RSS URL template, query encoding, deadlines, source-specific errors and an explicit retry. | A failed provider leaves results from the other provider usable. Changing a feed endpoint requires no APK rebuild. |
| 5. Pixel interface | Use Compose Material 3 Expressive, dynamic light/dark colors, expressive motion, wide touch targets and edge-to-edge layout. Keep folder choice next to the category. | A magnet opens directly into the file picker. An active card prioritizes progress and pause. A finished card opens the exported document. |
| 6. Live progress and battery | Expose real byte counts and download rate; publish an ongoing system notification only while working. Coalesce notification refreshes. Stop the native session and foreground service when idle. | System progress and transfer screen derive from the same measurements. No scheduled background refresh or permanent service. |
| 7. Release checks | Run unit tests, assemble and inspect the ARM64 APK. On a Pixel, test two-file selective download, process death, destination revocation, low storage, airplane mode, font scaling and dark mode. | Record actual results separately from planned checks. Measure idle activity, long-transfer battery use and scrolling on hardware before performance claims. |

## Ownership and recovery

- Compose presents app state and submits user actions. Source adapters handle discovery only. Search results, Android shares, magnet links, torrent files and HTTPS torrent links enter one metadata preview.
- Each transfer has a unique private directory, immutable metadata and a persisted destination URI. A single foreground worker owns payload downloads and publication. Magnet previews use a short-lived metadata session.
- The torrent engine writes to a real filesystem. The exporter writes selected files through Android's Storage Access Framework. Verified pieces can be recovered from staging even without a recent resume snapshot.
- Persist queue changes and publication checkpoints at transitions. Keep per-second telemetry in memory. Reopen an interrupted document using its recorded URI, then confirm its size before marking it complete.
- Keep directory structure from the torrent. A name collision gets a separate destination document. A job becomes ready after every selected document is present. Tapping a completed multi-file job opens a file chooser.
- Prefer structured feeds and APIs. Keep fixtures for parser regressions. Feed URL changes can be handled in settings. An incompatible schema needs an adapter change and a new fixture.
- Promotion of the download notification to a Pixel status chip is controlled by Android. Show progress inside the app and in the regular ongoing notification independently.

## Follow-up after the first build

1. Verify transfers and recovery on a physical Pixel using redistributable multi-file torrents and real document providers.
2. Profile cold start, background idle time, memory and FrameTimeline on a long transfer list. Tune from measurements.
3. Evaluate optional per-job seeding limits, destination free-space estimates and Wi-Fi-only transfers after the core route passes device checks.

## Interaction and performance details

| Surface | Primary interaction | Failure or interruption |
|---|---|---|
| Empty Transfers | Add a torrent or assign Series, Movies and Other folders from the home screen. | Folder picker cancellation leaves the current route in place. |
| Add torrent | Inspect metadata, choose a category, clear or individually select files, confirm total bytes. | Keep the link for retry when metadata is unavailable. Require a destination before starting. |
| Transfer card | Show real progress, rate and estimated remaining time when available. Pause directly. | A paused item keeps its pieces. A failed item exposes Retry and Folder. Removing a transfer requires confirmation and keeps published documents. |
| Moving | Copy selected files and report copy progress independently of peer traffic. | Keep verified staging until the entire job is published. Retry an interrupted file into the previously allocated document. |
| Search | Submit explicitly from the keyboard or search button. Reuse recent terms stored locally. | Render provider results as they arrive. Show source failures inline; allow retry and feed replacement. |
| Completed | Open one file immediately or select one from a list. | Surface missing viewer or folder permission errors. |

**Visual system.** Use the system wallpaper palette and its light/dark tonal surfaces. Large titles and one primary action establish hierarchy. The empty screen groups folder shortcuts into a connected list. An active transfer gets the strongest tonal surface, large percentage and a Material wavy progress indicator. Motion follows the expressive theme. Keep long episode titles readable and status intelligible without color.

**Work budget.** Start a peer session only for metadata lookup or an active transfer. Sample active payload progress once per second. Limit notification updates to meaningful percent or phase changes. Save fast-resume after 90 seconds of changed state and on a controlled pause. SQLite stores transfer transitions and document checkpoints; live telemetry stays in memory. Use bounded buffers for network responses and file copies. Build the preview with R8, resource shrinking and the arm64-v8a ABI.

**Device acceptance.** Verify status-chip eligibility with notifications enabled, transferring while the screen is off, reopening a completed episode in an installed player, persisted folder grants after reboot, large fonts, TalkBack, and loss of destination space midway through copying. Measure battery and frame timing on a physical Pixel.
