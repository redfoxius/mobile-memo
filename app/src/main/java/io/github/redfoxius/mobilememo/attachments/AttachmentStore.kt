package io.github.redfoxius.mobilememo.attachments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import io.github.redfoxius.mobilememo.data.Attachment
import io.github.redfoxius.mobilememo.data.MemoDatabase
import io.github.redfoxius.mobilememo.data.Setting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class UnreadableImageException : Exception()

/**
 * Photos attached to notes and secrets.
 *
 * Every image is re-encoded as JPEG (at most [MAX_SIDE] px, which also drops EXIF
 * data such as GPS location) and stored as its own AES-256-GCM encrypted file in the
 * app's private no-backup folder. The key is random and kept in the settings table,
 * that is inside the encrypted database, so it is only available while unlocked.
 * Nothing goes to the gallery or a shared folder.
 */
class AttachmentStore(private val context: Context, private val db: MemoDatabase) {

    private val dao = db.attachmentDao()
    private val dir = File(context.noBackupFilesDir, "attachments").apply { mkdirs() }
    private val keyMutex = Mutex()
    @Volatile private var cachedKey: ByteArray? = null

    /** Decoded thumbnails, so scrolling an editor doesn't decrypt the same photo again. */
    private val thumbnails = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun observeFor(ownerUid: String): Flow<List<Attachment>> = dao.observeFor(ownerUid)

    fun observeCounts(): Flow<Map<String, Int>> = dao.observeCounts().map { list -> list.associate { it.ownerUid to it.count } }

    /** Reads an image from [source] (camera, gallery or another app), compresses, encrypts and stores it. */
    suspend fun add(ownerUid: String, source: Uri, name: String = "photo.jpg"): Attachment = withContext(Dispatchers.IO) {
        val original = context.contentResolver.openInputStream(source)?.use { it.readBytes() }
            ?: throw UnreadableImageException()
        addBytes(ownerUid, original, name)
    }

    /** Same as [add] for bytes already in memory (backup import). */
    suspend fun addBytes(ownerUid: String, bytes: ByteArray, name: String): Attachment = withContext(Dispatchers.Default) {
        val bitmap = decodeUpright(bytes, MAX_SIDE) ?: throw UnreadableImageException()
        val jpeg = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
        val attachment = Attachment(
            ownerUid = ownerUid,
            name = name.substringBeforeLast('.').ifBlank { "photo" } + ".jpg",
            mime = "image/jpeg",
            size = jpeg.size.toLong(),
            width = bitmap.width,
            height = bitmap.height,
            createdAt = System.currentTimeMillis(),
        )
        bitmap.recycle()
        withContext(Dispatchers.IO) {
            file(attachment).writeBytes(encrypt(jpeg, key()))
            dao.insert(attachment)
        }
        attachment
    }

    /** Stores a JPEG as it is (from a backup), so restoring doesn't re-compress it. */
    suspend fun addJpeg(ownerUid: String, jpeg: ByteArray, name: String): Attachment = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw UnreadableImageException()
        val attachment = Attachment(
            ownerUid = ownerUid, name = name, mime = "image/jpeg", size = jpeg.size.toLong(),
            width = bounds.outWidth, height = bounds.outHeight, createdAt = System.currentTimeMillis(),
        )
        file(attachment).writeBytes(encrypt(jpeg, key()))
        dao.insert(attachment)
        attachment
    }

    /** The decrypted JPEG, e.g. for backups. */
    suspend fun readBytes(attachment: Attachment): ByteArray = withContext(Dispatchers.IO) {
        decrypt(file(attachment).readBytes(), key())
    }

    /** Decodes the image, scaled down so its longest side is at most [maxSide]. */
    suspend fun loadBitmap(attachment: Attachment, maxSide: Int): Bitmap? {
        val cacheKey = "${attachment.uid}@$maxSide"
        if (maxSide <= THUMBNAIL_MAX) thumbnails.get(cacheKey)?.let { return it }
        val bitmap = withContext(Dispatchers.Default) {
            runCatching { decodeUpright(readBytes(attachment), maxSide) }.getOrNull()
        }
        if (bitmap != null && maxSide <= THUMBNAIL_MAX) thumbnails.put(cacheKey, bitmap)
        return bitmap
    }

    suspend fun delete(attachment: Attachment) = withContext(Dispatchers.IO) {
        dao.delete(attachment)
        file(attachment).delete()
        thumbnails.snapshot().keys.filter { it.startsWith(attachment.uid) }.forEach(thumbnails::remove)
    }

    /**
     * Removes attachments of deleted notes and secrets, and files without a row.
     * Photos added in the last hour are left alone: their note may be a moment from
     * being saved (it is saved as soon as it gets its first photo).
     */
    suspend fun cleanup() = withContext(Dispatchers.IO) {
        dao.orphans(before = System.currentTimeMillis() - ORPHAN_GRACE_MS).forEach { delete(it) }
        val known = dao.getAll().mapTo(HashSet()) { "${it.uid}.bin" }
        dir.listFiles()?.filter { it.name !in known }?.forEach { it.delete() }
    }

    /** Called when the app locks: overwrites the key and drops decoded photos from memory. */
    fun clearMemory() {
        cachedKey?.fill(0)
        cachedKey = null
        thumbnails.evictAll()
    }

    private fun file(a: Attachment) = File(dir, "${a.uid}.bin")

    private suspend fun key(): ByteArray {
        cachedKey?.let { return it }
        return keyMutex.withLock {
            cachedKey ?: run {
                val settings = db.settingDao()
                val stored = settings.getAll().firstOrNull { it.key == KEY_SETTING }?.value
                val key = stored?.let { Base64.decode(it, Base64.NO_WRAP) }
                    ?: ByteArray(32).also { SecureRandom().nextBytes(it) }.also {
                        settings.put(Setting(KEY_SETTING, Base64.encodeToString(it, Base64.NO_WRAP)))
                    }
                cachedKey = key
                key
            }
        }
    }

    private companion object {
        const val KEY_SETTING = "attachments.key"
        const val MAX_SIDE = 2048
        const val THUMBNAIL_MAX = 512
        const val JPEG_QUALITY = 85
        const val ORPHAN_GRACE_MS = 60 * 60 * 1000L
        const val IV_BYTES = 12

        // File layout: [iv: 12 bytes][ciphertext + GCM tag]
        fun encrypt(plain: ByteArray, key: ByteArray): ByteArray {
            val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            }
            return iv + cipher.doFinal(plain)
        }

        fun decrypt(data: ByteArray, key: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, data, 0, IV_BYTES))
            }
            return cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
        }

        /** Decodes with subsampling (so a 50 MP photo doesn't run out of memory) and applies EXIF rotation. */
        fun decodeUpright(bytes: ByteArray, maxSide: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null

            val rotation = runCatching {
                ExifInterface(ByteArrayInputStream(bytes)).rotationDegrees
            }.getOrDefault(0)
            val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
            if (rotation == 0 && scale == 1f) return decoded
            val matrix = Matrix().apply {
                postScale(scale, scale)
                postRotate(rotation.toFloat())
            }
            return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                if (it !== decoded) decoded.recycle()
            }
        }
    }
}
