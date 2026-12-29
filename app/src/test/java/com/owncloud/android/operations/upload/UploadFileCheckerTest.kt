/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.owncloud.android.operations.upload

import android.content.Context
import com.nextcloud.client.account.User
import com.nextcloud.client.device.BatteryStatus
import com.nextcloud.client.device.PowerManagementService
import com.nextcloud.client.network.Connectivity
import com.nextcloud.client.network.ConnectivityService
import com.owncloud.android.datamodel.FileDataStorageManager
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.lib.resources.files.ExistenceCheckRemoteOperation
import com.owncloud.android.operations.CreateFolderOperation
import org.apache.commons.httpclient.Header
import org.apache.commons.httpclient.HttpStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.MockedConstruction
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.File

@Suppress("DEPRECATION")
class UploadFileCheckerTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val connectivityService: ConnectivityService = mock()
    private val powerManagementService: PowerManagementService = mock()
    private val user: User = mock()
    private val context: Context = mock()
    private val uploadFileResolver: UploadFileResolver = mock()
    private val storageManager: FileDataStorageManager = mock()
    private val client: OwnCloudClient = mock()
    private lateinit var checker: UploadFileChecker
    private lateinit var existingFile: File

    @Before
    fun setUp() {
        whenever(connectivityService.connectivity).thenReturn(Connectivity(isConnected = true, isWifi = true))
        whenever(connectivityService.isInternetWalled()).thenReturn(false)
        whenever(powerManagementService.battery).thenReturn(BatteryStatus(isPluggedIn = true))
        whenever(powerManagementService.isAppRestrictedByPowerSaving).thenReturn(false)
        checker = UploadFileChecker(connectivityService, powerManagementService, user, context, uploadFileResolver)
        existingFile = temporaryFolder.newFile("photo.jpg")
    }

    @Test
    fun `checkConditions returns null when every condition is met`() {
        assertNull(checkConditions(wifiOnly = true, pluggedInOnly = true))
    }

    @Test
    fun `checkConditions reports no network when disconnected`() {
        whenever(connectivityService.connectivity).thenReturn(Connectivity(isConnected = false))

        assertEquals(ResultCode.NO_NETWORK_CONNECTION, checkConditions()?.code)
    }

    @Test
    fun `checkConditions reports no network when internet is walled`() {
        whenever(connectivityService.isInternetWalled()).thenReturn(true)

        assertEquals(ResultCode.NO_NETWORK_CONNECTION, checkConditions()?.code)
    }

    @Test
    fun `checkConditions reports a missing local file`() {
        assertEquals(ResultCode.LOCAL_FILE_NOT_FOUND, checkConditions(file = missingFile())?.code)
    }

    @Test
    fun `checkConditions delays the upload in power save mode`() {
        whenever(powerManagementService.isAppRestrictedByPowerSaving).thenReturn(true)

        assertEquals(ResultCode.DELAYED_IN_POWER_SAVE_MODE, checkConditions()?.code)
    }

    @Test
    fun `checkConditions ignores power save mode when asked to`() {
        whenever(powerManagementService.isAppRestrictedByPowerSaving).thenReturn(true)

        assertNull(checkConditions(ignoringPowerSaveMode = true))
    }

    @Test
    fun `checkConditions ignores power save mode for a plugged in only upload`() {
        whenever(powerManagementService.isAppRestrictedByPowerSaving).thenReturn(true)

        assertNull(checkConditions(pluggedInOnly = true))
    }

    @Test
    fun `checkConditions delays a plugged in only upload while not plugged in`() {
        whenever(powerManagementService.battery).thenReturn(BatteryStatus(isPluggedIn = false))

        assertEquals(ResultCode.DELAYED_FOR_CHARGING, checkConditions(pluggedInOnly = true)?.code)
    }

    @Test
    fun `checkConditions delays a wifi only upload on metered wifi`() {
        whenever(connectivityService.connectivity).thenReturn(Connectivity(isConnected = true, isWifi = false))
        assertEquals(ResultCode.DELAYED_FOR_WIFI, checkConditions(wifiOnly = true)?.code)

        whenever(connectivityService.connectivity)
            .thenReturn(Connectivity(isConnected = true, isWifi = true, isMetered = true))
        assertEquals(ResultCode.DELAYED_FOR_WIFI, checkConditions(wifiOnly = true)?.code)
    }

    @Test
    fun `checkFileExistence maps the server answer`() {
        val expected = mapOf(
            HttpStatus.SC_OK to RemoteFileExistence.EXISTS,
            HttpStatus.SC_NOT_FOUND to RemoteFileExistence.DOES_NOT_EXIST,
            HttpStatus.SC_UNAUTHORIZED to RemoteFileExistence.UNAUTHORIZED,
            HttpStatus.SC_INTERNAL_SERVER_ERROR to RemoteFileExistence.CHECK_FAILED
        )

        expected.forEach { (status, existence) ->
            mockExistenceChecks(defaultStatus = status).use {
                assertEquals(existence, UploadFileChecker.checkFileExistence(client, FILE_PATH, null, false))
            }
        }
    }

    @Test
    fun `checkFileExistence matches encrypted names case insensitively without a request`() {
        mockExistenceChecks().use { checks ->
            val existence = UploadFileChecker.checkFileExistence(client, FILE_PATH, listOf("PHOTO.JPG"), true)

            assertEquals(RemoteFileExistence.EXISTS, existence)
            assertTrue(checks.constructed().isEmpty())
        }
    }

    @Test
    fun `checkFileExistence treats encrypted names without a match as absent`() {
        val withOtherName = UploadFileChecker.checkFileExistence(client, FILE_PATH, listOf("other.jpg"), true)
        val withoutNames = UploadFileChecker.checkFileExistence(client, FILE_PATH, null, true)

        assertEquals(RemoteFileExistence.DOES_NOT_EXIST, withOtherName)
        assertEquals(RemoteFileExistence.DOES_NOT_EXIST, withoutNames)
    }

    @Test
    fun `findAvailableRemotePath adds the suffix before the extension`() {
        assertEquals("/dir/photo (2).jpg", findAvailableRemotePath(FILE_PATH))
    }

    @Test
    fun `findAvailableRemotePath skips taken candidates`() {
        assertEquals("/dir/photo (3).jpg", findAvailableRemotePath(FILE_PATH, "/dir/photo (2).jpg" to HttpStatus.SC_OK))
    }

    @Test
    fun `findAvailableRemotePath ignores dots in parent folder names`() {
        assertEquals("/my.folder/file (2)", findAvailableRemotePath("/my.folder/file"))
    }

    @Test
    fun `findAvailableRemotePath keeps hidden file names intact`() {
        assertEquals("/dir/.hidden (2)", findAvailableRemotePath("/dir/.hidden"))
    }

    @Test
    fun `findAvailableRemotePath returns null when a check fails`() {
        assertNull(findAvailableRemotePath(FILE_PATH, "/dir/photo (2).jpg" to HttpStatus.SC_INTERNAL_SERVER_ERROR))
        assertNull(findAvailableRemotePath(FILE_PATH, "/dir/photo (2).jpg" to HttpStatus.SC_UNAUTHORIZED))
    }

    @Test
    fun `findAvailableRemotePath gives up when every candidate is taken`() {
        mockExistenceChecks(defaultStatus = HttpStatus.SC_FORBIDDEN).use {
            assertNull(UploadFileChecker.findAvailableRemotePath(client, FILE_PATH, null, false))
        }
    }

    @Test
    fun `findAvailableRemotePath uses encrypted names without a request`() {
        mockExistenceChecks().use { checks ->
            val names = listOf("photo.jpg", "PHOTO (2).JPG")
            val path = UploadFileChecker.findAvailableRemotePath(client, FILE_PATH, names, true)

            assertEquals("/dir/photo (3).jpg", path)
            assertTrue(checks.constructed().isEmpty())
        }
    }

    @Test
    fun `ensureFolderExists succeeds for a folder known remotely and locally`() {
        whenever(storageManager.getFileByPath(FOLDER_PATH)).thenReturn(OCFile(FOLDER_PATH))

        assertEquals(ResultCode.OK, ensureFolderExists(HttpStatus.SC_OK, createIfMissing = false).code)
        verify(uploadFileResolver, never()).createLocalFolder(any())
    }

    @Test
    fun `ensureFolderExists creates the missing local folder`() {
        whenever(uploadFileResolver.createLocalFolder(FOLDER_PATH)).thenReturn(OCFile(FOLDER_PATH))

        assertEquals(ResultCode.OK, ensureFolderExists(HttpStatus.SC_OK, createIfMissing = false).code)
    }

    @Test
    fun `ensureFolderExists reports a local folder that cannot be created`() {
        assertEquals(ResultCode.CANNOT_CREATE_FILE, ensureFolderExists(HttpStatus.SC_OK, createIfMissing = false).code)
    }

    @Test
    fun `ensureFolderExists creates the missing remote folder when allowed`() {
        whenever(storageManager.getFileByPath(FOLDER_PATH)).thenReturn(OCFile(FOLDER_PATH))

        mockFolderCreation().use { creations ->
            assertEquals(ResultCode.OK, ensureFolderExists(HttpStatus.SC_NOT_FOUND, createIfMissing = true).code)
            assertEquals(1, creations.constructed().size)
        }
    }

    @Test
    fun `ensureFolderExists does not create the missing remote folder when not allowed`() {
        mockFolderCreation().use { creations ->
            assertEquals(ResultCode.FILE_NOT_FOUND, ensureFolderExists(HttpStatus.SC_NOT_FOUND, false).code)
            assertTrue(creations.constructed().isEmpty())
        }
    }

    @Test
    fun `ensureFolderExists stops on failed or unauthorized checks`() {
        mockFolderCreation().use { creations ->
            assertEquals(ResultCode.UNAUTHORIZED, ensureFolderExists(HttpStatus.SC_UNAUTHORIZED, true).code)
            assertFalse(ensureFolderExists(HttpStatus.SC_INTERNAL_SERVER_ERROR, true).isSuccess)
            assertTrue(creations.constructed().isEmpty())
        }
        verify(uploadFileResolver, never()).createLocalFolder(any())
    }

    private fun checkConditions(
        file: File = existingFile,
        wifiOnly: Boolean = false,
        pluggedInOnly: Boolean = false,
        ignoringPowerSaveMode: Boolean = false
    ) = checker.checkConditions(FILE_PATH, file, wifiOnly, pluggedInOnly, ignoringPowerSaveMode)

    private fun missingFile() = File(temporaryFolder.root, "missing.jpg")

    private fun findAvailableRemotePath(remotePath: String, vararg statuses: Pair<String, Int>): String? =
        mockExistenceChecks(mapOf(*statuses)).use {
            UploadFileChecker.findAvailableRemotePath(client, remotePath, null, false)
        }

    private fun ensureFolderExists(status: Int, createIfMissing: Boolean): RemoteOperationResult<*> =
        mockExistenceChecks(defaultStatus = status).use {
            checker.ensureFolderExists(client, storageManager, FOLDER_PATH, createIfMissing)
        }

    private fun mockExistenceChecks(
        statuses: Map<String, Int> = emptyMap(),
        defaultStatus: Int = HttpStatus.SC_NOT_FOUND
    ): MockedConstruction<ExistenceCheckRemoteOperation> =
        Mockito.mockConstruction(ExistenceCheckRemoteOperation::class.java) { operation, context ->
            val status = statuses[context.arguments().first()] ?: defaultStatus
            whenever(operation.execute(any<OwnCloudClient>())).thenReturn(existenceResult(status))
        }

    private fun mockFolderCreation(): MockedConstruction<CreateFolderOperation> =
        Mockito.mockConstruction(CreateFolderOperation::class.java) { operation, _ ->
            whenever(operation.execute(any<OwnCloudClient>())).thenReturn(RemoteOperationResult<Any>(ResultCode.OK))
        }

    private fun existenceResult(status: Int): RemoteOperationResult<Any?> =
        RemoteOperationResult(status in SUCCESSFUL_EXISTENCE_STATUSES, status, "", noHeaders)

    companion object {
        private const val FILE_PATH = "/dir/photo.jpg"
        private const val FOLDER_PATH = "/dir/"
        private val noHeaders: Array<Header>? = null
        private val SUCCESSFUL_EXISTENCE_STATUSES =
            setOf(HttpStatus.SC_OK, HttpStatus.SC_UNAUTHORIZED, HttpStatus.SC_FORBIDDEN)
    }
}
