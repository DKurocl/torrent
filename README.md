# Torrent

A personal Material 3 Expressive torrent client for Pixel 10 Pro. Android 16 or later, ARM64, English interface.

## Use it

1. Open **Settings → Download folders** and pick a folder for Series, Movies or Other. You can also pick it while adding the first transfer.
2. Select a source in **Search** or keep **1337x**, then submit a title. Tap a result to inspect files or the external link to view its page. Sharing plain text fills the search field and waits for you to submit it. You can also paste a magnet link or share a torrent file to Torrent.
3. Select a category and the episodes, subtitles or other files you want. Filter by path to select or clear matching files without touching hidden selections. Video only and Video + subs apply to the full list. Check the combined size on the download button.
4. Follow the transfer in the app or its ongoing notification. The app copies verified files from private storage to the selected folder and preserves the torrent's directory hierarchy. Keep enough space for staging and the destination copy.
5. Tap **Open** to launch a compatible viewer. If a folder becomes unavailable, grant it again or choose another from the failed transfer, then retry.

Use the controls in the Transfers header to pause the queue or resume every paused job. Failed jobs still need a separate retry. The app checks for an identical pending selection in the same folder before adding it. The active card shows payload rates, peer and seed counts and an estimated time when data is flowing. Adjust download and upload limits under **Settings → Transfer speed**. The running download picks up changes automatically.

Downloads run one at a time. Pausing keeps pieces on disk. A paused or long-running transfer saves fast-resume data. When a snapshot is missing or stale, the engine can recheck the files. Transfer data is local. Search runs only on submission or when selecting an uncached source for a submitted search. The client stops its peer session after downloading.

## Search

**1337x** is selected on first use. The app remembers your source choice. **All** sends the submitted query to 1337x, RuTracker, Nyaa, Internet Archive and any configured sources. Choose a single chip before submitting to limit the request. The app reuses results when changing filters, sorts by size or seeds and can hide releases without confirmed seeds. Use the quality chips to filter by labels in release names, including 4K, Full HD, 720p and 480p. The star saves a query for one-tap reuse with the current source. Disable **Recent searches** in Settings to erase the local history and stop saving it. Explicitly saved searches remain until you unpin them.

- 1337x searches result pages and loads magnets on demand. Use **More from 1337x** at the end to append results without duplicates.
- RuTracker uses its forum search. Sign in directly on the tracker if requested.
- When a tracker needs verification, the single-source search can open its website inside Torrent. Complete the check yourself. Choose **Import results** on the results page, or open a topic and tap **Show files**. Settings can open the website first. WebView manages its own site sessions. Torrent does not copy credentials or cookies into the HTTP client. **Clear site sessions** clears cookies and WebView storage for both sites.
- Some sites reject embedded browsers. The arrow opens your browser where you can share a magnet link back to Torrent. Search and verification depend on the site and network.
- Nyaa uses its RSS feed. Sharing a Nyaa detail URL also works.
- A custom RSS or Torznab URL adds a separate source. Use public URLs without secrets.

## Install and update

[Add Torrent to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fadd%2Fhttps%3A%2F%2Fgithub.com%2FDKurocl%2FTorrent) or download the ARM64 APK from [GitHub Releases](https://github.com/DKurocl/Torrent/releases/latest). Updates use the same application ID and release certificate. The 0.1.0 development preview used a separate key.

## Build and release

Use JDK 21, the Gradle wrapper and Android SDK 37.1. Run `./gradlew --max-workers 2 --no-parallel lint :app:lintRelease test assembleDebug :app:assembleRelease`. CI tests the loopback transfer, runs the Android tests and uploads the unsigned release APK. For local development, `assemblePreview` produces a development-signed APK.

To publish, download the successful main build's unsigned artifact, sign it offline with the Torrent release identity using Android's apksigner (v1 disabled, --alignment-preserved true), and run `python scripts/release.py record UNSIGNED SIGNED RUN_ID SOURCE_SHA VERSION VERSION_CODE`. This tool requires Python 3.11+, apksigcopier 1.1.1 and Android build-tools 35 on PATH. Commit the generated public signature manifest with release notes in `.github/notes/vVERSION.md`. The publishing workflow verifies the original build, APK digest, signing certificate, application identity, version and native alignment before creating the GitHub Release.

See [PLAN.md](PLAN.md) for the architecture and device acceptance checks.
