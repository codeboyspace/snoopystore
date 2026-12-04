package com.quackkey.quickpeek.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class StoredImage(
    val filePath: String,
    val thumbnailPath: String,
)

class PrivateImageStore(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val imagesDirectory = File(context.filesDir, "images")
    private val thumbnailsDirectory = File(context.filesDir, "thumbnails")

    suspend fun copyFrom(uri: Uri): StoredImage = withContext(Dispatchers.IO) {
        if (!imagesDirectory.exists() && !imagesDirectory.mkdirs()) {
            throw IOException("Could not create the private image directory.")
        }
        if (!thumbnailsDirectory.exists() && !thumbnailsDirectory.mkdirs()) {
            throw IOException("Could not create the thumbnail directory.")
        }

        val extension = when (resolver.getType(uri)) {
            "image/jpeg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/heic", "image/heif" -> ".heic"
            "image/gif" -> ".gif"
            "image/avif" -> ".avif"
            else -> ".img"
        }
        val id = UUID.randomUUID().toString()
        val original = File(imagesDirectory, "$id$extension")
        val thumbnail = File(thumbnailsDirectory, "$id.jpg")

        try {
            val input = resolver.openInputStream(uri)
                ?: throw IOException("The selected image could not be opened.")
            input.use { source ->
                FileOutputStream(original).use { destination ->
                    source.copyTo(destination)
                }
            }
            createThumbnail(original, thumbnail)
            StoredImage(original.absolutePath, thumbnail.absolutePath)
        } catch (exception: IOException) {
            original.delete()
            thumbnail.delete()
            throw exception
        } catch (exception: SecurityException) {
            original.delete()
            thumbnail.delete()
            throw exception
        }
    }

    suspend fun delete(image: QuickPeekImageEntity) = withContext(Dispatchers.IO) {
        deleteFile(File(image.filePath))
        deleteFile(File(image.thumbnailPath))
    }

    suspend fun delete(images: List<QuickPeekImageEntity>) = withContext(Dispatchers.IO) {
        images.forEach { image ->
            deleteFile(File(image.filePath))
            deleteFile(File(image.thumbnailPath))
        }
    }

    private fun createThumbnail(original: File, thumbnail: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(original.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("The selected file is not a supported image.")
        }

        var sampleSize = 1
        while (
            bounds.outWidth / sampleSize > THUMBNAIL_SIZE ||
            bounds.outHeight / sampleSize > THUMBNAIL_SIZE
        ) {
            sampleSize *= 2
        }

        val bitmap = BitmapFactory.decodeFile(
            original.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            },
        ) ?: throw IOException("The selected image could not be decoded.")

        try {
            FileOutputStream(thumbnail).use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, THUMBNAIL_QUALITY, output)) {
                    throw IOException("Could not create an image thumbnail.")
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun deleteFile(file: File) {
        if (file.exists() && !file.delete()) {
            throw IOException("Could not remove a private image file.")
        }
    }

    private companion object {
        const val THUMBNAIL_SIZE = 512
        const val THUMBNAIL_QUALITY = 82
    }
}
