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
    fun longRunningOperationRetainsAFreshObservationWindowAfterEachServerConfirmation() {
        var lastConfirmed = 0L
        for (now in 5_000L..130_000L step 5_000L) {
            assertTrue(DavOperationQueue.observationTimeLeft(lastConfirmed, now) > 0L)
            assertNull(DavOperationQueue.queuedResult("running", ""))
            lastConfirmed = now
        }
        assertEquals(0L, DavOperationQueue.observationTimeLeft(lastConfirmed, 190_000L))
    }

    @Test
    fun negotiationKeepsTransportFailuresSeparateFromAConfirmedLegacyServer() {
        assertEquals(DavOperationQueue.Mode.CLIENT, DavOperationQueue.classifyMode(200, null, null))
        assertEquals(DavOperationQueue.Mode.CLIENT, DavOperationQueue.classifyMode(200, "1", "client"))
        assertEquals(DavOperationQueue.Mode.CLIENT, DavOperationQueue.classifyMode(405, null, null))
        assertEquals(DavOperationQueue.Mode.SERVER, DavOperationQueue.classifyMode(200, "1", "server"))
        assertEquals(DavOperationQueue.Mode.INVALID, DavOperationQueue.classifyMode(200, "1", null))
        assertEquals(DavOperationQueue.Mode.UNAUTHORIZED, DavOperationQueue.classifyMode(401, null, null))
        assertEquals(DavOperationQueue.Mode.FORBIDDEN, DavOperationQueue.classifyMode(403, null, null))
        for (status in listOf(302, 429, 502, 503)) {
            assertEquals(DavOperationQueue.Mode.UNAVAILABLE, DavOperationQueue.classifyMode(status, null, null))
        }
    }

    @Test
    fun onlyTheExplicitMissingReceiptResponseAllowsAnotherUserAction() {
        assertTrue(DavOperationQueue.isMissingReceipt("""{"ocs":{"data":{"code":"operation_batch_not_found"}}}"""))
        assertFalse(DavOperationQueue.isMissingReceipt("""{"ocs":{"data":{"code":"operation_forbidden"}}}"""))
        assertFalse(DavOperationQueue.isMissingReceipt("<html>404</html>"))
        assertFalse(DavOperationQueue.isMissingReceipt(null))
    }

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
    fun synchronousFallbackReadsEveryChildStatusIncludingPartialDelete() {
        val mixed = listOf(listOf(204), listOf(200, 423))
        assertEquals(ResultCode.UNKNOWN_ERROR, DavOperationQueue.multiStatusResult("DELETE", mixed))
        assertEquals(ResultCode.PARTIAL_MOVE_DONE, DavOperationQueue.multiStatusResult("MOVE", mixed))
        assertEquals(ResultCode.PARTIAL_COPY_DONE, DavOperationQueue.multiStatusResult("COPY", mixed))
        assertEquals(ResultCode.WRONG_SERVER_RESPONSE, DavOperationQueue.multiStatusResult("DELETE", listOf(emptyList())))
        assertEquals(ResultCode.WRONG_SERVER_RESPONSE, DavOperationQueue.multiStatusResult("DELETE", emptyList()))
        assertEquals(ResultCode.OK, DavOperationQueue.multiStatusResult("DELETE", listOf(listOf(204))))
        assertFalse(DavOperationQueue.canClearSynchronousReceipt(207, ResultCode.WRONG_SERVER_RESPONSE))
        assertFalse(DavOperationQueue.canClearSynchronousReceipt(207, ResultCode.PARTIAL_MOVE_DONE))
        assertFalse(DavOperationQueue.canClearSynchronousReceipt(207, ResultCode.UNKNOWN_ERROR))
        assertFalse(DavOperationQueue.canClearSynchronousReceipt(206, ResultCode.WRONG_SERVER_RESPONSE))
        assertTrue(DavOperationQueue.canClearSynchronousReceipt(403, ResultCode.FORBIDDEN))
        assertTrue(DavOperationQueue.canClearSynchronousReceipt(207, ResultCode.OK))
    }

    @Test
    fun readsResultFromOcsEnvelope() {
        val id = "a".repeat(32)
        val pending = """{"ocs":{"data":{"id":"$id","entries":[{"status":"running"}]}}}"""
        val complete = """{"ocs":{"data":{"id":"$id","entries":[{"status":"succeeded"}]}}}"""
        assertEquals(DavOperationQueue.QueueEntry(id, "running", null), DavOperationQueue.readQueueEntry(pending))
        assertEquals(DavOperationQueue.QueueEntry(id, "succeeded", ResultCode.OK), DavOperationQueue.readQueueEntry(complete))
    }

    @Test(expected = JSONException::class)
    fun refusesReceiptWithoutAValidBatchId() {
        DavOperationQueue.readQueueEntry("""{"ocs":{"data":{"id":"wrong","entries":[{"status":"succeeded"}]}}}""")
    }

    @Test(expected = JSONException::class)
    fun refusesAnotherBatchDuringReceiptRecovery() {
        val another = "b".repeat(32)
        DavOperationQueue.readQueueEntry("""{"ocs":{"data":{"id":"$another","entries":[{"status":"succeeded"}]}}}""", "a".repeat(32))
    }

    @Test
    fun recoveredReceiptAppearsOnceAndOnlyForItsAccount() {
        val history = FileOperationMonitor.History()
        val batch = FileOperationMonitor.Batch("a".repeat(32), "rename", "running", 1, 0, "source.txt")
        val uncertain = batch.copy(state = "uncertain", done = 1)
        val success = batch.copy(state = "succeeded", done = 1)
        val failure = batch.copy(state = "failed", done = 1, name = "other.txt")
        history.put("alice", "same-request", uncertain)
        history.put("bob", "same-request", failure)
        history.put("alice", "same-request", success)
        assertEquals(listOf(success), FileOperationMonitor.merge(history.list("alice"), listOf(batch)))
        assertEquals(listOf(failure), history.list("bob"))
        assertTrue(history.list("new-account").isEmpty())
    }

    @Test
    fun consecutiveShortcutsRespectPartialSuccessOrderAndAccount() {
        val history = FileOperationMonitor.ShortcutHistory()
        val a = FileOperationMonitor.Batch("a", "move", "failed", 2, 2, "one", createdAt = 2, succeeded = 1)
        val b = a.copy(id = "b", createdAt = 1)
        val ua = a.copy(id = "undo-a", action = "undo", state = "succeeded", createdAt = 3)
        val ub = ua.copy(id = "undo-b")
        val batches = listOf(ua, ub, a, b)
        assertEquals(a, history.next("user", batches, "undo"))
        history.applied("user", a.id, null, ua.id)
        assertEquals(b, history.next("user", batches, "undo"))
        assertEquals(a, history.next("other", batches, "undo"))
        history.applied("user", b.id, null, ub.id)
        assertNull(history.next("user", batches, "undo"))
        assertEquals(ub, history.next("user", batches, "redo"))
        history.applied("user", ub.id, null, "redo-b")
        assertEquals(ua, history.next("user", batches, "redo"))
        assertEquals(a, history.next("user", listOf(a, ua.copy(state = "failed", succeeded = 0)), "undo"))
    }

    @Test
    fun fullHistoryRemovalPropagatesWithoutLosingSessionRecords() {
        val removed = FileOperationMonitor.Batch("a".repeat(32), "move", "succeeded", 1, 1, "one")
        val local = removed.copy(id = "local-test")
        assertEquals(listOf(local), FileOperationMonitor.merge(listOf(local, removed), emptyList(), true))
        val stale = removed.copy(state = "running", done = 0)
        assertEquals(listOf(removed), FileOperationMonitor.merge(listOf(stale), listOf(removed), true))
    }

    @Test
    fun preparationIsReplacedByAcceptanceAndClearedOnRejection() {
        val history = FileOperationMonitor.History()
        val starting = FileOperationMonitor.Batch("preparing-id", "empty-trash", "preparing", 0, null, null)
        history.put("alice", "uuid", starting)
        assertTrue(FileOperationMonitor.isActive(history.list("alice").single().state))
        history.endPreparation("alice", "uuid")
        assertTrue(history.list("alice").isEmpty())
        val accepted = starting.copy(id = "a".repeat(32), state = "running", total = 28011, done = 0)
        history.put("alice", "uuid", starting)
        history.put("alice", "uuid", accepted)
        history.endPreparation("alice", "uuid")
        assertEquals(listOf(accepted), history.list("alice"))
    }

    @Test
    fun keepsActiveOperationsAndBoundsCompletedHistoryPerAccount() {
        val history = FileOperationMonitor.History()
        val running = FileOperationMonitor.Batch("local-active", "copy", "running", 1, 0, "file.txt")
        history.put("alice", running.id, running)
        history.put("bob", "different", running.copy(id = "other", state = "failed", done = 1))
        repeat(55) { i -> history.put("alice", "r$i", running.copy(id = "batch-$i", state = "failed", done = 1)) }
        assertEquals(51, history.list("alice").size)
        assertTrue(running in history.list("alice"))
        assertEquals("other", history.list("bob").single().id)
        assertFalse(history.list("alice").any { it.id == "batch-0" })
    }

    @Test
    fun activeBatchesLeadCompletedHistoryWithoutReplacingConfirmedOutcomes() {
        val completed = FileOperationMonitor.Batch("done", "delete", "succeeded", 1, 1, "one")
        val queued = completed.copy(id = "waiting", state = "queued", done = 0)
        val running = completed.copy(id = "active", state = "running", done = 0)
        val stale = completed.copy(state = "running", done = 0)
        assertEquals(listOf(queued, running, completed), FileOperationMonitor.merge(listOf(completed), listOf(queued, stale, running)))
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
    private fun trash(status: String, vararg entries: String): Pair<String, ResultCode?> {
        val list = entries.joinToString(",") { """{"status":"$it"}""" }
        val snapshot = DavOperationQueue.readTrashResult("""{"ocs":{"data":{"status":"$status","entries":[$list]}}}""".reader())
        return snapshot.state to snapshot.result
    }

    @Test
    fun acceptsAnEmptyOrFullyCompletedTrashSnapshot() {
        assertEquals("succeeded" to ResultCode.OK, trash("completed"))
        assertEquals("succeeded" to ResultCode.OK, trash("completed", "succeeded", "succeeded"))
    }

    @Test
    fun reportsPendingAndPartialTrashOperations() {
        assertEquals("queued" to null, trash("queued"))
        assertEquals("running" to null, trash("running", "succeeded", "running"))
        assertEquals("conflict" to ResultCode.CONFLICT, trash("completed", "succeeded", "conflict"))
    }

    @Test
    fun retainsAnUncertainTrashSnapshotEvenWhenAnEarlierEntryFailed() {
        assertEquals("uncertain" to ResultCode.UNKNOWN_ERROR, trash("completed", "failed", "uncertain"))
        assertEquals("running" to ResultCode.WRONG_SERVER_RESPONSE, trash("completed", "running"))
        assertEquals("unexpected" to ResultCode.WRONG_SERVER_RESPONSE, trash("unexpected"))
    }
    @Test
    fun readsLargeTrashResultsAndIgnoresUnrelatedOcsFields() {
        val longName = "q".repeat(4090)
        val rows = List(48) { """{"source":"$longName","status":"succeeded","error":null}""" }.joinToString(",")
        val response = """{"ocs":{"meta":{"status":"ok"},"data":{"entries":[$rows],"status":"completed"}}}"""
        val snapshot = DavOperationQueue.readTrashResult(response.reader())
        assertEquals("succeeded" to ResultCode.OK, snapshot.state to snapshot.result)
    }

    @Test
    fun nativeTrashPreservesTheConfirmedOutcomeAndBoundedOrdinalDetails() {
        val count = DavOperationQueue.MAX_TRASH_DETAILS + 2
        val rows = (0 until count).joinToString(",") { n ->
            val name = if (n == 0) "trashbin/u/trash/file%20A+.txt" else ""
            val state = if (n == count - 1) "conflict" else "succeeded"
            """{"status":"$state","ordinal":$n,"fileId":22,"source":"$name"}"""
        }
        val id = "b".repeat(32)
        val body = """{"ocs":{"data":{"status":"completed","id":"$id","total":$count,"entries":[$rows]}}}"""
        val result = DavOperationQueue.readTrashResult(
            body.reader(), compact = true, knownNames = mapOf(0 to "earlier", 1 to "seen.txt"),
            listedNames = mapOf(("trashbin/u/trash/file A+.txt" to 22L) to "original.d1234567890")
        )
        assertEquals(id, result.id)
        assertEquals(count, result.total)
        assertEquals("original.d1234567890", result.entries.getValue(0).name)
        assertEquals("seen.txt", result.entries.getValue(1).name)
        assertEquals("#3", result.entries.getValue(2).name)
        assertEquals("conflict", result.entries.getValue(count - 1).state)
        assertEquals(DavOperationQueue.MAX_TRASH_DETAILS, result.entries.size)
        assertEquals(ResultCode.CONFLICT, result.result)
    }

    @Test
    fun nativeTrashUsesAnOrdinalWhenTheDeletedObjectWasReplacedOrNotListed() {
        val id = "a".repeat(32)
        val rows = """{"ordinal":0,"source":"trashbin/u/trash/backend-key","fileId":2,"status":"succeeded"}"""
        val body = """{"ocs":{"data":{"id":"$id","total":1,"status":"completed","entries":[$rows]}}}"""
        val names = mapOf(("trashbin/u/trash/backend-key" to 1L) to "different.txt", ("trashbin/v/trash/backend-key" to 2L) to "wrong-owner")
        val receipt = DavOperationQueue.readTrashResult(body.reader(), compact = true, listedNames = names)
        assertEquals("#1", receipt.entries.getValue(0).name)
    }

    @Test(expected = JSONException::class)
    fun invalidNativeTrashCountCannotBecomeSuccess() {
        val id = "a".repeat(32)
        val body = """{"ocs":{"data":{"id":"$id","total":1,"status":"completed","entries":[]}}}"""
        DavOperationQueue.readTrashResult(body.reader(), compact = true)
    }

    @Test(expected = JSONException::class)
    fun invalidNativeOrdinalCannotReuseAnotherFilesName() {
        val id = "a".repeat(32)
        val body = """{"ocs":{"data":{"id":"$id","total":1,"status":"completed","entries":[{"ordinal":1,"status":"succeeded"}]}}}"""
        DavOperationQueue.readTrashResult(body.reader(), compact = true, knownNames = mapOf(0 to "other.txt"))
    }

    @Test(expected = JSONException::class)
    fun nativeTrashFirstResponseMustMatchItsSavedAcceptance() {
        val id = "a".repeat(32)
        val body = """{"ocs":{"data":{"id":"$id","total":0,"status":"completed","entries":[]}}}"""
        DavOperationQueue.readTrashResult(body.reader(), compact = true, expectedBatch = "b".repeat(32))
    }

    @Test
    fun malformedCompletedTrashKeepsTheRequestForReconciliation() {
        for (invalid in listOf("running", "queued", "unexpected")) {
            val id = "a".repeat(32)
            val body = """{"ocs":{"data":{"id":"$id","total":1,"status":"completed","entries":[{"ordinal":0,"status":"$invalid"}]}}}"""
            val snapshot = DavOperationQueue.readTrashResult(body.reader(), compact = true)
            assertEquals(ResultCode.WRONG_SERVER_RESPONSE, snapshot.result)
            assertFalse(DavOperationQueue.canClearBeforeApply(snapshot.state, checkNotNull(snapshot.result)))
        }
    }

    @Test
    fun legacySettingsAndExplicitMissingRoutesKeepStockDav() {
        assertFalse(FileOperationMonitor.decodePreferences(200, """{"data":{"show_dialog_deletion":true}}""").supported)
        assertFalse(FileOperationMonitor.decodePreferences(404, null).supported)
        assertFalse(FileOperationMonitor.decodePreferences(405, null).supported)
        assertFalse(FileOperationMonitor.decodePreferences(200, """{"data":{"operation_auto_open":true,"trash_available":false,"show_dialog_deletion":false}}""").skipConfirmation)
        for (code in listOf(401, 403, 429, 500, 503)) {
            try {
                FileOperationMonitor.decodePreferences(code, null)
                org.junit.Assert.fail("Unexpected downgrade for HTTP $code")
            } catch (error: FileOperationMonitor.HttpFailure) {
                assertEquals(code, error.status)
            }
        }
    }

    @Test
    fun largeTrashAggregateUsesBoundedMemoryAndRejectsMismatchedCounts() {
        val id = "a".repeat(32)
        val data = """{"ocs":{"data":{"id":"$id","total":28011,"status":"completed","entries":[],"counts":{"succeeded":28011}}}}"""
        val result = DavOperationQueue.readTrashResult(data.reader(), compact = true, expectedBatch = id)
        assertEquals(28011, result.total)
        assertEquals(ResultCode.OK, result.result)
        assertTrue(result.entries.isEmpty())
        try {
            DavOperationQueue.readTrashResult(data.replace("succeeded\":28011", "succeeded\":11").reader(), compact = true)
            org.junit.Assert.fail("Expected inconsistent aggregate to fail")
        } catch (_: JSONException) {
            // Expected malformed receipt.
        }
    }

    @Test
    fun nativeReceiptHeaderIsExplicitOnTheOcsRequest() {
        val request = org.apache.commons.httpclient.methods.GetMethod("https://example.test/receipt")
        DavOperationQueue.nativeTrashHeaders(request)
        assertEquals("true", request.getRequestHeader("OCS-APIRequest").value)
        assertEquals("1", request.getRequestHeader("X-NC-Operation-Queue").value)
        assertEquals("android", request.getRequestHeader("X-NC-Operation-Client").value)
        assertEquals("full", request.getRequestHeader("X-NC-Operation-History").value)
    }
}
