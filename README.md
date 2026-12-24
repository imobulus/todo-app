# Todo

Android to-do list with blocks, repeating tasks and one sticky notification. Everything stays on the phone.

## Rules

- A task shows up at 04:00 on its day, or at its notify time if that is earlier.
- A repeating task expires when its next repeat shows up. A single task stays until it is ticked.
- The notification counts unticked tasks whose notify time has passed. The time belongs to the block, or to the task if it has no block.
- A ticked task keeps its place until the app is next opened, then moves to "Completed today".
- "Completed today" counts from 04:00, by when a task was ticked. Unticking it there puts it back.
- Snooze hides the notification for 30 minutes.

## Build and install

    ./gradlew testDebugUnitTest assembleRelease
    adb install -r app/build/outputs/apk/release/app-release.apk

Needs JDK 21 and the Android SDK, with its path in `local.properties` (`sdk.dir=...`).

The APK is signed with `~/.android/debug.keystore`. Back that file up: without it, an update cannot install over the existing app and its tasks.
