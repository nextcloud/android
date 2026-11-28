/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import android.content.Context
import android.os.Handler
import com.nextcloud.client.account.User
import com.nextcloud.common.NextcloudClient
import com.nextcloud.utils.extensions.toNextcloudClient
import com.owncloud.android.MainApp
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.lib.resources.files.DownloadFileRemoteOperation
import com.owncloud.android.utils.FileExportUtils
import io.mockk.every
import io.mockk.mockkObject
import org.apache.commons.io.FileUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID

@Suppress("DEPRECATION")
class DownloadIsolationTest {
    @get:Rule
    val tmpFolder = TemporaryFolder()
    private val user = mock<User> { on { accountName }.thenReturn("download-account") }
    private val context = mock<Context>()
    private val client = mock<OwnCloudClient>()

    @Test
    fun interleavedDownloadsCannotPublishAFileThatAnotherTransferIsStillWriting() = withDownloadEnvironment {
        val first = download()
        val second = download()
        mockDownload { tmpFile, index ->
            if (index == 1) {
                tmpFile.outputStream().use { stream ->
                    stream.write("first-".toByteArray())
                    assertTrue(second.execute(client).isSuccess)
                    assertEquals("second-version", File(second.savePath).readText())
                    stream.write("version".toByteArray())
                    assertEquals("second-version", File(second.savePath).readText())
                }
            } else {
                tmpFile.writeText("second-version")
            }
            ResultCode.OK
        }.use {
            assertTrue(first.execute(client).isSuccess)
        }
        assertEquals("first-version", File(first.savePath).readText())
        assertTrue(downloadTmpRoot.listFiles()!!.isEmpty())
    }

    @Test
    fun cancelledTransferClearsItsPartialFileAndPreviousProcessLeftovers() = withDownloadEnvironment {
        val uploadRoot = tmpFolder.root.resolve("nextcloud/tmp/download-account")
        val upload = uploadRoot.resolve("download-${UUID.randomUUID()}/Books/file.txt").apply {
            parentFile!!.mkdirs()
            writeText("upload")
        }
        val abandoned = downloadTmpRoot.resolve("previous/partial.txt").apply {
            parentFile!!.mkdirs()
            writeText("partial")
        }
        Files.createSymbolicLink(abandoned.resolveSibling("link").toPath(), upload.parentFile!!.toPath())

        mockDownload { tmpFile, _ ->
            assertFalse(abandoned.exists())
            tmpFile.writeText("cancelled")
            ResultCode.CANCELLED
        }.use {
            assertEquals(ResultCode.CANCELLED, download().execute(client).code)
        }

        assertTrue(downloadTmpRoot.listFiles()!!.isEmpty())
        assertEquals("upload", upload.readText())
    }

    @Test
    fun failedCleanupAllowsNewDownloadsWithoutRetryingTheSweep() = withDownloadEnvironment {
        val root = downloadTmpRoot.canonicalFile
        val leftover = root.resolve("previous/partial.txt")
        mockStatic(FileUtils::class.java, CALLS_REAL_METHODS).use { files ->
            files.`when`<Unit> { FileUtils.deleteDirectory(root) }.thenThrow(IOException("Cannot delete leftover"))
            leftover.parentFile!!.mkdirs()
            leftover.writeText("partial")
            mockDownload { tmpFile, index ->
                tmpFile.writeText("download $index")
                ResultCode.OK
            }.use {
                repeat(2) { index ->
                    val operation = download()
                    assertTrue(operation.execute(client).isSuccess)
                    assertEquals("download ${index + 1}", File(operation.savePath).readText())
                }
            }
            files.verify { FileUtils.deleteDirectory(root) }
        }
        assertTrue(leftover.exists())
    }

    @Test
    fun downloadDoesNotUseALinkedTmpRoot() = withDownloadEnvironment {
        val outside = tmpFolder.newFolder("outside")
        val existing = outside.resolve("keep.txt").apply { writeText("keep") }
        downloadTmpRoot.parentFile!!.mkdirs()
        Files.createSymbolicLink(downloadTmpRoot.toPath(), outside.toPath())

        assertFalse(download().execute(client).isSuccess)
        assertEquals("keep", existing.readText())
        assertEquals(listOf(existing), outside.listFiles()!!.toList())
    }

    @Test
    fun exportReadsTheDownloadedFileBeforeCleanup() = withDownloadEnvironment {
        mockDownload { tmpFile, _ ->
            tmpFile.writeText("export-content")
            ResultCode.OK
        }.use {
            mockConstruction(FileExportUtils::class.java) { exporter, _ ->
                doAnswer { call ->
                    assertEquals("export-content", call.getArgument<File>(4).readText())
                    null
                }.whenever(exporter).exportFile(any(), any(), any(), isNull(), any())
            }.use { exporters ->
                assertTrue(download().apply { downloadType = DownloadType.EXPORT }.execute(client).isSuccess)
                verify(exporters.constructed().single()).exportFile(any(), any(), any(), isNull(), any())
            }
        }
        assertTrue(downloadTmpRoot.listFiles()!!.isEmpty())
    }

    private val downloadTmpRoot: File get() = tmpFolder.root.resolve("nextcloud/tmp-downloads")

    private fun download() = DownloadFileOperation(
        user,
        OCFile("/Books/file.txt").apply {
            storagePath = tmpFolder.root.resolve("file.txt").path
            mimeType = "text/plain"
        },
        context
    )

    private fun withDownloadEnvironment(test: () -> Unit) {
        whenever(context.contentResolver).thenReturn(mock())
        mockStatic(Log_OC::class.java).use {
            mockConstruction(Handler::class.java).use { withDownloadClients(test) }
        }
    }

    private fun withDownloadClients(test: () -> Unit) {
        mockStatic(Class.forName("com.nextcloud.utils.extensions.OwnCloudClientExtensionsKt")).use { clients ->
            clients.`when`<NextcloudClient> { client.toNextcloudClient(context) }.thenReturn(mock<NextcloudClient>())
            mockkObject(MainApp.Companion) {
                every { MainApp.getStoragePath() } returns tmpFolder.root.path
                every { MainApp.dataFolder } returns "nextcloud"
                test()
            }
        }
    }

    private fun mockDownload(transfer: (File, Int) -> ResultCode) =
        mockConstruction(DownloadFileRemoteOperation::class.java) { remote, construction ->
            val (remotePath, tmpFolder) = construction.arguments()
            val tmpFile = File(tmpFolder as String, remotePath as String)
            whenever(remote.execute(any<NextcloudClient>())).thenAnswer {
                tmpFile.parentFile!!.mkdirs()
                RemoteOperationResult<Any>(transfer(tmpFile, construction.count))
            }
        }
}
