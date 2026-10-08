package org.nina.app.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "records", primaryKeys = ["kind", "id"])
data class StoredRecord(val kind: String, val id: String, val payload: String)

@Fts4
@Entity(tableName = "library_fts")
data class LibraryFts(val bookId: String, val text: String)

@Entity(tableName = "authors")
data class AuthorRecord(@PrimaryKey val id: String, val displayName: String, val normalizedName: String)

@Entity(tableName = "book_authors", primaryKeys = ["bookId", "authorId"])
data class BookAuthorRecord(val bookId: String, val authorId: String, val order: Int = 0)

@Dao
interface NinaDao {
    @Query("SELECT * FROM records") fun observeRecords(): Flow<List<StoredRecord>>
    @Query("SELECT * FROM records") suspend fun records(): List<StoredRecord>
    @Query("SELECT * FROM records WHERE kind=:kind") suspend fun recordsForKind(kind: String): List<StoredRecord>
    @Query("SELECT * FROM records WHERE kind=:kind AND id=:id") suspend fun record(kind: String, id: String): StoredRecord?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(record: StoredRecord)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putAll(records: List<StoredRecord>)
    @Query("DELETE FROM records") suspend fun clear()
    @Query("DELETE FROM library_fts") suspend fun clearIndex()
    @Insert suspend fun index(record: LibraryFts)
    @Query("DELETE FROM library_fts WHERE bookId=:bookId") suspend fun clearBookIndex(bookId: String)
    @Query("SELECT bookId FROM library_fts WHERE library_fts MATCH :query") suspend fun search(query: String): List<String>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun author(record: AuthorRecord)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun bookAuthor(record: BookAuthorRecord)
    @Query("DELETE FROM book_authors WHERE bookId=:bookId") suspend fun clearBookAuthors(bookId: String)
    @Query("DELETE FROM book_authors") suspend fun clearAllBookAuthors()
    @Query("DELETE FROM authors") suspend fun clearAuthors()
}

@Database(entities = [StoredRecord::class, LibraryFts::class, AuthorRecord::class, BookAuthorRecord::class], version = 1, exportSchema = true)
abstract class NinaDatabase : RoomDatabase() { abstract fun dao(): NinaDao }
