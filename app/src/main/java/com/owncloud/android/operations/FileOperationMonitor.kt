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
        val entries: List<Entry>? = null
    )
    data class Entry(val name: String, val state: String)

    internal class History {
        private val accounts = mutableMapOf<String, LinkedHashMap<String, Batch>>()

        @Synchronized
        fun put(account: String, requestId: String, batch: Batch) {
            val entries = accounts.getOrPut(account) { LinkedHashMap() }
            entries.remove(requestId)
            entries[requestId] = batch
            val completed = entries.filterValues { it.done == it.total }.keys
            completed.take((completed.size - 50).coerceAtLeast(0)).forEach(entries::remove)
        }

        @Synchronized
        fun list(account: String): List<Batch> = accounts[account]?.values?.toList()?.asReversed().orEmpty()
    }

    private val history = History()

    fun rememberTrash(account: String, requestId: String, snapshot: DavOperationQueue.TrashObservation, name: String?) {
        val id = snapshot.id ?: return
        val entries = if (name != null && snapshot.total == 1) listOf(Entry(name, snapshot.state)) else snapshot.entries.values.toList()
        history.put(
            account, requestId,
            Batch(id, if (name == null) "empty-trash" else "purge", snapshot.state, snapshot.total, snapshot.total, name, entries)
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
            history.put(account, id, batch.copy(state = state, done = 1))
        }
    }

    fun localBatches(client: OwnCloudClient): List<Batch> = history.list(client.filesDavUri.toString())

    // A feed response read just before completion can still contain the same active server batch.
    fun merge(local: List<Batch>, remote: List<Batch>): List<Batch> = (local + remote)
        .distinctBy { it.id }
        .sortedByDescending { it.state == "queued" || it.state == "running" }

    fun recent(client: OwnCloudClient): List<Batch> {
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
            source.takeIf { total == 1 && it.isNotEmpty() }?.let { Uri.decode(it.substringAfterLast('/')) }
        )
    }

    fun details(client: OwnCloudClient, id: String): List<Entry> {
        if (!id.matches(Regex("[a-f0-9]{32}"))) throw org.json.JSONException("Invalid file operation ID")
        val data = read(client, GetMethod(client.baseUri.toString().trimEnd('/') + BASE + "/" + id + "?format=json"))
        val entries = data.getJSONArray("entries")
        return (0 until entries.length()).map { index ->
            val entry = entries.getJSONObject(index)
            Entry(Uri.decode(entry.getString("source").trimEnd('/').substringAfterLast('/')), entry.getString("status"))
        }
    }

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
            if (status != HttpStatus.SC_OK) throw IOException("File operation request returned HTTP $status")
            return JSONObject(method.getResponseBodyAsString(MAX_BYTES)).getJSONObject("ocs").getJSONObject("data")
        } finally {
            method.releaseConnection()
        }
    }
}
