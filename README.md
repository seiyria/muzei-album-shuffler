# Album Shuffle for Muzei

(this is definitely 100% AI - it was made to replace the original tools that no longer work correctly, hopefully in a more sustainable manner.)

A [Muzei](https://muzei.co) source that shuffles a public Google Photos album. There is no server, API key or login.

## Use

1. Build and install the app (see below). The APK is written to `app/build/outputs/apk/debug/`.
2. In Google Photos, turn on link sharing for an album and copy its link.
3. In Muzei, choose **Sources > Album Shuffle** and paste the link.

Choose how often the photo changes in Album Shuffle's settings (every 15 minutes to once a day), and set Muzei's own **Auto Advance** to **Don't auto advance** so it doesn't change photos too. **Only change on Wi-Fi** waits for an unmetered connection before changing the photo or syncing the album. Muzei's next button and double-tap still work on any connection, and **Shuffle** starts over in a new order.

To remove a photo you don't like, press **Open photo** in Muzei (or tap the title). Its page opens in your browser, where you can remove it if you're signed in as the album's owner. **Copy link** copies the same address, to open somewhere else.

## How it works

- `Album.kt` reads the album's public page, 300 items at a time. Google has no official API for this, so if syncing breaks, look here first.
- `PhotoStore.kt` caches every photo's URL and whether it has been seen, and the settings. It syncs daily. If Google's count doesn't match what was read, nothing is removed from the cache.
- `ShuffleWorker.kt` changes the photo on the chosen interval. Muzei holds only the photo on screen and one queued behind it for its next button, and downloads a photo only when it shows it. `FeedPlanner.kt` picks a random unseen photo, so nothing repeats until the whole album has been shown.
- `AlbumArtProvider.kt` downloads images when Muzei asks. If a URL has expired, it syncs again, at most once an hour.

Videos are skipped.

## Build and test

Needs JDK 17+ and Android SDK 35.

    ./gradlew assembleDebug testDebugUnitTest

Set `ALBUM_URL` to also test against a real album. `MuzeiContractTest` does the same on a device (`-e albumUrl <link>`). It replaces the installed app's album and queue.
