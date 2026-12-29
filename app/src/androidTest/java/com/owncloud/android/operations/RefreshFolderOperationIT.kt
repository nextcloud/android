/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.nextcloud.utils.ResultParser.list
import com.owncloud.android.AbstractOnServerIT
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.resources.files.CreateFolderRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation
import com.owncloud.android.lib.resources.files.RemoveFileRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import com.owncloud.android.operations.RefreshFolderOperation.Companion.EVENT_SINGLE_FOLDER_CONTENTS_SYNCED
import com.owncloud.android.syncadapter.FileSyncAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

@Suppress("DEPRECATION")
class RefreshFolderOperationIT : AbstractOnServerIT() {
    companion object {
        private const val FIRST_CHILD = "first"
        private const val SECOND_CHILD = "second"
        private const val NEW_CHILD = "new"
        private val BROADCAST_TIMEOUT = 2.seconds
    }

    private val folderPath = "/refresh-${UUID.randomUUID()}/"
    private val otherFolderPath = "/refresh-other-${UUID.randomUUID()}/"
    private val broadcastManager by lazy { LocalBroadcastManager.getInstance(targetContext.applicationContext) }

    @Volatile
    private var contentsSynced = CountDownLatch(1)

    private val contentsSyncedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getStringExtra(FileSyncAdapter.EXTRA_FOLDER_PATH) != folderPath) return

            contentsSynced.countDown()
        }
    }

    @Before
    fun setUp() {
        listOf(folderPath, otherFolderPath).forEach { path ->
            createRemoteFolder(path)
            createRemoteFolder(path + FIRST_CHILD)
            createRemoteFolder(path + SECOND_CHILD)
        }
        refreshFolder(OCFile.ROOT_PATH)

        broadcastManager.registerReceiver(contentsSyncedReceiver, IntentFilter(EVENT_SINGLE_FOLDER_CONTENTS_SYNCED))
    }

    @After
    fun unregisterReceiver() {
        broadcastManager.unregisterReceiver(contentsSyncedReceiver)
    }

    @Test
    fun syncOfNeverSyncedFolderStoresChildrenAndServerETag() {
        assertEquals("", localFolder().etag)

        val result = syncOperation().execute(client)

        assertTrue(result.isSuccess)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD), childNames())
        assertEquals(remoteETag(), localFolder().etag)
        assertTrue(localFolder().lastSyncDateForData > 0)
        assertTrue(receivedContentsSynced())
    }

    @Test
    fun unchangedFolderIsReadFromDatabaseOnSyncButFetchedOnPullToRefreshAndSchedulerRefresh() {
        syncFolder()
        removeLocalChild(FIRST_CHILD)

        assertTrue(syncOperation().execute(client).isSuccess)
        assertEquals(setOf(SECOND_CHILD), childNames())

        assertTrue(refreshOperation().execute(client).isSuccess)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD), childNames())
    }

    @Test
    fun syncPicksUpChildrenAddedOnServer() {
        syncFolder()
        createRemoteFolder(folderPath + NEW_CHILD)

        val result = syncOperation().execute(client)

        assertTrue(result.isSuccess)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD, NEW_CHILD), childNames())
        assertEquals(remoteETag(), localFolder().etag)
        assertTrue(receivedContentsSynced())
    }

    @Test
    fun refreshRemovesChildrenDeletedOnServer() {
        syncFolder()
        removeRemote(folderPath + SECOND_CHILD)

        val result = refreshOperation().execute(client)

        assertTrue(result.isSuccess)
        assertEquals(setOf(FIRST_CHILD), childNames())
        assertEquals(remoteETag(), localFolder().etag)
    }

    @Test
    fun cancelledRefreshNeitherSavesFolderNorBroadcasts() {
        syncFolder()
        val syncedFolder = localFolder()
        createRemoteFolder(folderPath + NEW_CHILD)
        val operation = refreshOperation()
        operation.cancel()

        val result = operation.execute(client)

        assertEquals(ResultCode.CANCELLED, result.code)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD), childNames())
        assertEquals(syncedFolder.etag, localFolder().etag)
        assertEquals(syncedFolder.lastSyncDateForData, localFolder().lastSyncDateForData)
        assertFalse(receivedContentsSynced())
    }

    @Test
    fun cancelledFirstSyncKeepsETagEmptySoNextSyncFetchesFolder() {
        val cancelledOperation = syncOperation()
        cancelledOperation.cancel()
        cancelledOperation.execute(client)

        assertEquals("", localFolder().etag)
        assertTrue(childNames().isEmpty())

        val result = syncOperation().execute(client)

        assertTrue(result.isSuccess)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD), childNames())
    }

    @Test
    fun replacedRefreshDoesNotOverwriteNewerOneWhenItFinishesLate() {
        syncFolder()
        createRemoteFolder(folderPath + NEW_CHILD)
        val replacedOperation = refreshOperation()
        replacedOperation.cancel()
        assertTrue(refreshOperation().execute(client).isSuccess)
        val newerFolder = localFolder()
        removeRemote(folderPath + NEW_CHILD)

        val result = replacedOperation.execute(client)

        assertEquals(ResultCode.CANCELLED, result.code)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD, NEW_CHILD), childNames())
        assertEquals(newerFolder.etag, localFolder().etag)
        assertEquals(newerFolder.lastSyncDateForData, localFolder().lastSyncDateForData)
    }

    @Test
    fun switchingDirectoryLeavesPreviousFolderUntouchedAndSyncsNewOne() {
        syncFolder()
        val previousFolder = localFolder()
        createRemoteFolder(folderPath + NEW_CHILD)
        val previousFolderOperation = syncOperation()
        previousFolderOperation.cancel()

        val newFolderResult = syncOperation(otherFolderPath).execute(client)
        val previousFolderResult = previousFolderOperation.execute(client)

        assertTrue(newFolderResult.isSuccess)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD), childNames(otherFolderPath))
        assertEquals(ResultCode.CANCELLED, previousFolderResult.code)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD), childNames())
        assertEquals(previousFolder.etag, localFolder().etag)
    }

    @Test
    fun metadataWorkerRefreshStoresChildrenWithoutBroadcasting() {
        syncFolder()
        createRemoteFolder(folderPath + NEW_CHILD)

        val result = metadataWorkerOperation().execute(client)

        assertTrue(result.isSuccess)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD, NEW_CHILD), childNames())
        assertEquals(remoteETag(), localFolder().etag)
        assertFalse(receivedContentsSynced())
    }

    @Test
    fun screenAndMetadataWorkerRefreshesRunningTogetherKeepOneRowPerChild() {
        syncFolder()
        createRemoteFolder(folderPath + NEW_CHILD)

        val results = runBlocking {
            listOf(refreshOperation(), metadataWorkerOperation(), syncOperation())
                .map { operation -> async(Dispatchers.IO) { operation.execute(user, targetContext) } }
                .awaitAll()
        }

        assertTrue(results.all { it.isSuccess })
        val children = localChildren()
        assertEquals(children.size, children.distinctBy { it.remotePath }.size)
        assertEquals(setOf(FIRST_CHILD, SECOND_CHILD, NEW_CHILD), childNames())
        assertEquals(remoteETag(), localFolder().etag)
    }

    @Test
    fun folderDeletedOnServerIsRemovedLocallyAndNotAddedBackOnSyncAndRefresh() {
        removeRemote(folderPath)
        removeRemote(otherFolderPath)

        val syncResult = syncOperation().execute(client)
        val refreshResult = refreshOperation(otherFolderPath).execute(client)

        assertEquals(ResultCode.FILE_NOT_FOUND, syncResult.code)
        assertEquals(ResultCode.FILE_NOT_FOUND, refreshResult.code)
        assertNull(storageManager.getFileByDecryptedRemotePath(folderPath))
        assertNull(storageManager.getFileByDecryptedRemotePath(otherFolderPath))
    }

    private fun syncOperation(path: String = folderPath) = RefreshFolderOperation(
        localFolder(path),
        System.currentTimeMillis(),
        false,
        false,
        storageManager,
        user,
        targetContext,
        true
    )

    private fun refreshOperation(path: String = folderPath) = RefreshFolderOperation(
        localFolder(path),
        System.currentTimeMillis(),
        false,
        true,
        storageManager,
        user,
        targetContext
    )

    private fun metadataWorkerOperation() = RefreshFolderOperation(localFolder(), storageManager, user, targetContext)

    private fun syncFolder() {
        assertTrue(syncOperation().execute(client).isSuccess)
        assertTrue(receivedContentsSynced())
    }

    private fun receivedContentsSynced(): Boolean {
        val isReceived = contentsSynced.await(BROADCAST_TIMEOUT.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        contentsSynced = CountDownLatch(1)

        return isReceived
    }

    private fun localFolder(path: String = folderPath): OCFile =
        requireNotNull(storageManager.getFileByDecryptedRemotePath(path)) { "$path missing in database" }

    private fun localChildren(path: String = folderPath): List<OCFile> =
        storageManager.getFolderContent(localFolder(path), false)

    private fun childNames(path: String = folderPath): Set<String> = localChildren(path).map { it.fileName }.toSet()

    private fun removeLocalChild(name: String) {
        val child = localChildren().first { it.fileName == name }

        assertTrue(storageManager.removeFile(child, true, false))
    }

    private fun remoteETag(): String? =
        ReadFileRemoteOperation(folderPath).execute(client).list<RemoteFile>().firstOrNull()?.etag

    private fun createRemoteFolder(path: String) =
        assertTrue(CreateFolderRemoteOperation(path, true).execute(client).isSuccess)

    private fun removeRemote(path: String) = assertTrue(RemoveFileRemoteOperation(path).execute(client).isSuccess)
}
