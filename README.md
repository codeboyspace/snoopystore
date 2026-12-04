# Snoopy Store

Snoopy Store is an Android app that downloads animated GIFs from the repository's `gifs/` folder when the user taps **Fetch collection**. The GIFs are saved in app-private storage, shown in an animated preview shelf, and played in sequence in a small overlay when Android reports a volume change.

## Requirements

- JDK 17
- Android SDK Platform 36
- Android Gradle Plugin and dependencies are resolved by Gradle

Open `quackkey/android` in Android Studio, or build from the repository root in PowerShell:

```powershell
& .\quackkey\android\gradlew.bat -p .\quackkey\android :app:assembleDebug
```

Run the unit tests:

```powershell
& .\quackkey\android\gradlew.bat -p .\quackkey\android :app:testDebugUnitTest
```

The debug APK is written to:

```text
quackkey/android/app/build/outputs/apk/debug/app-debug.apk
```

The Gradle wrapper files are included so another developer can build with the same Gradle version. `local.properties` is intentionally not tracked; Android Studio or the local SDK setup should generate it on each machine.

## Use

1. Install and open Snoopy Store.
2. Tap **Fetch collection** to check the GitHub `gifs/` folder and download new or changed GIFs. Fetching is manual; the app does not download the collection in the background.
3. Grant **Display over other apps** permission when prompted.
4. Tap **Start service** and use the device volume buttons. Each popup uses the next GIF in the locally saved collection.
5. Tap a preview to view it larger. Use its delete control to remove a GIF from the device. Fetching again restores any GIF still present in the repository.

The app requires an internet connection only to fetch or refresh the collection. GIF previews and volume popups use the local copies. The foreground service displays a persistent notification while it is running.

## Android behavior notes

- The popup uses Android's internal `android.media.VOLUME_CHANGED_ACTION` broadcast, which is not a public compatibility guarantee and may behave differently across devices.
- Android requires the separate **Display over other apps** permission for the floating GIF.
- The volume broadcast does not identify the cause of the change, so other volume changes may also trigger a popup.
