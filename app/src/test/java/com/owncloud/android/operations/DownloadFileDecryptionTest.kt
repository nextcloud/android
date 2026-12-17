/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Nextcloud GmbH and Nextcloud contributors
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.owncloud.android.operations

import android.content.Context
import android.util.Base64
import com.nextcloud.client.account.User
import com.owncloud.android.datamodel.ArbitraryDataProvider
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.operations.OperationCancelledException
import com.owncloud.android.lib.common.operations.RemoteOperationResult.ResultCode
import com.owncloud.android.utils.EncryptionUtils
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator

class DownloadFileDecryptionTest {

    private val arbitraryDataProvider = mockk<ArbitraryDataProvider>(relaxed = true)
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("decryption-test").toFile()
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
    }

    @After
    fun tearDown() {
        unmockkAll()
        tempDir.deleteRecursively()
    }

    @Test
    fun `decryption writes the verified plaintext into its own temp file`() {
        val scenario = encryptedScenario()

        val decrypted = decryptionFor(scenario).decryptToTempFile(
            scenario.key,
            scenario.iv,
            scenario.authenticationTag,
            arbitraryDataProvider,
            scenario.ciphertext
        )

        assertTrue(decrypted.readBytes().contentEquals(PLAINTEXT))
        assertEquals(1, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
    }

    @Test
    fun `decryption failure after partial write keeps the destination bytes and removes its temp file`() {
        val scenario = encryptedScenario(corruptCiphertext = true)
        val destinationBytes = "OLD".toByteArray()
        val destination = File(tempDir, "destination.bin").apply { writeBytes(destinationBytes) }
        val decryption = decryptionFor(scenario, destination)

        assertThrows(Exception::class.java) {
            decryption.decryptToTempFile(
                scenario.key,
                scenario.iv,
                scenario.authenticationTag,
                arbitraryDataProvider,
                scenario.ciphertext
            )
        }

        assertTrue(destination.readBytes().contentEquals(destinationBytes))
        assertEquals(0, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
        assertNull(decryption.decryptedFile)
    }

    @Test
    fun `download replaces the destination only after the decryption succeeded`() {
        val scenario = encryptedScenario()
        val destination = File(tempDir, "destination.bin").apply { writeText("OLD") }
        val decryption = decryptionFor(scenario, destination)
        decryptIntoTemp(decryption, scenario)

        val error = decryption.replaceDestinationWithDecryptedFile { false }

        assertNull(error)
        assertTrue(destination.readBytes().contentEquals(PLAINTEXT))
        assertTrue(decryption.decryptedFile!!.readBytes().contentEquals(PLAINTEXT))
        decryption.cleanup()
        assertEquals(0, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
        assertNull(decryption.decryptedFile)
    }

    @Test
    fun `failed move keeps the existing destination bytes intact`() {
        val scenario = encryptedScenario()
        val destinationBytes = "PREVIOUS-DOWNLOAD".toByteArray()
        val destination = File(tempDir, "destination.bin").apply { writeBytes(destinationBytes) }
        val decryption = decryptionFor(scenario, destination)
        decryptIntoTemp(decryption, scenario)
        mockkStatic(Files::class)
        every {
            Files.move(any<Path>(), any<Path>(), any<StandardCopyOption>(), any<StandardCopyOption>())
        } throws IOException("atomic move refused")

        val error = decryption.replaceDestinationWithDecryptedFile { false }

        assertEquals(ResultCode.LOCAL_STORAGE_NOT_MOVED, error?.code)
        assertTrue(destination.readBytes().contentEquals(destinationBytes))
        assertEquals(1, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
        assertTrue(decryption.decryptedFile!!.readBytes().contentEquals(PLAINTEXT))
        decryption.cleanup()
        assertEquals(0, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
    }

    @Test
    fun `cancellation before the replacement leaves the destination untouched`() {
        val scenario = encryptedScenario()
        val destination = File(tempDir, "destination.bin").apply { writeText("OLD") }
        val decryption = decryptionFor(scenario, destination)
        decryptIntoTemp(decryption, scenario)

        val result = decryption.replaceDestinationWithDecryptedFile { true }

        assertTrue(result?.exception is OperationCancelledException)
        assertEquals("OLD", destination.readText())
        assertEquals(1, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
        decryption.cleanup()
        assertEquals(0, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
    }

    @Test
    fun `cancellation after staging removes the staged copy and keeps the destination`() {
        val scenario = encryptedScenario()
        val destination = File(tempDir, "destination.bin").apply { writeText("OLD") }
        val decryption = decryptionFor(scenario, destination)
        decryptIntoTemp(decryption, scenario)
        var checks = 0

        val result = decryption.replaceDestinationWithDecryptedFile {
            checks++
            checks > CHECKS_BEFORE_CANCEL
        }

        assertTrue(result?.exception is OperationCancelledException)
        assertEquals("OLD", destination.readText())
        assertEquals(1, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
        decryption.cleanup()
        assertEquals(0, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
    }

    @Test
    fun `failed replacement keeps the destination and leaves the decrypted file for cleanup`() {
        val scenario = encryptedScenario()
        val destination = File(tempDir, "destination.bin").apply { mkdirs() }
        File(destination, "child.bin").writeText("data")
        val decryption = decryptionFor(scenario, destination)
        decryptIntoTemp(decryption, scenario)

        val error = decryption.replaceDestinationWithDecryptedFile { false }

        assertEquals(ResultCode.LOCAL_STORAGE_NOT_MOVED, error?.code)
        assertTrue(destination.listFiles()!!.isNotEmpty())
        assertTrue(decryption.decryptedFile!!.readBytes().contentEquals(PLAINTEXT))
        decryption.cleanup()
        assertEquals(0, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
    }

    @Test
    fun `cleanup removes the decrypted temp file and leaves the destination untouched`() {
        val scenario = encryptedScenario()
        val destination = File(tempDir, "destination.bin").apply { writeText("OLD") }
        val decryption = decryptionFor(scenario, destination)
        decryptIntoTemp(decryption, scenario)

        decryption.cleanup()

        assertNull(decryption.decryptedFile)
        assertEquals("OLD", destination.readText())
        assertEquals(0, tempDir.listFiles()!!.count { it.name.startsWith(TEMP_PREFIX) })
        decryption.cleanup()
    }

    private fun decryptIntoTemp(decryption: DownloadFileDecryption, scenario: DecryptionScenario): File =
        decryption.decryptToTempFile(
            scenario.key,
            scenario.iv,
            scenario.authenticationTag,
            arbitraryDataProvider,
            scenario.ciphertext
        )

    private fun decryptionFor(scenario: DecryptionScenario, destination: File? = null): DownloadFileDecryption {
        val ocFile = OCFile("/e2e/sample.bin").apply { modificationTimestamp = MODIFICATION_TIMESTAMP }
        val savePath = destination?.path ?: File(tempDir, "unused-destination.bin").path

        return DownloadFileDecryption(mockk<User>(relaxed = true), ocFile, savePath)
    }

    private fun encryptedScenario(corruptCiphertext: Boolean = false): DecryptionScenario {
        val key = KeyGenerator.getInstance(KEY_ALGORITHM).apply { init(KEY_BITS) }.generateKey().encoded
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val plaintextFile = File(tempDir, "plaintext.bin").apply { writeBytes(PLAINTEXT) }
        val ciphertext = File(tempDir, "ciphertext.bin")

        EncryptionUtils.encryptFileWithGivenCipher(
            plaintextFile,
            ciphertext,
            EncryptionUtils.getCipher(Cipher.ENCRYPT_MODE, key, iv)
        )
        if (corruptCiphertext) corrupt(ciphertext)

        return DecryptionScenario(key, iv, authenticationTagOf(ciphertext), ciphertext)
    }

    private fun authenticationTagOf(ciphertext: File): String = java.util.Base64.getEncoder()
        .encodeToString(ciphertext.readBytes().takeLast(GCM_TAG_LENGTH).toByteArray())

    private fun corrupt(file: File) {
        val bytes = file.readBytes()
        bytes[0] = (bytes[0] + 1).toByte()
        file.writeBytes(bytes)
    }

    private class DecryptionScenario(
        val key: ByteArray,
        val iv: ByteArray,
        val authenticationTag: String,
        val ciphertext: File
    )

    private companion object {
        val PLAINTEXT = "verified plaintext for the export".toByteArray()
        const val KEY_ALGORITHM = "AES"
        const val KEY_BITS = 256
        const val IV_BYTES = 12
        const val GCM_TAG_LENGTH = 16
        const val MODIFICATION_TIMESTAMP = 1_700_000_000_000L
        const val TEMP_PREFIX = "decrypted"
        const val CHECKS_BEFORE_CANCEL = 3
    }
}
