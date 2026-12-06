/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import com.owncloud.android.lib.common.OwnCloudClient
import org.apache.commons.httpclient.HttpMethodBase
import org.apache.commons.httpclient.HttpStatus
import org.apache.commons.httpclient.methods.GetMethod
import org.apache.commons.httpclient.methods.PostMethod
import org.apache.commons.httpclient.methods.StringRequestEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import android.net.Uri
import java.net.URI

internal object FileOperationMonitor {
    private const val BASE = "/ocs/v2.php/apps/files/api/v1/operation-batches"
    private const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_VISIBLE = 100

    data class Batch(
        val id: String,
        val operation: String,
        val state: String,
        val total: Int,
        val done: Int?,
        val name: String?,
        val entries: List<Entry>? = null,
        val createdAt: Long = System.currentTimeMillis() / 1000,
        val action: String? = null,
        val receipt: String? = null,
        val retryCommand: String? = null,
        val succeeded: Int = if (state == "succeeded") total else 0
    )
    fun isActive(state: String) = state in setOf("preparing", "queued", "running")

    data class Entry(val name: String, val state: String, val ordinal: Int? = null, val destination: String? = null, val error: String? = null)
    data class Page(val entries: List<Entry>, val nextAfter: Int?)
    data class Preferences(val autoOpen: Boolean = false, val skipConfirmation: Boolean = false, val trashAvailable: Boolean = false, val supported: Boolean = false)

    internal class ShortcutHistory {
        private data class Target(val id: String, val ordinal: Int?)
        private val consumed = mutableMapOf<String, LinkedHashMap<Target, String>>()

        @Synchronized
        fun applied(account: String, source: String, ordinal: Int?, result: String) {
            val entries = consumed.getOrPut(account) { LinkedHashMap() }
            val key = Target(source, ordinal)
            entries.remove(key)
            entries[key] = result
            if (entries.size > 512) entries.remove(entries.keys.first())
        }

        @Synchronized
        fun next(account: String, batches: List<Batch>, action: String): Batch? {
            val byId = batches.associateBy { it.id }
            val entries = consumed[account]
            // A rejected inverse consumed no files. The original can be chosen again.
            entries?.entries?.removeAll { (_, id) ->
                byId[id]?.let { !isActive(it.state) && it.succeeded == 0 } == true
            }
            val used = entries?.keys?.map { it.id }?.toSet().orEmpty()
            val order = entries?.values?.withIndex()?.associate { it.value to it.index }.orEmpty()
            return batches.filter { it.id !in used && it.canReverse && (it.action == "undo") == (action == "redo") }
                .sortedWith(compareByDescending<Batch> { it.createdAt }.thenByDescending { order[it.id] ?: -1 })
                .firstOrNull()
        }
    }

    val Batch.canReverse: Boolean
        get() = !isActive(state) && succeeded > 0 && operation !in setOf("empty-trash", "purge")

    val shortcuts = ShortcutHistory()

    internal class History {
        val changes = kotlinx.coroutines.flow.MutableStateFlow(0L)
        private val accounts = mutableMapOf<String, LinkedHashMap<String, Batch>>()

        @Synchronized
        fun put(account: String, requestId: String, batch: Batch) {
            val entries = accounts.getOrPut(account) { LinkedHashMap() }
            entries.remove(requestId)
            entries[requestId] = batch
            changes.value++
            val completed = entries.filterValues { it.done == it.total }.keys
            completed.take((completed.size - 50).coerceAtLeast(0)).forEach(entries::remove)
        }

        @Synchronized
        fun endPreparation(account: String, requestId: String) {
            val entries = accounts[account] ?: return
            if (entries[requestId]?.state == "preparing") {
                entries.remove(requestId)
                changes.value++
            }
        }

        @Synchronized
        fun forget(account: String, id: String?) {
            val records = accounts[account] ?: return
            records.entries.removeAll { (_, batch) -> (id == null || batch.id == id) && batch.done == batch.total }
        }

        @Synchronized
        fun list(account: String): List<Batch> = accounts[account]?.values?.toList()?.asReversed().orEmpty()
    }

    private val history = History()
    private val fullHistoryAccounts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val serverId = Regex("[a-f0-9]{32}")
    val changes: kotlinx.coroutines.flow.StateFlow<Long> get() = history.changes

    fun startPreparation(account: String, requestId: String, name: String?) {
        val batch = Batch("preparing-$requestId", if (name == null) "empty-trash" else "purge", "preparing", 0, null, name)
        history.put(account, requestId, batch)
    }

    fun endPreparation(account: String, requestId: String) = history.endPreparation(account, requestId)

    fun rememberTrash(account: String, requestId: String, snapshot: DavOperationQueue.TrashObservation, name: String?) {
        val id = snapshot.id ?: return
        val entries = if (name != null && snapshot.total == 1) listOf(Entry(name, snapshot.state)) else snapshot.entries.values.toList()
        history.put(
            account, requestId,
            Batch(id, if (name == null) "empty-trash" else "purge", snapshot.state, snapshot.total, snapshot.done, name, entries.takeIf { it.size == snapshot.total })
        )
    }

    fun rememberDav(
        account: String,
        requestId: String,
        batchId: String?,
        operation: String,
        source: String,
        destination: String?,
        state: String
    ) {
        val name = source.trimEnd('/').substringAfterLast('/')
        val action = if (operation == "MOVE" &&
            source.trimEnd('/').substringBeforeLast('/') == destination?.trimEnd('/')?.substringBeforeLast('/')
        ) "rename" else operation.lowercase(java.util.Locale.ROOT)
        history.put(account, requestId, Batch(batchId ?: "request-$requestId", action, state, 1, 1, name))
    }

    @JvmStatic
    fun <T> executeLocal(
        client: OwnCloudClient?,
        operation: String,
        name: String?,
        request: java.util.function.Supplier<com.owncloud.android.lib.common.operations.RemoteOperationResult<T>>
    ): com.owncloud.android.lib.common.operations.RemoteOperationResult<T> {
        if (client == null) return request.get()
        val account = client.filesDavUri.toString()
        val id = "local-" + java.util.UUID.randomUUID()
        val batch = Batch(id, operation, "running", 1, 0, name)
        history.put(account, id, batch)
        var state = "uncertain"
        try {
            return request.get().also { state = if (it.isSuccess) "succeeded" else "failed" }
        } finally {
            history.put(account, id, batch.copy(state = state, done = 1, succeeded = if (state == "succeeded") 1 else 0))
        }
    }

    fun forgetLocal(client: OwnCloudClient, id: String?) = history.forget(client.filesDavUri.toString(), id)

    fun localBatches(client: OwnCloudClient): List<Batch> = history.list(client.filesDavUri.toString())

    // A feed response read just before completion can still contain the same active server batch.
    fun merge(local: List<Batch>, remote: List<Batch>, authoritative: Boolean = false): List<Batch> {
        val remoteById = remote.associateBy { it.id }
        val candidates = local.mapNotNull { item ->
            val current = remoteById[item.id]
            when {
                current != null && (authoritative || isActive(item.state)) -> current.copy(name = item.name ?: current.name)
                current == null && authoritative && item.id.matches(serverId) -> null
                else -> item
            }
        }
        return (candidates + remote).distinctBy { it.id }
            .sortedWith(compareByDescending<Batch> { isActive(it.state) }
                .thenByDescending { remoteById[it.id]?.createdAt ?: it.createdAt }.thenByDescending { it.id })
    }

    fun timeline(client: OwnCloudClient): Pair<List<Batch>, Boolean> {
        val remote = runCatching { recent(client) }
        return merge(localBatches(client), remote.getOrDefault(emptyList()),
            remote.isSuccess && fullHistoryAccounts.contains(client.filesDavUri.toString())) to remote.isFailure
    }

    private fun recent(client: OwnCloudClient): List<Batch> {
        val url = client.baseUri.toString().trimEnd('/') + BASE
        val recent = read(client, GetMethod(url + "?format=json")).getJSONArray("batches")
        return batches(recent)
    }

    private fun batches(array: JSONArray) = (0 until array.length()).map { index ->
        val batch = array.getJSONObject(index)
        val total = batch.getInt("total")
        val first = batch.optJSONObject("first")
        val source = first?.optString("source").orEmpty()
        val destination = first?.optString("destination").orEmpty()
        val counts = batch.optJSONObject("counts")
        val operation = when {
            batch.optBoolean("emptyTrash") -> "empty-trash"
            batch.getString("operation") == "delete" && source.startsWith("trashbin/") -> "purge"
            batch.getString("operation") == "move" && total == 1 && source.isNotEmpty() && destination.isNotEmpty() &&
                source.substringBeforeLast('/') == destination.substringBeforeLast('/') -> "rename"
            else -> batch.getString("operation")
        }
        val state = batch.getString("status")
        val result = when {
            state != "completed" || counts == null -> state
            counts.optInt("uncertain") > 0 -> "uncertain"
            counts.optInt("succeeded") == total -> "succeeded"
            else -> "failed"
        }
        Batch(
            batch.getString("id"), operation, result, total,
            counts?.let { total - it.optInt("running") - it.optInt("queued") },
            source.takeIf { it.isNotEmpty() }?.let { Uri.decode(it.substringAfterLast('/')) },
            createdAt = batch.optLong("createdAt", 0),
            action = batch.optString("action").takeUnless { it.isBlank() || it == "null" },
            succeeded = counts?.optInt("succeeded") ?: if (result == "succeeded") total else 0
        )
    }

    fun details(client: OwnCloudClient, id: String, after: Int): Page {
        require(id.matches(Regex("[a-f0-9]{32}")))
        val url = client.baseUri.toString().trimEnd('/') + BASE + "/" + id
        val data = try {
            read(client, GetMethod("$url/entries?format=json&after=$after&limit=50"))
        } catch (failure: HttpFailure) {
            if (failure.status != 404 || after != -1) throw failure
            read(client, GetMethod("$url?format=json"))
        }
        val entries = data.getJSONArray("entries")
        return Page((0 until entries.length()).map { index ->
            val entry = entries.getJSONObject(index)
            val ordinal = entry.optInt("ordinal", index)
            Entry(
                entry.optString("source").takeUnless { it.isBlank() || it == "null" }?.let(Uri::decode) ?: "#${ordinal + 1}",
                entry.getString("status"), ordinal,
                entry.optString("destination").takeUnless { it.isBlank() || it == "null" }?.let(Uri::decode),
                entry.optString("error").takeUnless { it.isBlank() || it == "null" }
            )
        }, if (data.isNull("nextAfter")) null else data.getInt("nextAfter"))
    }

    private fun sessionMutation(client: OwnCloudClient, command: JSONObject): String? {
        val url = client.baseUri.toString().trimEnd('/') + BASE + "/session/execute?format=json"
        val method = PostMethod(url).apply {
            setRequestHeader("OCS-APIRequest", "true")
            requestEntity = StringRequestEntity(command.toString(), "application/json", "UTF-8")
        }
        try {
            val status = DavOperationQueue.executeWithoutRedirect(client, method)
            val data = JSONObject(method.getResponseBodyAsString(65536)).getJSONObject("ocs").getJSONObject("data")
            if (status != 200 || data.optString("status") != "succeeded") {
                throw SessionFailure(data.optString("code", "operation_failed"), data.optString("status") == "uncertain" || status >= 500)
            }
            return data.optString("receipt").takeUnless { it.isBlank() || it == "null" }
        } finally {
            method.releaseConnection()
        }
    }

    private class SessionFailure(val code: String, val uncertain: Boolean) : IOException(code)

    fun trySession(client: OwnCloudClient, operation: String, source: String, destination: String?, fileId: Long?, etag: String?, requireTrash: Boolean):
        com.owncloud.android.lib.common.operations.RemoteOperationResult<DavOperationQueue.Receipt>? {
        if (fileId == null) return null
        val available = try {
            preferences(client).supported
        } catch (_: Exception) {
            return com.owncloud.android.lib.common.operations.RemoteOperationResult(com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode.HOST_NOT_AVAILABLE)
        }
        if (!available) return null
        fun davPath(path: String): String? = URI(client.getFilesDavUri(path)).rawPath.substringAfter("/remote.php/dav/", "").trimEnd('/').takeIf { it.startsWith("files/") }
        val origin = davPath(source) ?: return null
        val target = destination?.let { davPath(it) ?: return null }
        val entry = JSONObject().put("source", origin).put("fileId", fileId).put("destination", target)
        etag?.trim('"')?.takeIf { tag -> tag.length in 1..256 && tag.all { it.code in 33..126 && it !in "\"[]" } }?.let {
            entry.put("sourceEtag", "\"$it\"")
        }
        if (requireTrash) entry.put("requireTrash", true)
        val command = JSONObject().put("operation", operation.lowercase(java.util.Locale.ROOT)).put("entry", entry)
        val name = source.trimEnd('/').substringAfterLast('/')
        val type = if (operation == "MOVE" && origin.substringBeforeLast('/') == target?.substringBeforeLast('/')) "rename" else operation.lowercase(java.util.Locale.ROOT)
        val id = "local-" + java.util.UUID.randomUUID()
        val account = client.filesDavUri.toString()
        val batch = Batch(id, type, "running", 1, 0, name)
        history.put(account, id, batch)
        return try {
            val receipt = sessionMutation(client, command)
            history.put(account, id, batch.copy(state = "succeeded", done = 1, succeeded = 1, receipt = receipt))
            com.owncloud.android.lib.common.operations.RemoteOperationResult(com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode.OK)
        } catch (failure: Exception) {
            val rejected = failure as? SessionFailure
            if (rejected?.code == "requires_client_session" && !rejected.uncertain) {
                history.put(account, id, batch.copy(done = 1))
                history.forget(account, id)
                return null
            }
            val uncertain = rejected == null || rejected.uncertain
            history.put(account, id, batch.copy(state = if (uncertain) "uncertain" else "failed", done = 1,
                retryCommand = command.toString().takeUnless { uncertain }))
            com.owncloud.android.lib.common.operations.RemoteOperationResult(DavOperationQueue.queuedResult(if (uncertain) "uncertain" else "failed", rejected?.code.orEmpty()))
        }
    }

    fun localAction(client: OwnCloudClient, id: String, action: String): String {
        val account = client.filesDavUri.toString()
        val original = history.list(account).firstOrNull { it.id == id } ?: throw IOException("operation_batch_not_found")
        val command = when (action) {
            "retry" -> original.retryCommand?.let(::JSONObject)
            "redo" -> original.receipt?.takeIf { original.action == "undo" }?.let { JSONObject().put("receipt", it) }
            else -> original.receipt?.let { JSONObject().put("receipt", it) }
        } ?: throw IOException(action + "_unavailable")
        val receipt = sessionMutation(client, command)
        val nextId = "local-" + java.util.UUID.randomUUID()
        history.put(account, nextId, Batch(nextId, original.operation, "succeeded", 1, 1, original.name, action = action, receipt = receipt))
        return nextId
    }

    fun action(client: OwnCloudClient, id: String?, action: String, ordinal: Int? = null, requestId: String = java.util.UUID.randomUUID().toString()): String? {
        require(id == null || id.matches(Regex("[a-f0-9]{32}")))
        val url = client.baseUri.toString().trimEnd('/') + BASE + (id?.let { "/$it" } ?: "")
        val method = if (action == "forget") {
            org.apache.commons.httpclient.methods.DeleteMethod("$url?format=json")
        } else {
            require(action in setOf("undo", "redo", "retry") && id != null)
            PostMethod("$url/$action?format=json").apply {
                val json = JSONObject().put("requestId", requestId).put("ordinal", ordinal)
                requestEntity = StringRequestEntity(json.toString(), "application/json", "UTF-8")
            }
        }
        try {
            method.setRequestHeader("OCS-APIRequest", "true")
            val status = DavOperationQueue.executeWithoutRedirect(client, method)
            if (status !in 200..299) {
                val code = runCatching { JSONObject(method.getResponseBodyAsString(8192)).getJSONObject("ocs").getJSONObject("data").optString("code") }.getOrNull()
                throw IOException(code?.takeIf { it.isNotBlank() } ?: "HTTP $status")
            }
            return if (action == "forget") null else JSONObject(method.getResponseBodyAsString(65536))
                .getJSONObject("ocs").getJSONObject("data").getString("id")
        } finally {
            method.releaseConnection()
        }
    }

    fun isComplete(client: OwnCloudClient, id: String): Boolean {
        require(id.matches(Regex("[a-f0-9]{32}")))
        val url = client.baseUri.toString().trimEnd('/') + BASE + "/$id?format=json&compact=1"
        return read(client, GetMethod(url)).getString("status") == "completed"
    }

    fun preferences(client: OwnCloudClient): Preferences {
        val method = GetMethod(client.baseUri.toString().trimEnd('/') + "/index.php/apps/files/api/v1/configs")
        return try {
            method.setRequestHeader("OCS-APIRequest", "true")
            method.setRequestHeader("Accept", "application/json")
            val status = DavOperationQueue.executeWithoutRedirect(client, method)
            decodePreferences(status, if (status == 200) method.getResponseBodyAsString(MAX_BYTES) else null).also {
                if (it.supported) fullHistoryAccounts.add(client.filesDavUri.toString())
                else fullHistoryAccounts.remove(client.filesDavUri.toString())
            }
        } finally {
            method.releaseConnection()
        }
    }

    internal fun decodePreferences(status: Int, body: String?): Preferences {
        if (status == HttpStatus.SC_NOT_FOUND || status == HttpStatus.SC_METHOD_NOT_ALLOWED) return Preferences()
        if (status != HttpStatus.SC_OK) throw HttpFailure(status)
        val data = JSONObject(body.orEmpty()).getJSONObject("data")
        val trash = data.optBoolean("trash_available")
        return Preferences(data.optBoolean("operation_auto_open"), trash && !data.optBoolean("show_dialog_deletion", true), trash, data.has("operation_auto_open"))
    }

    fun updatePreference(client: OwnCloudClient, key: String, enabled: Boolean) {
        require(key == "show_dialog_deletion" || key == "operation_auto_open")
        val method = org.apache.commons.httpclient.methods.PutMethod(client.baseUri.toString().trimEnd('/') + "/index.php/apps/files/api/v1/config/$key")
        try {
            method.setRequestHeader("OCS-APIRequest", "true")
            method.setRequestHeader("Accept", "application/json")
            method.requestEntity = StringRequestEntity(JSONObject().put("value", enabled).toString(), "application/json", "UTF-8")
            val status = DavOperationQueue.executeWithoutRedirect(client, method)
            if (status != 200) throw HttpFailure(status)
        } finally {
            method.releaseConnection()
        }
    }

    class HttpFailure(val status: Int) : IOException("HTTP $status")

    fun busy(client: OwnCloudClient, paths: List<String>): Set<String> {
        if (paths.isEmpty()) return emptySet()
        val sources = paths.take(MAX_VISIBLE).associateBy { URI(client.getFilesDavUri(it)).rawPath }
        val payload = JSONObject().put("entries", JSONArray(sources.keys))
        val query = PostMethod(client.baseUri.toString().trimEnd('/') + BASE + "/busy?format=json")
        query.requestEntity = StringRequestEntity(payload.toString(), "application/json", "UTF-8")
        val busy = read(client, query).getJSONArray("busy")
        return (0 until busy.length()).mapNotNull { sources[busy.getString(it)] }.toSet()
    }

    private fun read(client: OwnCloudClient, method: HttpMethodBase): JSONObject {
        try {
            method.setRequestHeader("OCS-APIRequest", "true")
            method.setRequestHeader("Accept", "application/json")
            val status = DavOperationQueue.executeWithoutRedirect(client, method)
            if (status != HttpStatus.SC_OK) throw HttpFailure(status)
            return JSONObject(method.getResponseBodyAsString(MAX_BYTES)).getJSONObject("ocs").getJSONObject("data")
        } finally {
            method.releaseConnection()
        }
    }
}
