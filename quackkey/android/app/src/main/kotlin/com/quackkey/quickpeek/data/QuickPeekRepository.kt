package com.quackkey.quickpeek.data

import android.net.Uri
import androidx.room.withTransaction
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class QuickPeekRepository(
    private val database: QuickPeekDatabase,
    private val imageStore: PrivateImageStore,
) {
    private val dao = database.quickPeekDao()

    fun observeLists(): Flow<List<QuickPeekListWithImages>> = dao.observeLists()

    suspend fun createList(name: String): Long {
        val cleanedName = name.trim()
        require(cleanedName.isNotEmpty()) { "A list needs a name." }
        return database.withTransaction {
            dao.insertList(
                QuickPeekListEntity(
                    name = cleanedName,
                    sortOrder = dao.lastListOrder() + 1,
                ),
            )
        }
    }

    suspend fun renameList(listId: Long, name: String) {
        val cleanedName = name.trim()
        require(cleanedName.isNotEmpty()) { "A list needs a name." }
        dao.renameList(listId, cleanedName)
    }

    suspend fun reorderLists(listIds: List<Long>) {
        database.withTransaction {
            listIds.forEachIndexed { position, id ->
                dao.updateListOrder(id, position)
            }
        }
    }

    suspend fun deleteList(listId: Long) {
        val list = dao.getList(listId) ?: return
        database.withTransaction { dao.deleteList(listId) }
        imageStore.delete(list.images)
    }

    suspend fun addImages(listId: Long, uris: List<Uri>) = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext
        val stored = mutableListOf<QuickPeekImageEntity>()
        var savedToDatabase = false

        try {
            var nextOrder = dao.lastImageOrder(listId) + 1
            uris.forEach { uri ->
                val privateImage = imageStore.copyFrom(uri)
                stored += QuickPeekImageEntity(
                    listId = listId,
                    filePath = privateImage.filePath,
                    thumbnailPath = privateImage.thumbnailPath,
                    sortOrder = nextOrder++,
                )
            }
            database.withTransaction { dao.insertImages(stored) }
            savedToDatabase = true
        } finally {
            if (!savedToDatabase) {
                imageStore.delete(stored)
            }
        }
    }

    suspend fun removeImageForUndo(imageId: Long): QuickPeekImageEntity? =
        database.withTransaction {
            val image = dao.getImage(imageId)
            if (image != null) dao.deleteImage(imageId)
            image
        }

    suspend fun permanentlyDeleteImage(image: QuickPeekImageEntity) {
        imageStore.delete(image)
    }

    suspend fun restoreImage(image: QuickPeekImageEntity) {
        dao.restoreImage(image)
    }

    suspend fun reorderImages(images: List<QuickPeekImageEntity>) {
        database.withTransaction {
            images.forEachIndexed { position, image ->
                dao.updateImageOrder(image.id, position)
            }
        }
    }
}
