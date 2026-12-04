package com.quackkey.quickpeek.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "quickpeek_lists",
    indices = [Index(value = ["sortOrder"])],
)
data class QuickPeekListEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "quickpeek_images",
    foreignKeys = [
        ForeignKey(
            entity = QuickPeekListEntity::class,
            parentColumns = ["id"],
            childColumns = ["listId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["listId", "sortOrder"])],
)
data class QuickPeekImageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val listId: Long,
    val filePath: String,
    val thumbnailPath: String,
    val sortOrder: Int,
)

data class QuickPeekListWithImages(
    @Embedded val list: QuickPeekListEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "listId",
    )
    val images: List<QuickPeekImageEntity>,
)

@Dao
abstract class QuickPeekDao {
    @Transaction
    @Query("SELECT * FROM quickpeek_lists ORDER BY sortOrder, id")
    abstract fun observeLists(): Flow<List<QuickPeekListWithImages>>

    @Transaction
    @Query("SELECT * FROM quickpeek_lists WHERE id = :listId")
    abstract suspend fun getList(listId: Long): QuickPeekListWithImages?

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM quickpeek_lists")
    abstract suspend fun lastListOrder(): Int

    @Insert
    abstract suspend fun insertList(list: QuickPeekListEntity): Long

    @Query("UPDATE quickpeek_lists SET name = :name WHERE id = :listId")
    abstract suspend fun renameList(listId: Long, name: String)

    @Query("UPDATE quickpeek_lists SET sortOrder = :sortOrder WHERE id = :listId")
    abstract suspend fun updateListOrder(listId: Long, sortOrder: Int)

    @Query("DELETE FROM quickpeek_lists WHERE id = :listId")
    abstract suspend fun deleteList(listId: Long)

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM quickpeek_images WHERE listId = :listId")
    abstract suspend fun lastImageOrder(listId: Long): Int

    @Insert
    abstract suspend fun insertImages(images: List<QuickPeekImageEntity>)

    @Query("DELETE FROM quickpeek_images WHERE id = :imageId")
    abstract suspend fun deleteImage(imageId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun restoreImage(image: QuickPeekImageEntity)

    @Query("UPDATE quickpeek_images SET sortOrder = :sortOrder WHERE id = :imageId")
    abstract suspend fun updateImageOrder(imageId: Long, sortOrder: Int)

    @Transaction
    @Query("SELECT * FROM quickpeek_images WHERE id = :imageId")
    abstract suspend fun getImage(imageId: Long): QuickPeekImageEntity?
}

@Database(
    entities = [QuickPeekListEntity::class, QuickPeekImageEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class QuickPeekDatabase : RoomDatabase() {
    abstract fun quickPeekDao(): QuickPeekDao

    companion object {
        @Volatile
        private var instance: QuickPeekDatabase? = null

        fun get(context: Context): QuickPeekDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    QuickPeekDatabase::class.java,
                    "quickpeek.db",
                ).build().also { instance = it }
            }
    }
}
