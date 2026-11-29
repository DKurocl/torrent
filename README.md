# Torrent

A personal Material 3 Expressive torrent client for Pixel 10 Pro. Android 16 or later, ARM64, English interface.

## Use it

1. Open **Settings → Download folders** and pick a folder for Series, Movies or Other. You can also pick it while adding the first transfer.
2. Search Internet Archive or the configured RSS source, open a magnet link, or share a torrent file to Torrent.
3. Select a category and the episodes, subtitles or other files you want. The download button shows their combined size.
4. Follow the transfer in the app or its ongoing notification. The app copies verified files from private storage to the selected folder and preserves the torrent's directory hierarchy. Keep enough space for staging and the destination copy.
5. Tap **Open** to launch a compatible viewer. If a folder becomes unavailable, grant it again or choose another from the failed transfer, then retry.

Downloads run one at a time. Pausing keeps pieces on disk. A paused or long-running transfer saves fast-resume data. When a snapshot is missing or stale, the engine can recheck the files. Transfer data is local. Search sends each submitted query to Internet Archive and the configured RSS service. Results depend on source availability. The client stops its peer session after downloading.

## Install and update

[Add Torrent to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fadd%2Fhttps%3A%2F%2Fgithub.com%2FDKurocl%2FTorrent) or download the ARM64 APK from [GitHub Releases](https://github.com/DKurocl/Torrent/releases/latest). Updates use the same application ID and release certificate. The 0.1.0 development preview used a separate key.

## Build and release

Use JDK 21, Gradle 8.13 and Android SDK 36. Run `gradle testDebugUnitTest assembleRelease`. CI tests the loopback transfer, runs the Android tests and uploads the unsigned release APK. For local development, `assemblePreview` produces a development-signed APK.

To publish, download the successful main build's unsigned artifact, sign it offline with the Torrent release identity using Android's apksigner (v1 disabled, --alignment-preserved true), and run `python scripts/release.py record UNSIGNED SIGNED RUN_ID SOURCE_SHA VERSION VERSION_CODE`. This tool requires Python 3.11+, apksigcopier 1.1.1 and Android build-tools 35 on PATH. Commit the generated public signature manifest with release notes in `.github/notes/vVERSION.md`. The publishing workflow verifies the original build, APK digest, signing certificate, application identity, version and native alignment before creating the GitHub Release.

See [PLAN.md](PLAN.md) for the architecture and device acceptance checks.
