/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.client.utils

import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.resources.trashbin.model.TrashbinFile
import com.owncloud.android.utils.FileSortOrder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@Suppress("MagicNumber", "TooManyFunctions")
class FileSortOrderTests {

    private lateinit var tempDir: File

    @Before
    fun setup() {
        tempDir = File(System.getProperty("java.io.tmpdir"), "test_sort_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun cleanup() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `stored ids stay unchanged`() {
        val ids = FileSortOrder.entries.map { it.id }

        assertEquals(
            listOf(
                "sort_a_to_z",
                "sort_z_to_a",
                "sort_old_to_new",
                "sort_new_to_old",
                "sort_small_to_big",
                "sort_big_to_small"
            ),
            ids
        )
    }

    @Test
    fun `fromId returns the matching sort order`() {
        FileSortOrder.entries.forEach {
            assertEquals(it, FileSortOrder.fromId(it.id, FileSortOrder.SORT_A_TO_Z))
        }
    }

    @Test
    fun `fromId falls back for unknown, empty or missing ids`() {
        listOf("unknown_sort", "", null).forEach {
            assertEquals(FileSortOrder.SORT_NEW_TO_OLD, FileSortOrder.fromId(it, FileSortOrder.SORT_NEW_TO_OLD))
        }
    }

    @Test
    fun `smallest first mixes folders and files when folders first is disabled`() {
        val files = listOf(cloudFile("big", size = 630), cloudFile("tiny", size = 3), cloudFolder("folder", size = 137))

        val sorted = FileSortOrder.SORT_SMALL_TO_BIG.sortCloudFiles(files, false, false)

        assertEquals(listOf("tiny", "folder", "big"), sorted.map { it.fileName })
    }

    @Test
    fun `smallest first lists folders first when folders first is enabled`() {
        val files = listOf(cloudFile("tiny", size = 3), cloudFolder("big folder", size = 630))

        val sorted = FileSortOrder.SORT_SMALL_TO_BIG.sortCloudFiles(files, true, false)

        assertEquals(listOf("big folder", "tiny"), sorted.map { it.fileName })
    }

    @Test
    fun `favorites come before folders and folders before files`() {
        val files = listOf(cloudFile("a"), cloudFolder("b"), cloudFile("c", favorite = true))

        val sorted = FileSortOrder.SORT_A_TO_Z.sortCloudFiles(files, true, true)

        assertEquals(listOf("c", "b", "a"), sorted.map { it.fileName })
    }

    @Test
    fun `z to a reverses the natural name order`() {
        val files = listOf(cloudFile("file9"), cloudFile("file10"), cloudFile("file2"))

        val sorted = FileSortOrder.SORT_Z_TO_A.sortCloudFiles(files, false, false)

        assertEquals(listOf("file10", "file9", "file2"), sorted.map { it.fileName })
    }

    @Test
    fun `newest first sorts cloud files by modification date`() {
        val files =
            listOf(cloudFile("old", modified = 1), cloudFile("new", modified = 3), cloudFile("mid", modified = 2))

        val sorted = FileSortOrder.SORT_NEW_TO_OLD.sortCloudFiles(files, false, false)

        assertEquals(listOf("new", "mid", "old"), sorted.map { it.fileName })
    }

    @Test
    fun `equal sizes are ordered by name`() {
        val files = listOf(cloudFile("c", size = 5), cloudFile("a", size = 5), cloudFile("b", size = 5))

        val sorted = FileSortOrder.SORT_BIG_TO_SMALL.sortCloudFiles(files, false, false)

        assertEquals(listOf("a", "b", "c"), sorted.map { it.fileName })
    }

    @Test
    fun `sorting returns a new list and keeps the input untouched`() {
        val files = listOf(cloudFile("b"), cloudFile("a"))

        val sorted = FileSortOrder.SORT_A_TO_Z.sortCloudFiles(files, false, false)

        assertEquals(listOf("b", "a"), files.map { it.fileName })
        assertEquals(listOf("a", "b"), sorted.map { it.fileName })
    }

    @Test
    fun `newest first lists deleted folders before deleted files`() {
        val files = listOf(trashbinFile("new file", 3), trashbinFolder("old folder", 1), trashbinFile("old file", 2))

        val sorted = FileSortOrder.SORT_NEW_TO_OLD.sortTrashbinFiles(files)

        assertEquals(listOf("old folder", "new file", "old file"), sorted.map { it.fileName })
    }

    @Test
    fun `oldest first lists local folders before local files`() {
        val oldFile = localFile("old.txt", modified = 1_000_000_000_000L)
        val newFolder = localFolder("new", modified = 1_000_000_100_000L)

        val sorted = FileSortOrder.SORT_OLD_TO_NEW.sortLocalFiles(listOf(oldFile, newFolder))

        assertEquals(listOf("new", "old.txt"), sorted.map { it.name })
    }

    @Test
    fun `a to z sorts local folders with numbers naturally`() {
        val folders = listOf(localFolder("folder10"), localFolder("folder9"), localFolder("folder2"))

        val sorted = FileSortOrder.SORT_A_TO_Z.sortLocalFiles(folders)

        assertEquals(listOf("folder2", "folder9", "folder10"), sorted.map { it.name })
    }

    @Test
    fun `smallest first sorts local files by size`() {
        val files =
            listOf(
                localFile("large.txt", "x".repeat(1000)),
                localFile("small.txt", "x"),
                localFile("medium.txt", "x".repeat(100))
            )

        val sorted = FileSortOrder.SORT_SMALL_TO_BIG.sortLocalFiles(files)

        assertEquals(listOf("small.txt", "medium.txt", "large.txt"), sorted.map { it.name })
    }

    @Test
    fun `biggest first sorts local files by size`() {
        val files =
            listOf(
                localFile("small.txt", "a"),
                localFile("large.txt", "a".repeat(500)),
                localFile("medium.txt", "a".repeat(50))
            )

        val sorted = FileSortOrder.SORT_BIG_TO_SMALL.sortLocalFiles(files)

        assertEquals(listOf("large.txt", "medium.txt", "small.txt"), sorted.map { it.name })
    }

    @Test
    fun `size sort lists local folders before local files`() {
        val files =
            listOf(
                localFile("file1.txt", "content"),
                localFolder("folderA"),
                localFile("file2.txt", "data"),
                localFolder("folderB")
            )

        val sorted = FileSortOrder.SORT_SMALL_TO_BIG.sortLocalFiles(files)

        assertEquals(listOf(true, true, false, false), sorted.map { it.isDirectory })
    }

    @Test
    fun `size sort compares local folders by the size of their content`() {
        val smallFolder = localFolder("smallFolder").also { File(it, "file.txt").writeText("x") }
        val largeFolder = localFolder("largeFolder").also {
            File(it, "file1.txt").writeText("x".repeat(100))
            File(it, "file2.txt").writeText("x".repeat(100))
        }

        val sorted = FileSortOrder.SORT_SMALL_TO_BIG.sortLocalFiles(listOf(largeFolder, smallFolder))

        assertEquals(listOf("smallFolder", "largeFolder"), sorted.map { it.name })
    }

    @Test
    fun `equal local file sizes are ordered by name`() {
        val files =
            listOf(localFile("file3.txt", "same"), localFile("file1.txt", "same"), localFile("file2.txt", "same"))

        val sorted = FileSortOrder.SORT_SMALL_TO_BIG.sortLocalFiles(files)

        assertEquals(listOf("file1.txt", "file2.txt", "file3.txt"), sorted.map { it.name })
    }

    @Test
    fun `sorting no local files returns an empty list`() {
        assertTrue(FileSortOrder.SORT_SMALL_TO_BIG.sortLocalFiles(emptyList()).isEmpty())
    }

    @Test
    fun `comparator sorts any type by the given keys`() {
        val items = listOf("b" to 1L, "a" to 2L, "c" to 3L)
        val byName = compareBy<Pair<String, Long>> { it.first }

        val sorted = items.sortedWith(FileSortOrder.SORT_BIG_TO_SMALL.comparator(byName, { it.second }, { 0L }))

        assertEquals(listOf("c", "a", "b"), sorted.map { it.first })
    }

    private fun cloudFile(name: String, size: Long = 0, modified: Long = 0, favorite: Boolean = false) =
        OCFile("/$name").apply {
            fileLength = size
            modificationTimestamp = modified
            isFavorite = favorite
        }

    private fun cloudFolder(name: String, size: Long = 0) = cloudFile(name, size).setFolder()

    private fun trashbinFile(name: String, deleted: Long, mimeType: String = "text/plain") =
        TrashbinFile(name, mimeType, "/trashbin/$name", name, 0, 0).apply { deletionTimestamp = deleted }

    private fun trashbinFolder(name: String, deleted: Long) = trashbinFile(name, deleted, TrashbinFile.DIRECTORY)

    private fun localFile(name: String, content: String = "", modified: Long? = null) = File(tempDir, name).apply {
        writeText(content)
        modified?.let { setLastModified(it) }
    }

    private fun localFolder(name: String, modified: Long? = null) = File(tempDir, name).apply {
        mkdirs()
        modified?.let { setLastModified(it) }
    }
}
