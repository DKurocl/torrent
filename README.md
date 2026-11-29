# Torrent

A personal Material 3 Expressive torrent client for Pixel 10 Pro. Android 16 or later, ARM64, English interface.

## Use it

1. Open **Settings → Download folders** and pick a folder for Series, Movies or Other. You can also pick it while adding the first transfer.
2. Search Internet Archive or the configured RSS source, open a magnet link, or share a torrent file to Torrent.
3. Select a category and the episodes, subtitles or other files you want. The download button shows their combined size.
4. Follow the transfer in the app or its ongoing notification. The app copies verified files from private storage to the selected folder and preserves the torrent's directory hierarchy. Keep enough space for staging and the destination copy.
5. Tap **Open** to launch a compatible viewer. If a folder becomes unavailable, grant it again or choose another from the failed transfer, then retry.

Downloads run one at a time. Pausing keeps pieces on disk. A paused or long-running transfer saves fast-resume data. When a snapshot is missing or stale, the engine can recheck the files. Transfer data is local. Search sends each submitted query to Internet Archive and the configured RSS service. Results depend on source availability. The client stops its peer session after downloading.

## Build

Use JDK 21, Gradle 8.13 and Android SDK 36. Run `gradle testDebugUnitTest assemblePreview`. The ARM64 preview in `app/build/outputs/apk/preview/` uses R8 and a development signing key. GitHub Actions publishes its build artifact under **Torrent-Pixel**. A build produced with a different key requires a fresh installation.

See [PLAN.md](PLAN.md) for the delivery order, storage decisions and device acceptance checks.
