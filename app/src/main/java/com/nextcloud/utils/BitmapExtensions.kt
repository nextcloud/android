/*
 * Nextcloud - Android Client
 *
 * SPDX-FileCopyrightText: 2025 Alper Ozturk <alper.ozturk@nextcloud.com>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.nextcloud.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import com.nextcloud.utils.extensions.isPNG
import com.nextcloud.utils.extensions.toFile
import com.owncloud.android.datamodel.OCFile
import com.owncloud.android.lib.common.utils.Log_OC
import com.owncloud.android.utils.BitmapUtils
import com.owncloud.android.utils.BitmapUtils.calculateSampleFactor
import com.nextcloud.utils.AppConstants.BYTES_PER_KB

private const val TAG = "BitmapExtension"

fun Bitmap.allocationKilobyte(): Int = allocationByteCount.div(BYTES_PER_KB)

/**
 * Scales down the Bitmap step by step until its size allocation is within the specified size.
 *
 * Each step scales the previous result down by a factor of `1.5` in both width and height. Intermediate
 * bitmaps are recycled as soon as the next step exists; the receiver is never recycled.
 *
 * @receiver Bitmap The original Bitmap to be resized.
 * @param targetKB The target size in kilobytes (KB) that the Bitmap should be reduced to.
 * @return A scaled-down Bitmap that meets the size allocation requirement.
 */
@Suppress("MagicNumber")
fun Bitmap.scaleUntil(targetKB: Int): Bitmap {
    // 1.5 is used to gradually scale down while minimizing distortion
    val scaleRatio = 1.5
    var result = this

    while (result.allocationKilobyte() > targetKB) {
        val scaled = result.scale(result.width.div(scaleRatio).toInt(), result.height.div(scaleRatio).toInt())
        if (result !== this && result !== scaled) {
            result.recycle()
        }
        result = scaled
    }

    return result
}

fun Bitmap.centerCropIfPng(file: OCFile, width: Int, height: Int): Bitmap =
    if (file.isPNG()) BitmapUtils.centerCropOnPngBackground(this, width, height) else this

/**
 * Rotates and/or flips a [Bitmap] according to an EXIF orientation constant.
 *
 * Needed because loading bitmaps directly may ignore EXIF metadata with some devices,
 * resulting in incorrectly displayed images.
 *
 * This function uses a [Matrix] transformation to adjust the image so that it
 * appears upright when displayed. It supports all standard EXIF orientations,
 * including mirrored and rotated cases.
 *
 * The original bitmap will be recycled if a new one is successfully created.
 * If the device runs out of memory during the transformation, the original bitmap
 * is returned unchanged.
 *
 * @receiver The [Bitmap] to rotate or flip. Can be `null`.
 * @param orientation One of the [ExifInterface] orientation constants, such as
 * [ExifInterface.ORIENTATION_ROTATE_90] or [ExifInterface.ORIENTATION_FLIP_HORIZONTAL].
 * @return The correctly oriented [Bitmap], or `null` if the receiver was `null`.
 *
 * @see ExifInterface
 * @see Matrix
 */
@Suppress("MagicNumber")
fun Bitmap?.rotateBitmapViaExif(orientation: Int): Bitmap? {
    if (this == null) {
        return null
    }

    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_NORMAL -> return this

        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)

        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)

        ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
            matrix.setRotate(180f)
            matrix.postScale(-1f, 1f)
        }

        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }

        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)

        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }

        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)

        else -> return this
    }

    return try {
        val rotated = Bitmap.createBitmap(
            this,
            0,
            0,
            this.width,
            this.height,
            matrix,
            true
        )

        // release original if a new one was created
        if (rotated != this) {
            this.recycle()
        }

        rotated
    } catch (_: OutOfMemoryError) {
        Log_OC.e("BitmapExtension", "rotating bitmap, out of memory exception")
        this
    }
}

/**
 * Decodes a bitmap from a file path while minimizing memory usage.
 *
 * This function first checks if the file exists (via [toFile]), then performs following steps:
 *
 * 1. Reads image dimensions using [BitmapFactory.Options.inJustDecodeBounds] without allocating memory.
 * 2. Calculates a sampling factor with [calculateSampleFactor] to scale down large images efficiently.
 * 3. Decodes the actual bitmap using the computed sample size.
 *
 * @param srcPath Absolute path to the image file.
 * @param reqWidth Desired width in pixels of the output bitmap.
 * @param reqHeight Desired height in pixels of the output bitmap.
 * @return The decoded [Bitmap], or `null` if the file does not exist or decoding fails.
 */
fun decodeSampledBitmapFromFile(srcPath: String?, reqWidth: Int, reqHeight: Int): Bitmap? {
    // check existence of file
    srcPath?.toFile() ?: return null

    // Read image dimensions without allocating memory just to get pixels
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(srcPath, options)

    // Calculate sampling factor
    options.inSampleSize = calculateSampleFactor(options, reqWidth, reqHeight)
    options.inJustDecodeBounds = false

    // Decode actual bitmap
    return try {
        BitmapFactory.decodeFile(srcPath, options)
    } catch (e: Exception) {
        Log_OC.e(TAG, "exception during decoding path: $e")
        null
    }
}
