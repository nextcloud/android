/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.annotation.WorkerThread
import com.owncloud.android.MainApp
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.OwnCloudClientManagerFactory
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import org.apache.commons.httpclient.DefaultHttpMethodRetryHandler
import org.apache.commons.httpclient.HttpMethodBase
import org.apache.commons.httpclient.HttpStatus
import org.apache.commons.httpclient.methods.GetMethod
import org.apache.commons.httpclient.methods.PostMethod
import org.apache.commons.httpclient.methods.StringRequestEntity
import com.owncloud.android.lib.common.network.WebdavUtils
import org.apache.commons.httpclient.methods.OptionsMethod
import org.apache.commons.httpclient.params.HttpMethodParams
import org.apache.jackrabbit.webdav.DavException
import org.apache.jackrabbit.webdav.client.methods.CopyMethod
import org.apache.jackrabbit.webdav.client.methods.DavMethodBase
import org.apache.jackrabbit.webdav.client.methods.DeleteMethod
import org.apache.jackrabbit.webdav.client.methods.MoveMethod
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.util.UUID

/**
 * Optional asynchronous DAV for interactive file operations. A pending UUID is recorded before
 * mutation. After an uncertain response only GET is allowed, so a replacement file at the same
 * path cannot be moved or deleted by a retry of the original operation.
 */
internal object DavOperationQueue {
    private const val VERSION_HEADER = "X-NC-Operation-Queue"
    private const val CLIENT_HEADER = "X-NC-Operation-Client"
    private const val RECEIPT_HEADER = "X-NC-Operation-Receipt"
    private const val COMPACT_RECEIPT = "compact-v1"
    internal const val MAX_TRASH_DETAILS = 100
    private const val MODE_HEADER = "X-NC-Operation-Mode"
    private const val REQUEST_HEADER = "X-NC-Operation-Request-Id"
    private const val FILE_ID_HEADER = "X-NC-Operation-File-Id"
    private const val PROTOCOL_VERSION = "1"
    private const val STATUS_PATH = "/ocs/v2.php/apps/files/api/v1/operation-batches/"
    private const val STORE_NAME = "dav-operation-queue"
    private const val READ_TIMEOUT = 10_000
    private const val POLL_TIMEOUT = 60_000L
    private const val POLL_INTERVAL = 1_000L
    private const val BACKGROUND_POLL_INTERVAL = 5_000L
    private const val BACKGROUND_POLL_AFTER = 30_000L
    private const val MAX_RESPONSE_BYTES = 64 * 1024
    private const val REDIRECTION_START = 300
    private const val REDIRECTION_END = 399
    private val batchPath = Regex("[a-f0-9]{32}")
    private val requestPattern = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")

    data class Receipt(val key: String, val requestId: String, val destination: String?)

    private data class Pending(val requestId: String, val destination: String?, val location: String? = null) {
        fun serialize(): String = JSONObject()
            .put("requestId", requestId)
            .put("destination", destination)
            .put("location", location)
            .toString()
    }

    /**
     * A null result means that DAV queue negotiation did not select the server. The caller then
     * uses the stock DAV operation, provided there is no earlier submission to recover.
     */
    @JvmStatic
    @WorkerThread
    @JvmOverloads
    fun tryExecute(
        client: OwnCloudClient,
        operation: String,
        source: String,
        destination: String?,
        file: OCFile,
        requireTrash: Boolean = false
    ): RemoteOperationResult<Receipt>? {
        val remoteId = file.remoteId
        if (file.isEncrypted || remoteId.isNullOrEmpty() || source == destination) return null
        val fileId = try {
            file.localId.takeIf { it > 0L }
        } catch (_: NumberFormatException) {
            null
        }
        val filesRoot = client.filesDavUri.toString()
        val key = operationKey(filesRoot, operation, source, destination, remoteId)
        val preferences = getPreferences()
        fun observeDav(pending: Pending): RemoteOperationResult<Receipt> =
            observe(client, preferences, key, pending) { entry ->
                FileOperationMonitor.rememberDav(
                    filesRoot, pending.requestId, entry.id, operation, source, pending.destination, entry.state
                )
            }
        fun resume(record: String): RemoteOperationResult<Receipt> =
            parsePending(record)?.let(::observeDav) ?: RemoteOperationResult(ResultCode.WRONG_SERVER_RESPONSE)
        val previous = synchronized(this) { preferences.getString(key, null) }
        if (previous != null) {
            return resume(previous)
        }
        val mode = discoverMode(client, filesRoot)
        mode.error?.let { return RemoteOperationResult(it) }
        if (mode == Mode.CLIENT) return FileOperationMonitor.trySession(client, operation, source, destination, fileId, file.etag, requireTrash)

        val method = createMutation(client, operation, source, destination)
        val pending = Pending(UUID.randomUUID().toString(), destination)
        val existing = synchronized(this) {
            preferences.getString(key, null) ?: run {
                if (!savePending(preferences, key, pending)) return RemoteOperationResult(ResultCode.UNKNOWN_ERROR)
                null
            }
        }
        if (existing != null) {
            return resume(existing)
        }

        val responseLocation = try {
            method.setRequestHeader(VERSION_HEADER, PROTOCOL_VERSION)
            method.setRequestHeader("Prefer", "respond-async")
            method.setRequestHeader("X-NC-Operation-History", "full")
            if (requireTrash) method.setRequestHeader("X-NC-Require-Trash", "true")
            method.setRequestHeader(REQUEST_HEADER, pending.requestId)
            if (fileId != null) method.setRequestHeader(FILE_ID_HEADER, fileId.toString())
            val code = executeWithoutRedirect(client, method)
            when {
                code == HttpStatus.SC_ACCEPTED -> {
                    val location = resolveStatusUrl(
                        client.baseUri.toString(),
                        method.getResponseHeader("Location")?.value
                    )
                    if (location != null) updateLocation(preferences, key, pending.copy(location = location))
                    location
                }

                definitiveDavResponse(code) -> {
                    // Only this first transmission can fall back. A previously saved UUID only uses GET.
                    if (code == HttpStatus.SC_CONFLICT && isModeChanged(
                            method.getResponseHeader("Content-Type")?.value,
                            method.getResponseBodyAsString(MAX_RESPONSE_BYTES)
                        )
                    ) {
                        clearPending(preferences, key, pending.requestId)
                        return null
                    }
                    val result = davResult(operation, code, method)
                    FileOperationMonitor.rememberDav(
                        filesRoot, pending.requestId, null, operation, source, destination,
                        when {
                            result.isSuccess -> "succeeded"
                            result.code == ResultCode.WRONG_SERVER_RESPONSE -> "uncertain"
                            else -> "failed"
                        }
                    )
                    if (canClearSynchronousReceipt(code, result.code)) clearPending(preferences, key, pending.requestId)
                    return result
                }

                else -> null
            }
        } catch (_: IOException) {
            null
        } catch (_: DavException) {
            null
        } finally {
            method.releaseConnection()
        }
        return observeDav(pending.copy(location = responseLocation))
    }

    /** Returns null when the caller can use the original synchronous trash handler. */
    @WorkerThread
    fun tryTrash(
        client: OwnCloudClient,
        path: String?,
        identity: String?,
        name: String? = null,
        listedNames: Map<Pair<String, Long>, String> = emptyMap()
    ): RemoteOperationResult<Receipt>? {
        val root = client.filesDavUri.toString()
        val key = operationKey(root, "TRASH", path.orEmpty(), null, identity.orEmpty())
        val prefs = getPreferences()
        val pending = Pending(UUID.randomUUID().toString(), null)
        val displayName = name ?: path?.trimEnd('/')?.substringAfterLast('/')
        FileOperationMonitor.startPreparation(root, pending.requestId, displayName)
        return try {
            submitTrash(client, path, identity, listedNames, root, key, prefs, pending, displayName)
        } finally {
            FileOperationMonitor.endPreparation(root, pending.requestId)
        }
    }

    private fun submitTrash(
        client: OwnCloudClient,
        path: String?,
        identity: String?,
        listedNames: Map<Pair<String, Long>, String>,
        root: String,
        key: String,
        prefs: SharedPreferences,
        pending: Pending,
        displayName: String?
    ): RemoteOperationResult<Receipt>? {
        fun observeTrash(record: Pending, preview: Map<Int, String> = emptyMap()) = observe(client, prefs, key, record, preview, listedNames, onTrash = { snapshot ->
            FileOperationMonitor.rememberTrash(root, record.requestId, snapshot, displayName)
        })
        fun resume(record: String): RemoteOperationResult<Receipt> {
            val parsed = parsePending(record) ?: return RemoteOperationResult(ResultCode.WRONG_SERVER_RESPONSE)
            return observeTrash(parsed)
        }
        prefs.getString(key, null)?.let { return resume(it) }
        val mode = discoverMode(client, root)
        mode.error?.let { return RemoteOperationResult(it) }
        if (mode == Mode.CLIENT) return null

        val endpoint = client.baseUri.toString().trimEnd('/') + STATUS_PATH
        // Check the lookup route before mutating, so a lost response remains recoverable.
        val lookup = GetMethod(endpoint + "client-request/" + pending.requestId + "?format=json&compact=1")
        val compact: Boolean
        try {
            nativeTrashHeaders(lookup)
            val status = executeWithoutRedirect(client, lookup)
            compact = lookup.getResponseHeader(RECEIPT_HEADER)?.value == COMPACT_RECEIPT
            if (status == HttpStatus.SC_NOT_FOUND || status == HttpStatus.SC_METHOD_NOT_ALLOWED) {
                if (ocsCode(lookup.getResponseBodyAsString(MAX_RESPONSE_BYTES)) != "operation_batch_not_found") return null
            } else {
                return RemoteOperationResult(false, status, lookup.responseHeaders)
            }
        } catch (_: IOException) {
            return RemoteOperationResult(ResultCode.HOST_NOT_AVAILABLE)
        } finally {
            lookup.releaseConnection()
        }
        val payload = JSONObject().put("requestId", pending.requestId)
        if (path != null) {
            val entry = JSONObject().put("source", WebdavUtils.encodePath(path.trim('/')))
            identity?.toLongOrNull()?.takeIf { it > 0 }?.let { entry.put("fileId", it) }
            payload.put("operation", "delete").put("entries", JSONArray().put(entry))
        }
        val existing = synchronized(this) {
            prefs.getString(key, null) ?: run {
                if (!savePending(prefs, key, pending)) return RemoteOperationResult(ResultCode.UNKNOWN_ERROR)
                null
            }
        }
        if (existing != null) return resume(existing)

        val url = if (path == null) endpoint + "empty-trash" else endpoint.trimEnd('/')
        val post = PostMethod(url + "?format=json&compact=1")
        var accepted = pending
        var preview = emptyMap<Int, String>()
        try {
            nativeTrashHeaders(post)
            post.requestEntity = StringRequestEntity(payload.toString(), "application/json", "UTF-8")
            val code = executeWithoutRedirect(client, post)
            if (compact && code == HttpStatus.SC_ACCEPTED) {
                post.responseBodyAsStream?.bufferedReader(Charsets.UTF_8)?.use {
                    val snapshot = readTrashResult(it, compact = true, listedNames = listedNames)
                    accepted = pending.copy(location = endpoint + checkNotNull(snapshot.id))
                    updateLocation(prefs, key, accepted)
                    preview = snapshot.entries.mapValues { item -> item.value.name }
                    FileOperationMonitor.rememberTrash(root, pending.requestId, snapshot, displayName)
                }
            }
            if (definitiveDavResponse(code) && code >= HttpStatus.SC_BAD_REQUEST) {
                val reason = ocsCode(post.getResponseBodyAsString(MAX_RESPONSE_BYTES))
                clearPending(prefs, key, pending.requestId)
                if (code == HttpStatus.SC_CONFLICT && reason in setOf("client_mode", "requires_client_session")) return null
                return RemoteOperationResult(ResultCode.UNKNOWN_ERROR)
            }
        } catch (_: IOException) {
            // Recover only by UUID. Repeating an empty-trash mutation could include newer deletions.
        } catch (_: JSONException) {
            // A malformed acceptance cannot establish the batch identity. Look up this request's UUID.
        } catch (_: IllegalStateException) {
            // JsonReader rejects malformed property types.
        } finally {
            post.releaseConnection()
        }
        return observeTrash(accepted, preview)
    }

    internal fun nativeTrashHeaders(method: HttpMethodBase) {
        method.setRequestHeader("OCS-APIRequest", "true")
        method.setRequestHeader(VERSION_HEADER, PROTOCOL_VERSION)
        method.setRequestHeader(CLIENT_HEADER, "android")
        method.setRequestHeader("X-NC-Operation-History", "full")
    }

    private fun ocsCode(body: String?): String? = try {
        JSONObject(body.orEmpty()).getJSONObject("ocs").getJSONObject("data").optString("code")
    } catch (_: JSONException) {
        null
    }

    internal data class TrashObservation(
        val id: String?,
        val total: Int,
        val entries: Map<Int, FileOperationMonitor.Entry>,
        val state: String,
        val result: ResultCode?,
        val done: Int?
    )

    /** Read every outcome, retaining bounded names and details for the compact native receipt. */
    internal fun readTrashResult(
        reader: java.io.Reader,
        compact: Boolean = false,
        knownNames: Map<Int, String> = emptyMap(),
        expectedBatch: String? = null,
        listedNames: Map<Pair<String, Long>, String> = emptyMap()
    ): TrashObservation {
        val json = com.google.gson.stream.JsonReader(reader)
        var status: String? = null
        var id: String? = null
        var total = -1
        var count = 0
        var counts: Map<String, Int>? = null
        val entries = linkedMapOf<Int, FileOperationMonitor.Entry>()
        val replaceable = ArrayDeque<Int>()
        var sawEntries = false
        var failure: Pair<String, ResultCode?>? = null
        fun fields(consume: (String) -> Unit) {
            json.beginObject()
            while (json.hasNext()) consume(json.nextName())
            json.endObject()
        }
        fields { outer ->
            if (outer != "ocs") json.skipValue() else fields { key ->
                if (key != "data") json.skipValue() else fields { field ->
                    when (field) {
                        "id" -> id = json.nextString()
                        "total" -> total = json.nextString().toIntOrNull() ?: throw JSONException("Invalid trash total")
                        "status" -> status = json.nextString()
                        "counts" -> {
                            val summary = mutableMapOf<String, Int>()
                            fields { key ->
                                val value = json.nextString().toIntOrNull()
                                if (value == null || value < 0 || key in summary) throw JSONException("Invalid receipt counts")
                                summary[key] = value
                            }
                            counts = summary
                        }
                        "entries" -> {
                            sawEntries = true
                            json.beginArray()
                            while (json.hasNext()) {
                                var state = ""
                                var error = ""
                                var source = ""
                                var fileId: Long? = null
                                var ordinal = -1
                                fields { property ->
                                    when {
                                        property == "status" -> state = json.nextString()
                                        compact && property == "ordinal" ->
                                            ordinal = json.nextString().toIntOrNull() ?: throw JSONException("Invalid trash ordinal")
                                        compact && property == "fileId" && json.peek() != com.google.gson.stream.JsonToken.NULL ->
                                            fileId = json.nextString().toLongOrNull()?.takeIf { it > 0 }
                                        compact && property == "source" -> source = json.nextString()
                                        property == "error" && json.peek() == com.google.gson.stream.JsonToken.STRING -> error = json.nextString()
                                        else -> json.skipValue()
                                    }
                                }
                                if (compact && ordinal != count) throw JSONException("Unexpected trash entry ordinal")
                                val issue = state != "succeeded" && state != "running" && state != "queued"
                                if (compact && (entries.size < MAX_TRASH_DETAILS || (issue && replaceable.isNotEmpty()))) {
                                    if (entries.size == MAX_TRASH_DETAILS) entries.remove(replaceable.removeLast())
                                    // The DAV path identifies a deletion and may contain a timestamp or a backend key.
                                    val label = if (source.isEmpty()) knownNames[count] else fileId?.let { id ->
                                        try {
                                            val path = java.net.URLDecoder.decode(source.trim('/').replace("+", "%2B"), "UTF-8")
                                            listedNames[path to id]
                                        } catch (_: IllegalArgumentException) {
                                            null
                                        }
                                    }
                                    entries[count] = FileOperationMonitor.Entry(label ?: "#${count + 1}", state)
                                    if (!issue) replaceable.addLast(count)
                                }
                                count++
                                if (state != "succeeded") {
                                    val result = queuedResult(state, error) ?: ResultCode.WRONG_SERVER_RESPONSE
                                    if (failure == null || state == "uncertain" || result == ResultCode.WRONG_SERVER_RESPONSE) {
                                        failure = state to result
                                    }
                                }
                            }
                            json.endArray()
                        }
                        else -> json.skipValue()
                    }
                }
            }
        }
        // A paged server can return an empty preview plus exact aggregate counts.
        val summary = counts
        val aggregate = summary != null && sawEntries && count == 0 && total > 0
        if (aggregate) {
            val receipt = checkNotNull(summary)
            if (receipt.values.sumOf { it.toLong() } != total.toLong() ||
                receipt.keys.any { queuedResult(it, "") == ResultCode.WRONG_SERVER_RESPONSE }
            ) throw JSONException("Invalid aggregated trash receipt")
            if (status == "completed") {
                val issue = listOf("running", "queued", "uncertain", "conflict", "failed", "skipped")
                    .firstOrNull { (receipt[it] ?: 0) > 0 }
                if (issue != null) failure = issue to (queuedResult(issue, "") ?: ResultCode.WRONG_SERVER_RESPONSE)
            }
        }
        if ((expectedBatch != null && id != expectedBatch) ||
            (compact && (id?.matches(batchPath) != true || (count != total && !aggregate)))
        ) {
            throw JSONException("Invalid compact trash receipt")
        }
        val (state, result) = when (status) {
            "queued", "running" -> status.orEmpty() to null
            "completed" if sawEntries -> failure ?: ("succeeded" to ResultCode.OK)
            else -> status.orEmpty() to ResultCode.WRONG_SERVER_RESPONSE
        }
        val size = if (aggregate) total else count
        val done = if (result != null) size else summary?.let { size - (it["queued"] ?: 0) - (it["running"] ?: 0) }
        return TrashObservation(id, size, entries, state, result, done)
    }

    /** The caller has applied the successful operation to its local file state. */
    @JvmStatic
    @WorkerThread
    fun markApplied(result: RemoteOperationResult<Receipt>?) {
        if (result?.isSuccess == true) {
            result.resultData?.let { clearPending(getPreferences(), it.key, it.requestId) }
        }
    }

    @JvmStatic
    fun isMoveLocallyReconciled(sourceStillCached: Boolean, originalId: String?, destinationId: String?): Boolean =
        !sourceStillCached && !originalId.isNullOrEmpty() && originalId == destinationId

    internal fun isModeChanged(contentType: String?, body: String?): Boolean {
        val mediaType = contentType?.substringBefore(';')?.trim()
        if (!mediaType.equals("application/json", ignoreCase = true) || body == null) {
            return false
        }
        return try {
            val response = JSONObject(body)
            response.length() == 1 && response.optString("code") == "operation_mode_changed"
        } catch (_: JSONException) {
            false
        }
    }

    internal fun executeWithoutRedirect(client: OwnCloudClient, method: HttpMethodBase, timeout: Int = READ_TIMEOUT): Int {
        method.followRedirects = false
        method.params.soTimeout = timeout
        method.params.setParameter(HttpMethodParams.RETRY_HANDLER, DefaultHttpMethodRetryHandler(0, false))
        method.params.setParameter(HttpMethodParams.USER_AGENT, OwnCloudClientManagerFactory.getUserAgent())
        // OwnCloudClient's single-argument overload can follow redirects with account credentials.
        return client.executeMethod(null, method, null)
    }

    internal enum class Mode(val error: ResultCode? = null) {
        SERVER, CLIENT, UNAUTHORIZED(ResultCode.UNAUTHORIZED), FORBIDDEN(ResultCode.FORBIDDEN),
        UNAVAILABLE(ResultCode.HOST_NOT_AVAILABLE), INVALID(ResultCode.WRONG_SERVER_RESPONSE)
    }

    internal fun discoverMode(client: OwnCloudClient, filesRoot: String): Mode {
        val options = OptionsMethod(filesRoot.trimEnd('/') + "/")
        return try {
            options.setRequestHeader(VERSION_HEADER, PROTOCOL_VERSION)
            classifyMode(
                executeWithoutRedirect(client, options),
                options.getResponseHeader(VERSION_HEADER)?.value,
                options.getResponseHeader(MODE_HEADER)?.value
            )
        } catch (_: IOException) {
            Mode.UNAVAILABLE
        } finally {
            options.releaseConnection()
        }
    }

    internal fun classifyMode(status: Int, version: String?, mode: String?): Mode = when {
        status == HttpStatus.SC_UNAUTHORIZED -> Mode.UNAUTHORIZED
        status == HttpStatus.SC_FORBIDDEN -> Mode.FORBIDDEN
        status == HttpStatus.SC_METHOD_NOT_ALLOWED || status == HttpStatus.SC_NOT_IMPLEMENTED -> Mode.CLIENT
        status !in HttpStatus.SC_OK until REDIRECTION_START -> Mode.UNAVAILABLE
        recognizesServerMode(version, mode) -> Mode.SERVER
        version != PROTOCOL_VERSION || mode == "client" -> Mode.CLIENT
        else -> Mode.INVALID
    }

    internal fun recognizesServerMode(version: String?, mode: String?): Boolean =
        version == PROTOCOL_VERSION && mode == "server"

    private fun createMutation(
        client: OwnCloudClient,
        operation: String,
        source: String,
        destination: String?
    ): DavMethodBase {
        val sourceUrl = client.getFilesDavUri(source)
        return when (operation) {
            "MOVE" -> MoveMethod(sourceUrl, client.getFilesDavUri(checkNotNull(destination)), false)
            "COPY" -> CopyMethod(sourceUrl, client.getFilesDavUri(checkNotNull(destination)), false)
            "DELETE" -> DeleteMethod(sourceUrl)
            else -> error("Unsupported queued DAV operation")
        }
    }

    private fun definitiveDavResponse(code: Int): Boolean {
        if (code in HttpStatus.SC_OK until REDIRECTION_START) return true
        return code in HttpStatus.SC_BAD_REQUEST until HttpStatus.SC_INTERNAL_SERVER_ERROR &&
            code != HttpStatus.SC_REQUEST_TIMEOUT
    }

    private fun davResult(operation: String, code: Int, method: DavMethodBase): RemoteOperationResult<Receipt> {
        if (code == HttpStatus.SC_MULTI_STATUS) {
            val statuses = method.responseBodyAsMultiStatus.responses.map { response ->
                response.status.orEmpty().map { it.statusCode }
            }
            return RemoteOperationResult(multiStatusResult(operation, statuses))
        }
        val success = when (operation) {
            "DELETE" -> code == HttpStatus.SC_OK || code == HttpStatus.SC_NO_CONTENT || code == HttpStatus.SC_NOT_FOUND
            else -> code == HttpStatus.SC_CREATED || code == HttpStatus.SC_NO_CONTENT
        }
        if (success) return RemoteOperationResult(true, method)
        if (code in HttpStatus.SC_OK until REDIRECTION_START) return RemoteOperationResult(ResultCode.WRONG_SERVER_RESPONSE)
        if (code == HttpStatus.SC_PRECONDITION_FAILED) return RemoteOperationResult(ResultCode.INVALID_OVERWRITE)
        return RemoteOperationResult(false, method)
    }

    // A partial collection may already contain committed changes. Reconcile by GET on retry.
    internal fun canClearSynchronousReceipt(status: Int, result: ResultCode): Boolean =
        result != ResultCode.WRONG_SERVER_RESPONSE && (status != HttpStatus.SC_MULTI_STATUS || result == ResultCode.OK)

    internal fun multiStatusResult(operation: String, statuses: List<List<Int>>): ResultCode {
        if (statuses.isEmpty() || statuses.any { it.isEmpty() }) return ResultCode.WRONG_SERVER_RESPONSE
        if (statuses.all { row -> row.all { it in HttpStatus.SC_OK until REDIRECTION_START } }) return ResultCode.OK
        return when (operation) {
            "MOVE" -> ResultCode.PARTIAL_MOVE_DONE
            "COPY" -> ResultCode.PARTIAL_COPY_DONE
            else -> ResultCode.UNKNOWN_ERROR
        }
    }

    private fun observe(
        client: OwnCloudClient,
        preferences: SharedPreferences,
        key: String,
        pending: Pending,
        preview: Map<Int, String> = emptyMap(),
        listedNames: Map<Pair<String, Long>, String> = emptyMap(),
        onTrash: ((TrashObservation) -> Unit)? = null,
        onDavCompletion: (QueueEntry) -> Unit = {}
    ): RemoteOperationResult<Receipt> {
        val base = client.baseUri.toString()
        val trash = onTrash != null
        var knownTrashNames = preview
        val lookup = base.trimEnd('/') + STATUS_PATH + (if (trash) "client-request/" else "request/") + pending.requestId
        val location = resolveStatusUrl(base, pending.location)
        val expectedBatch = location?.substringAfterLast('/')
        var knownTrashBatch = expectedBatch
        // The native trash lookup returns a compact receipt header specific to the client request.
        var url = if (trash) lookup else location ?: lookup
        val started = SystemClock.elapsedRealtime()
        var lastConfirmed = started
        var missingSince: Long? = null
        while (true) {
            val remaining = observationTimeLeft(lastConfirmed, SystemClock.elapsedRealtime())
            if (remaining == 0L) {
                if (missingSince != null && SystemClock.elapsedRealtime() - missingSince >= BACKGROUND_POLL_AFTER) {
                    // A fresh user action can re-evaluate the file or confirm a new trash snapshot.
                    // This invocation never submits a second mutation or falls back to DAV.
                    clearPending(preferences, key, pending.requestId)
                    return RemoteOperationResult(ResultCode.CONFLICT)
                }
                return RemoteOperationResult(ResultCode.TIMEOUT)
            }
            val status = GetMethod(if (trash) "$url?format=json&compact=1" else url)
            try {
                status.setRequestHeader("OCS-APIRequest", "true")
                if (trash) nativeTrashHeaders(status)
                status.setRequestHeader("Accept", "application/json")
                val code = executeWithoutRedirect(client, status, minOf(remaining.toInt(), READ_TIMEOUT))
                val missing = code == HttpStatus.SC_NOT_FOUND && isMissingReceipt(status.getResponseBodyAsString(MAX_RESPONSE_BYTES))
                if (missing && url != lookup) {
                    url = lookup
                    continue
                }
                missingSince = if (missing) missingSince ?: SystemClock.elapsedRealtime() else null
                if (code == HttpStatus.SC_OK) {
                    val (state, result) = if (trash) {
                        val stream = status.responseBodyAsStream ?: return RemoteOperationResult(ResultCode.WRONG_SERVER_RESPONSE)
                        val compact = status.getResponseHeader(RECEIPT_HEADER)?.value == COMPACT_RECEIPT
                        val snapshot = stream.bufferedReader(Charsets.UTF_8).use { readTrashResult(it, compact, knownTrashNames, knownTrashBatch, listedNames) }
                        if (compact) {
                            knownTrashBatch = snapshot.id
                            knownTrashNames = snapshot.entries.mapValues { it.value.name }
                            if (snapshot.result != ResultCode.WRONG_SERVER_RESPONSE) onTrash(snapshot)
                        }
                        snapshot.state to snapshot.result
                    } else {
                        val entry = readQueueEntry(status.getResponseBodyAsString(MAX_RESPONSE_BYTES), expectedBatch)
                        if (entry.result != null && entry.result != ResultCode.WRONG_SERVER_RESPONSE) onDavCompletion(entry)
                        entry.state to entry.result
                    }
                    if (result != null) {
                        return RemoteOperationResult<Receipt>(result).apply {
                            if (isSuccess) resultData = Receipt(key, pending.requestId, pending.destination)
                            if (canClearBeforeApply(state, result)) clearPending(preferences, key, pending.requestId)
                        }
                    }
                    lastConfirmed = SystemClock.elapsedRealtime()
                } else if (code == HttpStatus.SC_UNAUTHORIZED || code == HttpStatus.SC_FORBIDDEN ||
                    code in REDIRECTION_START..REDIRECTION_END
                ) {
                    return RemoteOperationResult(false, code, status.responseHeaders)
                }
            } catch (_: IOException) {
                missingSince = null
                // The operation may already be committed. Retain the UUID and repeat only GET.
            } catch (_: JSONException) {
                return RemoteOperationResult(ResultCode.WRONG_SERVER_RESPONSE)
            } catch (_: IllegalStateException) {
                return RemoteOperationResult(ResultCode.WRONG_SERVER_RESPONSE)
            } finally {
                status.releaseConnection()
            }

            try {
                val now = SystemClock.elapsedRealtime()
                val interval = if (now - started < BACKGROUND_POLL_AFTER) POLL_INTERVAL else BACKGROUND_POLL_INTERVAL
                Thread.sleep(minOf(interval, observationTimeLeft(lastConfirmed, now)))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return RemoteOperationResult(ResultCode.CANCELLED)
            }
        }
    }

    internal fun isMissingReceipt(body: String?): Boolean = ocsCode(body) == "operation_batch_not_found"

    internal fun observationTimeLeft(started: Long, now: Long): Long = (POLL_TIMEOUT - (now - started)).coerceAtLeast(0)

    internal data class QueueEntry(val id: String, val state: String, val result: ResultCode?)

    internal fun readQueueEntry(body: String, expectedBatch: String? = null): QueueEntry {
        val data = JSONObject(body).getJSONObject("ocs").getJSONObject("data")
        val id = data.getString("id")
        if (!batchPath.matches(id) || (expectedBatch != null && id != expectedBatch)) throw JSONException("Invalid file operation ID")
        val entries = data.getJSONArray("entries")
        if (entries.length() != 1) throw JSONException("Expected exactly one file operation")
        val entry = entries.getJSONObject(0)
        val state = entry.getString("status")
        return QueueEntry(id, state, queuedResult(state, entry.optString("error")))
    }

    internal fun canClearBeforeApply(state: String, result: ResultCode): Boolean =
        state != "uncertain" && result != ResultCode.OK && result != ResultCode.WRONG_SERVER_RESPONSE

    internal fun queuedResult(state: String, error: String): ResultCode? = when (state) {
        "queued", "running" -> null
        "succeeded" -> ResultCode.OK
        "uncertain" -> ResultCode.UNKNOWN_ERROR
        "failed", "conflict", "skipped" -> when (error) {
            "destination_exists" -> ResultCode.INVALID_OVERWRITE
            "operation_conflict" -> ResultCode.CONFLICT
            "operation_forbidden" -> ResultCode.FORBIDDEN
            "operation_not_found" -> ResultCode.FILE_NOT_FOUND
            "operation_locked", "file_busy", "operation_busy", "resource_busy" -> ResultCode.LOCKED
            "insufficient_storage" -> ResultCode.QUOTA_EXCEEDED
            else -> if (state == "conflict") ResultCode.CONFLICT else ResultCode.UNKNOWN_ERROR
        }
        else -> ResultCode.WRONG_SERVER_RESPONSE
    }

    internal fun resolveStatusUrl(base: String, location: String?): String? = try {
        if (location.isNullOrBlank()) {
            null
        } else {
            val account = URI(base.trimEnd('/') + "/")
            val status = account.resolve(location)
            val expectedPath = account.rawPath.trimEnd('/') + STATUS_PATH
            val batch = status.rawPath?.takeIf { it.startsWith(expectedPath) }?.removePrefix(expectedPath)
            val supported = account.scheme.equals("http", true) || account.scheme.equals("https", true)
            if (supported && account.rawAuthority != null && status.scheme.equals(account.scheme, ignoreCase = true) &&
                status.rawAuthority.equals(account.rawAuthority, ignoreCase = true) &&
                status.rawUserInfo == null && status.rawQuery == null && status.rawFragment == null &&
                batch != null && batchPath.matches(batch)
            ) status.toASCIIString() else null
        }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: URISyntaxException) {
        null
    }

    internal fun operationKey(
        root: String,
        operation: String,
        source: String,
        destination: String?,
        remoteId: String
    ): String {
        // Repeating "copy here" can generate a new suffix after the first copy succeeded.
        val target = if (operation == "COPY") destination?.trimEnd('/')?.substringBeforeLast('/') else destination
        val command = listOf(root, operation, source, target.orEmpty(), remoteId).joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256").digest(command.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun parsePending(record: String?): Pending? = try {
        record?.let { JSONObject(it) }?.let {
            val requestId = it.getString("requestId")
            if (requestPattern.matches(requestId)) {
                Pending(
                    requestId,
                    it.optString("destination").ifEmpty { null },
                    it.optString("location").ifEmpty { null }
                )
            } else {
                null
            }
        }
    } catch (_: JSONException) {
        null
    }

    private fun savePending(preferences: SharedPreferences, key: String, pending: Pending): Boolean =
        preferences.edit().putString(key, pending.serialize()).commit()

    private fun getPreferences(): SharedPreferences =
        MainApp.getAppContext().getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)

    private fun updateLocation(preferences: SharedPreferences, key: String, pending: Pending) {
        synchronized(this) {
            if (parsePending(preferences.getString(key, null))?.requestId == pending.requestId) {
                savePending(preferences, key, pending)
            }
        }
    }

    private fun clearPending(preferences: SharedPreferences, key: String, requestId: String) {
        synchronized(this) {
            if (parsePending(preferences.getString(key, null))?.requestId == requestId) {
                preferences.edit().remove(key).apply()
            }
        }
    }
}
