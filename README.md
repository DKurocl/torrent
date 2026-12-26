# Torrent

A personal Material 3 Expressive torrent client for Pixel 10 Pro. Android 16 or later, ARM64, English interface.

## Use it

1. Open **Settings → Download folders** and pick a folder for Series, Movies or Other. You can also pick it while adding the first transfer.
2. Select a source in **Search** or keep **All**, then submit a title. Tap a result to inspect files or the external link to view its page. You can also paste a magnet link or share a torrent file to Torrent.
3. Select a category and the episodes, subtitles or other files you want. The download button shows their combined size.
4. Follow the transfer in the app or its ongoing notification. The app copies verified files from private storage to the selected folder and preserves the torrent's directory hierarchy. Keep enough space for staging and the destination copy.
5. Tap **Open** to launch a compatible viewer. If a folder becomes unavailable, grant it again or choose another from the failed transfer, then retry.

Downloads run one at a time. Pausing keeps pieces on disk. A paused or long-running transfer saves fast-resume data. When a snapshot is missing or stale, the engine can recheck the files. Transfer data is local. Search runs only on submission or when selecting an uncached source for a submitted search. The client stops its peer session after downloading.

## Search

**All** sends the submitted query to 1337x, Nyaa, Internet Archive and any configured sources. Choose a single chip before submitting to limit the request. The app reuses results when changing filters, sorts by size or seeds and can hide releases without confirmed seeds. Disable **Recent searches** in Settings to erase the local history and stop saving it.

- 1337x uses public result pages and reads the magnet only when opening a result. When a source rejects a request, use **Website** to open the search in your browser. You can send a magnet back to Torrent.
- Nyaa uses its RSS feed. Sharing a Nyaa detail URL also works.
- UAtracker is off until you add its HTTPS search URL in Settings. Replace the search term with `{query}`. Supports RSS, visible magnet links and direct .torrent links. Sites requiring authentication or JavaScript may need the browser.
- A custom RSS or Torznab URL adds a separate source. Use public URLs without secrets.

## Install and update

[Add Torrent to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fadd%2Fhttps%3A%2F%2Fgithub.com%2FDKurocl%2FTorrent) or download the ARM64 APK from [GitHub Releases](https://github.com/DKurocl/Torrent/releases/latest). Updates use the same application ID and release certificate. The 0.1.0 development preview used a separate key.

## Build and release

Use JDK 21, the Gradle wrapper and Android SDK 37.1. Run `./gradlew --max-workers 2 --no-parallel lint :app:lintRelease test assembleDebug :app:assembleRelease`. CI tests the loopback transfer, runs the Android tests and uploads the unsigned release APK. For local development, `assemblePreview` produces a development-signed APK.

To publish, download the successful main build's unsigned artifact, sign it offline with the Torrent release identity using Android's apksigner (v1 disabled, --alignment-preserved true), and run `python scripts/release.py record UNSIGNED SIGNED RUN_ID SOURCE_SHA VERSION VERSION_CODE`. This tool requires Python 3.11+, apksigcopier 1.1.1 and Android build-tools 35 on PATH. Commit the generated public signature manifest with release notes in `.github/notes/vVERSION.md`. The publishing workflow verifies the original build, APK digest, signing certificate, application identity, version and native alignment before creating the GitHub Release.

See [PLAN.md](PLAN.md) for the architecture and device acceptance checks.
