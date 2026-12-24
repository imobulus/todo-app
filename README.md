# Todo

Android to-do list with blocks, repeating tasks and one sticky notification. Everything stays on the phone.

## Model

- A **thread** is a schedule (once, every N days, weekdays, every N months). It generates tasks.
- A **task** is one thing to do on one day: active, done, skipped or missed, with a comment. Finished tasks are the history.
- A task appears at 04:00 on its day, or at its notify time if that is earlier. If the thread's previous task is still active, it becomes missed.
- A task belongs to its thread while it is active and on the day it is finished. After that it cannot become active again.
- One-time tasks have a thread too. It is removed the day after the task is finished.

## Screens

- The notification counts active tasks whose thread's notify time has passed. Snooze hides it for 30 minutes.
- The main list shows those same tasks. Below it, the flag opens what was completed today (days run from 04:00) and the clock opens today's upcoming tasks.
- A ticked task keeps its place until the app is next opened.
- New tasks in a block start with its schedule. When that changes, tasks that still match it follow; "All tasks" shows only where a task differs.
- Tap a task or block for its actions. Hold a task and drag it onto a block, or above all blocks for none (its schedule stays). Hold a block's name to rearrange blocks.

## Build and install

    ./gradlew testDebugUnitTest assembleRelease
    adb install -r app/build/outputs/apk/release/app-release.apk

Database tests, on a running emulator or phone (they use a separate app, `app.todo.debug`):

    ./gradlew connectedDebugAndroidTest

Needs JDK 21 and the Android SDK, with its path in `local.properties` (`sdk.dir=...`).

The APK is signed with `~/.android/debug.keystore`. Back that file up: without it, an update cannot install over the existing app and its tasks.
