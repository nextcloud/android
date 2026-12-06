/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import android.accounts.AccountManager
import androidx.test.platform.app.InstrumentationRegistry
import com.owncloud.android.MainApp
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.OwnCloudAccount
import com.owncloud.android.lib.common.accounts.AccountUtils
import com.owncloud.android.lib.resources.files.CopyFileRemoteOperation
import com.owncloud.android.lib.resources.files.MoveFileRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation
import com.owncloud.android.lib.resources.files.RemoveFileRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import org.apache.commons.httpclient.HttpMethodBase
import org.apache.commons.httpclient.methods.ByteArrayRequestEntity
import org.apache.commons.httpclient.methods.OptionsMethod
import org.apache.commons.httpclient.methods.GetMethod
import org.apache.commons.httpclient.methods.PutMethod
import org.apache.jackrabbit.webdav.client.methods.MkColMethod
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

/** Explicit opt-in; each run creates its own paths on a previously registered QA account. */
class FileOperationQueueOnDeviceIT {
    @Test
    fun createRenameCopyMoveAndDeleteOnConfiguredMounts() {
        val args = InstrumentationRegistry.getArguments()
        val base = args.getString("QUEUE_BASE_URL").orEmpty().trimEnd('/')
        val uid = args.getString("QUEUE_USER_ID").orEmpty()
        val mode = args.getString("QUEUE_MODE").orEmpty()
        val mounts = args.getString("QUEUE_MOUNTS").orEmpty()
        assumeTrue(base.isNotEmpty() && uid.isNotEmpty() && mounts.isNotEmpty() && mode in listOf("server", "client"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val accounts = AccountManager.get(context)
        val account = accounts.getAccountsByType(MainApp.getAccountType(context)).single {
            accounts.getUserData(it, AccountUtils.Constants.KEY_OC_BASE_URL)?.trimEnd('/') == base &&
                accounts.getUserData(it, AccountUtils.Constants.KEY_USER_ID) == uid
        }
        val client = OwnCloudClientManagerFactory.getDefaultSingleton().getClientFor(OwnCloudAccount(account, context), context)
        val queued = mode == "server"
        val options = OptionsMethod(client.filesDavUri.toString().trimEnd('/') + "/").apply {
            setRequestHeader("X-NC-Operation-Queue", "1")
        }
        try {
            val status = DavOperationQueue.executeWithoutRedirect(client, options)
            assertTrue("OPTIONS returned HTTP $status", status in 200..299)
            assertEquals("Unknown protocol", "1", options.getResponseHeader("X-NC-Operation-Queue")?.value)
            assertEquals("Unexpected execution mode", mode, options.getResponseHeader("X-NC-Operation-Mode")?.value)
        } finally {
            options.releaseConnection()
        }
        assertEquals(queued, DavOperationQueue.discoverMode(client, client.filesDavUri.toString()) == DavOperationQueue.Mode.SERVER)
        val destination = args.getString("QUEUE_DEST_MOUNT")
        fun testPath(mount: String): String {
            require(mount.startsWith('/') && mount.split('/').none { it == ".." || it == "." })
            return mount.trimEnd('/') + "/android-queue-test-" + UUID.randomUUID()
        }
        for (mount in mounts.split('|')) {
            val root = testPath(mount)
            assertEquals(201, send(client, MkColMethod(client.getFilesDavUri(root))).first)
            try {
                val nested = destination?.let(::testPath) ?: "$root/nested"
                assertEquals(201, send(client, MkColMethod(client.getFilesDavUri(nested))).first)
                try {
                    checkOperations(client, root, nested, queued, destination != null)
                } finally {
                    if (destination != null) assertTrue(RemoveFileRemoteOperation(nested).execute(client).isSuccess)
                }
            } finally {
                assertTrue(RemoveFileRemoteOperation(root).execute(client).isSuccess)
            }
        }
    }

    private fun checkOperations(client: OwnCloudClient, root: String, nested: String, queued: Boolean, acrossMounts: Boolean) {
        val source = "$root/input #1.txt"
        val renamed = "$root/renamed +2.txt"
        val copy = if (acrossMounts) "$nested/copy.txt" else "$root/copy.txt"
        val target = if (acrossMounts) "$root/moved.txt" else "$nested/copy.txt"
        val contents = UUID.randomUUID().toString().toByteArray()
        val put = PutMethod(client.getFilesDavUri(source)).apply {
            setRequestHeader("If-None-Match", "*")
            requestEntity = ByteArrayRequestEntity(contents)
        }
        assertEquals(201, send(client, put).first)
        for ((verb, from, to) in listOf(
            Triple("MOVE", source, renamed), Triple("COPY", renamed, copy),
            Triple("MOVE", copy, target), Triple("DELETE", target, null)
        )) {
            val read = ReadFileRemoteOperation(from).execute(client)
            assertTrue(read.isSuccess)
            val actual = read.data.single() as RemoteFile
            val file = OCFile(from).apply { localId = actual.localId; remoteId = actual.remoteId }
            val receipt = DavOperationQueue.tryExecute(client, verb, from, to, file)
            assertEquals("Unexpected execution route for $verb in $root", queued, receipt != null)
            val result = receipt ?: when (verb) {
                "MOVE" -> MoveFileRemoteOperation(from, requireNotNull(to), false).execute(client)
                "COPY" -> CopyFileRemoteOperation(from, requireNotNull(to), false).execute(client)
                else -> RemoveFileRemoteOperation(from).execute(client)
            }
            assertTrue("$verb in $root returned " + result.code, result.isSuccess)
            if (to != null) {
                val (status, data) = send(client, GetMethod(client.getFilesDavUri(to)))
                assertEquals(200, status)
                assertArrayEquals(contents, data)
            }
            assertEquals(if (verb == "COPY") 200 else 404, send(client, GetMethod(client.getFilesDavUri(from))).first)
            DavOperationQueue.markApplied(receipt)
        }
    }

    private fun send(client: OwnCloudClient, method: HttpMethodBase): Pair<Int, ByteArray?> = try {
        // Creating a fixture and reading its bytes can include a full external storage round trip.
        DavOperationQueue.executeWithoutRedirect(client, method, 120_000) to method.getResponseBody(65536)
    } finally {
        method.releaseConnection()
    }
}
