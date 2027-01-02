# Todo

Android to-do list with blocks, repeating tasks and one sticky notification. Everything stays on the phone, except that Android's own backup, if it is on, copies the tasks to your Google account. "Google backup" in the settings turns that off for this app; a copy made before stays there until Google or you delete it.

## Model

- A **thread** is a schedule (once, several dates each with their own times, every N days, days of the week, month or year, days of every Nth month) with one or more times (only one for once). On each of its days it generates one task per time. With flexible timing it consists of several parts, each with its own days and times.
- A **task** is one thing to do from one time on: active, done, skipped or missed, with a comment. Finished tasks are the history.
- A day's tasks are generated at 04:00, or at the first time if that is earlier. An active task becomes missed when the next one of its thread becomes due.
- A task belongs to its thread while it is active and on the day it is finished, but no longer than until the next one is due. After that it cannot become active again.
- A thread can have a comment. Its new tasks start with it, and active and today's tasks follow when it changes, except those that were given their own. Emptying that one brings back the comment of the thread.
- A thread can have exceptions: days with their own tasks, or none, in place of those of the schedule. These tasks exist in advance, so they can have a comment before their day, and are listed from when it begins. "Several dates" has no exceptions, but with flexible timing each time can have a comment, which makes its tasks exist in advance too.
- The schedule of a block is the base schedule that its threads can share. The full schedule of a thread is that base, or one of its own, with its exceptions and its pause.
- A thread can be paused until a date, on both pages of its window. Its tasks of earlier days are skipped when they appear, and so are those that are open when the pause begins. What a pause has skipped today becomes active again when it is ended or changed. A skipped task that is made active by hand stays so.
- Deleting a thread or block only marks it as deleted. The history shows what has the mark; restoring clears it.
- One-time tasks have a thread too. It is removed the day after the task is finished.

## Screens

- The notification counts active tasks whose thread's notify time has passed. Snooze hides it for 30 minutes, or for 1 or 2 hours if that is picked within 3 seconds. Swiped away, it comes back at once, or only when another task becomes due if "Persistent notification" is off in the settings.
- The main list shows those same tasks. Below it, the flag opens what was completed today (days run from 04:00) and the clock opens today's upcoming tasks.
- A red clock marks tasks that were due before today.
- The lists of the main screen are made when it loads: when the app is opened, the notification is tapped, the list is pulled down or you come back from another screen. Until then only what you add, move or delete changes them. Tasks that are ticked, become due or are missed stay in their list.
- A block without current tasks is gone at the next load. Until then it stays, and so does one that was just added.
- Tapping "edit" on a task opens two pages to swipe between: the task and its schedule. There the task can be snoozed: it goes to the upcoming ones and becomes due again at the chosen time like a new one. If the next task of its thread becomes due before that, it is missed as usual.
- New tasks in a block are linked to its schedule and follow it when it changes. Changing a task's own schedule, or moving it to another block, ends that; "Same schedule as the block" in its window links it again. "All tasks" shows the schedule of a task only if it is not linked, and then only what differs. The comment of a task is below that.
- Tap a task or block for its actions; in "All tasks", tap the right quarter of a task for them, and the rest to open it. Hold a task and drag it onto a block, or above all blocks for none (its schedule stays). Hold a block's name to rearrange blocks.

## Languages

The texts are in `res/values*/strings.xml`. A new language needs such a file, and its code in `LANGUAGES` (Settings.kt) and `localeFilters` (build.gradle.kts).

## Build and install

    ./gradlew testDebugUnitTest assembleRelease
    adb install -r app/build/outputs/apk/release/app-release.apk

Publish `main` as a GitHub release (needs `brew install gh && gh auth login` once). It first runs all tests, with those of the database on the emulator `todo`, which it starts and stops unless one is running. It asks for the version; one like `6.8-beta1` becomes a pre-release, and `-p` adds the `-beta1` by itself:

    ./release

Database tests, on a running emulator or phone (they use a separate app, `app.todo.debug`):

    ./gradlew connectedDebugAndroidTest

Try it with sample data, on the emulator `todo` (started if none is running) and in the same separate app:

    ./test-run

It has every kind of schedule, past, due and upcoming tasks in every state, comments, blocks and deletions. Every run, or a tap on "Todo sample", starts it afresh.

Needs JDK 21 and the Android SDK, with its path in `local.properties` (`sdk.dir=...`).

The APK is signed with `~/.android/todo-release.keystore`. Back that file up: without it, an update cannot install over the existing app and its tasks.
