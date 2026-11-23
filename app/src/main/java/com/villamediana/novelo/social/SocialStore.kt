package com.villamediana.novelo.social

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A friend (1.84): their name, their public key, and the invite's secret (sealed by the phone's keystore). */
@Entity(tableName = "friends")
data class Friend(
    /** The friendship's id on the server (the same for both). */
    @PrimaryKey val id: String,
    val name: String,
    /** Their public key (ECDH P-256, raw, base64url). */
    val pub: String,
    /** The invite's secret, sealed ([Sealer]): with it and the keys, the key the two share. */
    val secret: String,
    /** The invite's code (the salt of the key they share). */
    val invite: String,
    /** This phone made the invite. */
    val inviter: Boolean,
    val since: Long,
    /** Their color (a hue, 0..360) — they choose it, it goes in their card. */
    val hue: Int = 0,
    /** The card they have now (to tell when it changes). */
    val card: String = "",
)

/** An invite this phone made and that wasn't accepted yet: its secret (sealed), to open the other's card. */
@Entity(tableName = "friend_invites")
data class FriendInvite(
    @PrimaryKey val code: String,
    val secret: String,
    val created: Long,
)

/**
 * Something shared ([entryId] here, [doc] on the server): its key (sealed), how far its changes came
 * ([seq]), the whole of it as this phone has it ([state], changes as JSON), the changes made here not
 * sent yet ([outbox]) and what was last written into the entry ([base]: the shared fields and their ids,
 * so a change made to the entry by anything else becomes changes too).
 */
@Entity(tableName = "shared", indices = [Index(value = ["entryId"], unique = true)])
data class Shared(
    @PrimaryKey val doc: String,
    val entryId: Long,
    /** Shared by this phone (it can add friends or end it); else it came from [via]. */
    val owner: Boolean,
    val via: String? = null,
    val key: String,
    val site: String,
    val seq: Long = 0,
    val state: String = "[]",
    val outbox: String = "[]",
    val base: String = "",
    /** The owner: the friendships it is shared with (JSON list). */
    val friends: String = "[]",
    /** How many are in it (with this phone). */
    val count: Int = 2,
    /** This phone's name in the doc (the server's tag), to know its own presence. */
    val me: String = "",
)

@Dao
interface SocialDao {
    @Query("SELECT * FROM friends ORDER BY since")
    fun observeFriends(): Flow<List<Friend>>

    @Query("SELECT * FROM friends ORDER BY since")
    suspend fun friends(): List<Friend>

    @Query("SELECT * FROM friends WHERE id = :id")
    suspend fun friend(id: String): Friend?

    @Upsert
    suspend fun putFriend(f: Friend)

    @Query("DELETE FROM friends WHERE id = :id")
    suspend fun dropFriend(id: String)

    @Query("SELECT * FROM friend_invites ORDER BY created")
    suspend fun invites(): List<FriendInvite>

    @Query("SELECT * FROM friend_invites ORDER BY created")
    fun observeInvites(): Flow<List<FriendInvite>>

    @Query("SELECT * FROM friend_invites WHERE code = :code")
    suspend fun invite(code: String): FriendInvite?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putInvite(i: FriendInvite)

    @Query("DELETE FROM friend_invites WHERE code = :code")
    suspend fun dropInvite(code: String)

    @Query("SELECT * FROM shared")
    suspend fun shared(): List<Shared>

    @Query("SELECT * FROM shared")
    fun observeShared(): Flow<List<Shared>>

    @Query("SELECT * FROM shared WHERE doc = :doc")
    suspend fun sharedDoc(doc: String): Shared?

    @Query("SELECT * FROM shared WHERE entryId = :entryId")
    suspend fun sharedOf(entryId: Long): Shared?

    @Query("SELECT * FROM shared WHERE entryId = :entryId")
    fun observeSharedOf(entryId: Long): Flow<Shared?>

    /** Entries that came from friends (shared with her by someone else): never her own diary of the day. */
    @Query("SELECT entryId FROM shared WHERE owner = 0")
    suspend fun fromFriends(): List<Long>

    @Upsert
    suspend fun putShared(s: Shared)

    @Query("DELETE FROM shared WHERE doc = :doc")
    suspend fun dropShared(doc: String)
}

/**
 * Secrets of the friends kept sealed by the phone's keystore (its own key, never out of it). Where there
 * is no keystore at all (the unit tests) they are kept as they are; on a phone one that fails, fails.
 */
object Sealer {
    private const val ALIAS = "novelo-friends"
    private val NO_KEYSTORE = Build.FINGERPRINT == "robolectric"

    fun seal(plain: ByteArray): String = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        "k1:" + Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(c.doFinal(plain), Base64.NO_WRAP)
    } catch (e: Exception) {
        if (!NO_KEYSTORE) throw e
        "p1:" + Base64.encodeToString(plain, Base64.NO_WRAP)
    }

    fun open(sealed: String): ByteArray {
        val parts = sealed.split(':')
        return when (parts.firstOrNull()) {
            "k1" -> Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[1], Base64.NO_WRAP)))
                doFinal(Base64.decode(parts[2], Base64.NO_WRAP))
            }
            "p1" -> Base64.decode(parts[1], Base64.NO_WRAP)
            else -> error("selado de outro jeito")
        }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
