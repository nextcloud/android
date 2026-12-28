/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2026 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.database.dao

import android.content.Context
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.nextcloud.client.database.NextcloudDatabase
import com.nextcloud.client.database.typeConverter.OfflineOperationTypeConverter
import com.nextcloud.utils.extensions.toFileEntity
import com.owncloud.android.datamodel.OCFile
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.concurrent.thread

class FileDaoConcurrentReadWriteTests {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var database: NextcloudDatabase

    @Before
    fun setup() {
        context.deleteDatabase(DATABASE_NAME)
        database = Room.databaseBuilder(context, NextcloudDatabase::class.java, DATABASE_NAME)
            .addTypeConverter(OfflineOperationTypeConverter())
            .build()

        insertFiles(0 until FILE_COUNT)
    }

    @After
    fun tearDown() {
        database.close()

        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun getFolderContentReturnsConsistentListWhileFilesAreDeleted() {
        val deletedFiles = REMAINING_FILE_COUNT until FILE_COUNT
        val writer = thread {
            repeat(DELETION_ROUNDS) {
                deleteFiles(deletedFiles)
                insertFiles(deletedFiles)
            }
        }

        val sizes = mutableSetOf<Int>()
        try {
            while (writer.isAlive) {
                sizes.add(database.fileDao().getFolderContent(PARENT_ID).size)
            }
        } finally {
            writer.join()
        }

        assertTrue("Unexpected sizes: $sizes", setOf(REMAINING_FILE_COUNT, FILE_COUNT).containsAll(sizes))
    }

    private fun insertFiles(indexes: IntRange) = database.runInTransaction {
        indexes.forEach { index ->
            val file = OCFile(pathOf(index)).toFileEntity(ACCOUNT_NAME)
            database.fileDao().upsert(file.copy(parent = PARENT_ID))
        }
    }

    private fun deleteFiles(indexes: IntRange) = database.runInTransaction {
        indexes.forEach { database.fileDao().deleteFileByRemotePath(ACCOUNT_NAME, pathOf(it)) }
    }

    private fun pathOf(index: Int): String = "/folder/${index.toString().padStart(FILE_NAME_LENGTH, '0')}.txt"

    companion object {
        private const val DATABASE_NAME = "file_dao_concurrent_read_write_tests"
        private const val ACCOUNT_NAME = "user@example.com"
        private const val PARENT_ID = 1L
        private const val FILE_COUNT = 2000
        private const val REMAINING_FILE_COUNT = 1500
        private const val DELETION_ROUNDS = 20
        private const val FILE_NAME_LENGTH = 64
    }
}
