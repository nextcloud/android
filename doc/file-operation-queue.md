<!--
  - SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
  - SPDX-License-Identifier: AGPL-3.0-or-later
-->

# Verify background file operations on Android

The app negotiates version 1 of the file-operation queue with the connected server. Compatible server configurations can queue eligible moves, renames, copies and deletes. The app keeps the request ID across an uncertain response and checks the outcome before submitting another mutation. Older servers continue to use ordinary WebDAV. Restoring from the trash, encrypted operations and file-content uploads retain their existing paths.

## Automated coverage

Run the queue JVM test suite with JDK 21 and the repository's Android SDK dependencies.

```sh
./gradlew :app:testGenericDebugUnitTest --tests com.owncloud.android.operations.DavOperationQueueTest
./gradlew :app:assembleGenericDebug
```

For the optional `FileOperationQueueOnDeviceIT` class, install the Generic Debug APK on a test device and add a disposable account on a compatible server. Pass these instrumentation arguments.

| Argument | Value |
| --- | --- |
| `QUEUE_BASE_URL` | Server URL for the registered test account |
| `QUEUE_USER_ID` | Server user ID for that account |
| `QUEUE_MODE` | `server` or `client`, matching the server configuration |
| `QUEUE_MOUNTS` | Pipe-separated absolute paths, including `/` for home storage |
| `QUEUE_DEST_MOUNT` | Optional absolute path for cross-storage checks |

The test verifies the negotiated mode and creates a uniquely named fixture. It renames, copies, moves and deletes the file, checking the bytes and source paths after each operation. It removes its fixture in a cleanup block.

## Manual checks

1. In Files, use a row menu to rename a test file. Open **Background operations** from the button beside **+** and inspect the result. Repeat with server execution enabled and disabled.
2. Queue an operation that stays active long enough to inspect. Confirm that its row is dimmed and excluded from selection. Confirm an unrelated row stays available and the reservation clears after completion.
3. Perform two successful renames. Undo twice and redo twice. Check the original and new paths and the exact file contents after each action.
4. Open a large batch and change pages. Check that the selected batch and its item results remain visible. Try a partial failure and verify the corresponding item status and actions.
5. In Deleted files, restore a test file and verify its contents. Purge a selected item and cancel a full purge before running it again with confirmation. Verify that a file deleted after the accepted snapshot remains available.
6. With a recorded result, switch to another account. Check that the operation details belong to the selected account. Clear an active operation and an already finished entry to check the two confirmation paths.
7. With a server that lacks the queue extension, repeat rename, move, copy and delete through Files and verify the resulting paths and contents.
