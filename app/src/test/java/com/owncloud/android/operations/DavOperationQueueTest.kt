/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONException

class DavOperationQueueTest {
    private val base = "https://cloud.example.test/nextcloud"
    private val path = "/nextcloud/ocs/v2.php/apps/files/api/v1/operation-batches/1234567890abcdef1234567890abcdef"

    @Test
    fun advertisesOnlyTheSupportedServerMode() {
        assertTrue(DavOperationQueue.recognizesServerMode("1", "server"))
        assertFalse(DavOperationQueue.recognizesServerMode("1", "client"))
        assertFalse(DavOperationQueue.recognizesServerMode("2", "server"))
        assertFalse(DavOperationQueue.recognizesServerMode(null, "server"))
    }

    @Test
    fun acceptsLocationWithinTheConfiguredInstance() {
        assertEquals("https://cloud.example.test$path", DavOperationQueue.resolveStatusUrl(base, path))
        assertEquals(
            "https://cloud.example.test$path",
            DavOperationQueue.resolveStatusUrl(base, "https://cloud.example.test$path")
        )
        assertEquals(
            "https://cloud.example.test$path",
            DavOperationQueue.resolveStatusUrl(base, path.removePrefix("/nextcloud/"))
        )
    }

    @Test
    fun rejectsLocationThatCouldSendCredentialsElsewhere() {
        for (location in listOf(
            "https://other.example.test$path",
            "http://cloud.example.test$path",
            "https://cloud.example.test:8443$path",
            "//other.example.test$path",
            "https://someone@cloud.example.test$path",
            path.removePrefix("/nextcloud"),
            path + "/different",
            path + "?redirect=elsewhere",
            path + "#fragment"
        )) {
            assertNull(location, DavOperationQueue.resolveStatusUrl(base, location))
        }
    }

    @Test
    fun returnsSuccessOnlyForConfirmedExecution() {
        assertNull(DavOperationQueue.queuedResult("queued", ""))
        assertNull(DavOperationQueue.queuedResult("running", ""))
        assertEquals(ResultCode.OK, DavOperationQueue.queuedResult("succeeded", ""))
        assertEquals(ResultCode.CONFLICT, DavOperationQueue.queuedResult("conflict", "operation_conflict"))
        assertEquals(ResultCode.INVALID_OVERWRITE, DavOperationQueue.queuedResult("conflict", "destination_exists"))
        assertEquals(ResultCode.LOCKED, DavOperationQueue.queuedResult("skipped", "operation_busy"))
        assertEquals(
            ResultCode.UNKNOWN_ERROR,
            DavOperationQueue.queuedResult("uncertain", "operation_result_uncertain")
        )
        assertEquals(ResultCode.WRONG_SERVER_RESPONSE, DavOperationQueue.queuedResult("accepted", ""))
    }

    @Test
    fun readsResultFromOcsEnvelope() {
        val pending = """{"ocs":{"data":{"entries":[{"status":"running"}]}}}"""
        val complete = """{"ocs":{"data":{"entries":[{"status":"succeeded"}]}}}"""
        assertEquals("running" to null, DavOperationQueue.readQueueEntry(pending))
        assertEquals("succeeded" to ResultCode.OK, DavOperationQueue.readQueueEntry(complete))
    }

    @Test
    fun reusesCopyIntentWhenTheFreeNameChanges() {
        val root = "$base/remote.php/dav/files/synthetic/"
        val copy = DavOperationQueue.operationKey(root, "COPY", "/file.txt", "/file (2).txt", "file-1")
        assertEquals(copy, DavOperationQueue.operationKey(root, "COPY", "/file.txt", "/file (3).txt", "file-1"))
        assertNotEquals(copy, DavOperationQueue.operationKey(root, "COPY", "/file.txt", "/other/file.txt", "file-1"))
        assertNotEquals(copy, DavOperationQueue.operationKey(root, "COPY", "/file.txt", "/file (3).txt", "file-2"))
    }

    @Test
    fun appliesOneDeadlineAcrossConsecutiveStatusReads() {
        assertEquals(60_000L, DavOperationQueue.observationTimeLeft(1_000L, 1_000L))
        assertEquals(1L, DavOperationQueue.observationTimeLeft(1_000L, 60_999L))
        assertEquals(0L, DavOperationQueue.observationTimeLeft(1_000L, 61_000L))
        assertEquals(0L, DavOperationQueue.observationTimeLeft(1_000L, 80_000L))
    }

    @Test
    fun retainsSuccessfulReceiptUntilLocalStateIsApplied() {
        assertFalse(DavOperationQueue.canClearBeforeApply("succeeded", ResultCode.OK))
        assertFalse(DavOperationQueue.canClearBeforeApply("uncertain", ResultCode.UNKNOWN_ERROR))
        assertTrue(DavOperationQueue.canClearBeforeApply("failed", ResultCode.FORBIDDEN))
    }

    @Test
    fun requiresTheSameCachedObjectAtTheDestination() {
        assertTrue(DavOperationQueue.isMoveLocallyReconciled(false, "file-1", "file-1"))
        assertFalse(DavOperationQueue.isMoveLocallyReconciled(true, "file-1", "file-1"))
        assertFalse(DavOperationQueue.isMoveLocallyReconciled(false, "file-1", null))
        assertFalse(DavOperationQueue.isMoveLocallyReconciled(false, "file-1", "file-2"))
    }

    @Test
    fun recognizesOnlyTheExplicitPrewriteModeConflict() {
        val modeChanged = """{"code":"operation_mode_changed"}"""
        assertTrue(DavOperationQueue.isModeChanged("application/json; charset=utf-8", modeChanged))
        assertFalse(DavOperationQueue.isModeChanged("text/plain", modeChanged))
        assertFalse(DavOperationQueue.isModeChanged("application/json", """{"code":"request_id_conflict"}"""))
        assertFalse(DavOperationQueue.isModeChanged("application/json", """{"message":"operation_mode_changed"}"""))
        assertFalse(DavOperationQueue.isModeChanged("application/json", null))
    }

    @Test(expected = JSONException::class)
    fun refusesAnUnexpectedBatchShape() {
        DavOperationQueue.readQueueEntry("""{"ocs":{"data":{"entries":[]}}}""")
    }
}
