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
import org.apache.commons.httpclient.methods.OptionsMethod
import org.apache.commons.httpclient.params.HttpMethodParams
import org.apache.jackrabbit.webdav.DavException
import org.apache.jackrabbit.webdav.client.methods.CopyMethod
import org.apache.jackrabbit.webdav.client.methods.DavMethodBase
import org.apache.jackrabbit.webdav.client.methods.DeleteMethod
import org.apache.jackrabbit.webdav.client.methods.MoveMethod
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
    fun tryExecute(
        client: OwnCloudClient,
        operation: String,
        source: String,
        destination: String?,
        file: OCFile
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
        val previous = synchronized(this) { preferences.getString(key, null) }
        if (previous != null) {
            return observeExisting(client, preferences, key, previous)
        }
        if (!serverMode(client, filesRoot)) return null

        val method = createMutation(client, operation, source, destination)
        val pending = Pending(UUID.randomUUID().toString(), destination)
        val existing = synchronized(this) {
            preferences.getString(key, null) ?: run {
                if (!savePending(preferences, key, pending)) return RemoteOperationResult(ResultCode.UNKNOWN_ERROR)
                null
            }
        }
        if (existing != null) {
            return observeExisting(client, preferences, key, existing)
        }

        val responseLocation = try {
            method.setRequestHeader(VERSION_HEADER, PROTOCOL_VERSION)
            method.setRequestHeader("Prefer", "respond-async")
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
                    clearPending(preferences, key, pending.requestId)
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
        return observe(client, preferences, key, pending.copy(location = responseLocation))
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

    private fun executeWithoutRedirect(client: OwnCloudClient, method: HttpMethodBase, timeout: Int = READ_TIMEOUT): Int {
        method.followRedirects = false
        method.params.soTimeout = timeout
        method.params.setParameter(HttpMethodParams.RETRY_HANDLER, DefaultHttpMethodRetryHandler(0, false))
        method.params.setParameter(HttpMethodParams.USER_AGENT, OwnCloudClientManagerFactory.getUserAgent())
        // OwnCloudClient's single-argument overload can follow redirects with account credentials.
        return client.executeMethod(null, method, null)
    }

    private fun serverMode(client: OwnCloudClient, filesRoot: String): Boolean {
        val options = OptionsMethod(filesRoot.trimEnd('/') + "/")
        return try {
            options.setRequestHeader(VERSION_HEADER, PROTOCOL_VERSION)
            val status = executeWithoutRedirect(client, options)
            status in HttpStatus.SC_OK until REDIRECTION_START &&
                recognizesServerMode(
                    options.getResponseHeader(VERSION_HEADER)?.value,
                    options.getResponseHeader(MODE_HEADER)?.value
                )
        } catch (_: IOException) {
            false
        } finally {
            options.releaseConnection()
        }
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
        if (operation == "DELETE") {
            val deleted = code in HttpStatus.SC_OK until REDIRECTION_START || code == HttpStatus.SC_NOT_FOUND
            return RemoteOperationResult(deleted, method)
        }
        if (code == HttpStatus.SC_PRECONDITION_FAILED) return RemoteOperationResult(ResultCode.INVALID_OVERWRITE)
        if (code == HttpStatus.SC_MULTI_STATUS) {
            val failed = method.responseBodyAsMultiStatus.responses.any {
                it.status?.firstOrNull()?.statusCode?.let { status -> status >= REDIRECTION_START } == true
            }
            if (failed) {
                return RemoteOperationResult(
                    if (operation == "MOVE") ResultCode.PARTIAL_MOVE_DONE else ResultCode.PARTIAL_COPY_DONE
                )
            }
            return RemoteOperationResult(true, method)
        }
        return RemoteOperationResult(code == HttpStatus.SC_CREATED || code == HttpStatus.SC_NO_CONTENT, method)
    }

    private fun observeExisting(
        client: OwnCloudClient,
        preferences: SharedPreferences,
        key: String,
        record: String
    ): RemoteOperationResult<Receipt> {
        val pending = parsePending(record) ?: return RemoteOperationResult(ResultCode.WRONG_SERVER_RESPONSE)
        return observe(client, preferences, key, pending)
    }

    private fun observe(
        client: OwnCloudClient,
        preferences: SharedPreferences,
        key: String,
        pending: Pending
    ): RemoteOperationResult<Receipt> {
        val base = client.baseUri.toString()
        val url = resolveStatusUrl(base, pending.location)
            ?: base.trimEnd('/') + STATUS_PATH + "request/" + pending.requestId
        val started = SystemClock.elapsedRealtime()
        while (true) {
            val remaining = observationTimeLeft(started, SystemClock.elapsedRealtime())
            if (remaining == 0L) return RemoteOperationResult(ResultCode.TIMEOUT)
            val status = GetMethod(url)
            try {
                status.setRequestHeader("OCS-APIRequest", "true")
                status.setRequestHeader("Accept", "application/json")
                val code = executeWithoutRedirect(client, status, minOf(remaining.toInt(), READ_TIMEOUT))
                if (code == HttpStatus.SC_OK) {
                    val (state, result) = readQueueEntry(status.getResponseBodyAsString(MAX_RESPONSE_BYTES))
                    if (result != null) {
                        return RemoteOperationResult<Receipt>(result).apply {
                            if (isSuccess) resultData = Receipt(key, pending.requestId, pending.destination)
                            if (canClearBeforeApply(state, result)) clearPending(preferences, key, pending.requestId)
                        }
                    }
                } else if (code == HttpStatus.SC_UNAUTHORIZED || code == HttpStatus.SC_FORBIDDEN ||
                    code in REDIRECTION_START..REDIRECTION_END
                ) {
                    return RemoteOperationResult(false, code, status.responseHeaders)
                }
            } catch (_: IOException) {
                // The operation may already be committed. Retain the UUID and repeat only GET.
            } catch (_: JSONException) {
                return RemoteOperationResult(ResultCode.WRONG_SERVER_RESPONSE)
            } finally {
                status.releaseConnection()
            }

            try {
                val now = SystemClock.elapsedRealtime()
                val interval = if (now - started < BACKGROUND_POLL_AFTER) POLL_INTERVAL else BACKGROUND_POLL_INTERVAL
                Thread.sleep(minOf(interval, observationTimeLeft(started, now)))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return RemoteOperationResult(ResultCode.CANCELLED)
            }
        }
    }

    internal fun observationTimeLeft(started: Long, now: Long): Long = (POLL_TIMEOUT - (now - started)).coerceAtLeast(0)

    internal fun readQueueEntry(body: String): Pair<String, ResultCode?> {
        val entries = JSONObject(body).getJSONObject("ocs").getJSONObject("data").getJSONArray("entries")
        if (entries.length() != 1) throw JSONException("Expected exactly one file operation")
        val entry = entries.getJSONObject(0)
        val state = entry.getString("status")
        return state to queuedResult(state, entry.optString("error"))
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
