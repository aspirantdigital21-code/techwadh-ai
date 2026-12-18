package com.techwadh.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.*
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Entity(indices = [Index("updated"), Index("project")])
data class ThreadRow(
    @PrimaryKey val id: String,
    val title: String,
    val pinned: Boolean,
    val updated: Long,
    val project: String = "",
    val renamed: Boolean = false,
)

@Entity(primaryKeys = ["chat", "position"], indices = [Index("time")])
data class Turn(
    val chat: String,
    val position: Int,
    val role: String,
    val body: String,
    val time: Long,
    val state: String,
    val model: String,
    val usage: Int,
    val metadata: String,
)

@Entity(primaryKeys = ["chat", "position", "number"])
data class Reference(val chat: String, val position: Int, val number: Int, val data: String)

@Entity data class Draft(@PrimaryKey val chat: String, val text: String)

@Entity
data class Project(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val instructions: String,
)

@Entity(indices = [Index("scope")])
data class Note(
    @PrimaryKey val id: String,
    val scope: String,
    val kind: String,
    val content: String,
)

@Entity
data class Pending(
    @PrimaryKey val chat: String,
    val request: String,
    val text: String,
    val sources: String,
    val model: String,
)

@Entity data class Meta(@PrimaryKey val name: String, val value: String)

@Fts4 @Entity data class Lookup(val owner: String, val body: String)

@Dao
interface Archive {
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(row: ThreadRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(row: Draft)

    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(row: Meta)

    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(row: Pending)

    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(row: Project)

    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(row: Note)

    @Insert fun insert(row: Turn)

    @Insert fun insert(row: Reference)

    @Insert fun index(row: Lookup)

    @Query("SELECT * FROM ThreadRow ORDER BY updated DESC LIMIT :count OFFSET :skip")
    fun page(skip: Int, count: Int): List<ThreadRow>

    @Query("SELECT * FROM Turn WHERE chat=:id ORDER BY position LIMIT :count OFFSET :skip")
    fun turns(id: String, skip: Int, count: Int): List<Turn>

    @Query("SELECT * FROM Reference WHERE chat=:id AND position=:pos ORDER BY number")
    fun refs(id: String, pos: Int): List<Reference>

    @Query("SELECT * FROM Draft") fun drafts(): List<Draft>

    @Query("SELECT * FROM Project") fun projects(): List<Project>

    @Query("SELECT * FROM Note") fun notes(): List<Note>

    @Query("SELECT * FROM Pending") fun pending(): List<Pending>

    @Query("SELECT value FROM Meta WHERE name=:key") fun meta(key: String): String?

    @Query("SELECT DISTINCT owner FROM Lookup WHERE body MATCH :query")
    fun find(query: String): List<String>

    @Query(
        "SELECT Lookup.body FROM Lookup INNER JOIN ThreadRow ON ThreadRow.id=Lookup.owner WHERE Lookup.body MATCH :terms AND ThreadRow.project=:scope AND ThreadRow.id!=:exclude ORDER BY ThreadRow.updated DESC LIMIT 3"
    )
    fun excerpts(terms: String, scope: String, exclude: String): List<String>

    @Query("SELECT count(*) FROM ThreadRow") fun size(): Int

    @Query("SELECT count(*) FROM Turn WHERE chat=:id") fun count(id: String): Int

    @Query("DELETE FROM Lookup WHERE owner=:owner") fun unindex(owner: String)

    @Query("DELETE FROM Turn WHERE chat=:id AND position>=:pos") fun trim(id: String, pos: Int)

    @Query("DELETE FROM Reference WHERE chat=:id AND position>=:pos")
    fun trimRefs(id: String, pos: Int)

    @Query("DELETE FROM ThreadRow WHERE id=:id") fun remove(id: String)

    @Query("DELETE FROM Pending WHERE chat=:id") fun finish(id: String)

    @Query("DELETE FROM Draft WHERE chat=:id") fun clearDraft(id: String)

    @Query("DELETE FROM Project WHERE id=:id") fun deleteProject(id: String)

    @Query("DELETE FROM Note WHERE id=:id") fun deleteNote(id: String)

    @Query("DELETE FROM Note WHERE scope=:id") fun clearScope(id: String)
}

@Database(
    entities =
        [
            ThreadRow::class,
            Turn::class,
            Reference::class,
            Draft::class,
            Meta::class,
            Lookup::class,
            Project::class,
            Note::class,
            Pending::class,
        ],
    version = 1,
    exportSchema = true,
)
abstract class Vault : RoomDatabase() {
    abstract fun archive(): Archive

    companion object {
        const val FILE = "techwadh.db"

        fun open(context: Context): Vault {
            System.loadLibrary("sqlcipher")
            val factory: SupportSQLiteOpenHelper.Factory =
                SupportOpenHelperFactory(databaseKey(context))
            return Room.databaseBuilder(context, Vault::class.java, FILE)
                .openHelperFactory(factory)
                .setJournalMode(JournalMode.TRUNCATE)
                .build()
        }

        private fun databaseKey(context: Context): ByteArray {
            val preferences = context.getSharedPreferences("local", Context.MODE_PRIVATE)
            val alias = "techwadh_database_wrapping_v1"
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val wrapped = preferences.getString("wrapped_database", null)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            if (wrapped != null) {
                val sealed = Base64.decode(wrapped, Base64.NO_WRAP)
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    store.getKey(alias, null) as SecretKey,
                    GCMParameterSpec(128, sealed, 0, 12),
                )
                return cipher.doFinal(sealed, 12, sealed.size - 12)
            }
            check(!context.getDatabasePath(FILE).exists())
            val key =
                KeyGenerator.getInstance("AES", "AndroidKeyStore")
                    .apply {
                        init(
                            KeyGenParameterSpec.Builder(
                                    alias,
                                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                                )
                                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                                .build()
                        )
                    }
                    .generateKey()
            val pass = ByteArray(32).also { SecureRandom().nextBytes(it) }
            cipher.init(Cipher.ENCRYPT_MODE, key)
            check(cipher.iv.size == 12)
            val encoded = Base64.encodeToString(cipher.iv + cipher.doFinal(pass), Base64.NO_WRAP)
            check(preferences.edit().putString("wrapped_database", encoded).commit())
            return pass
        }
    }
}
