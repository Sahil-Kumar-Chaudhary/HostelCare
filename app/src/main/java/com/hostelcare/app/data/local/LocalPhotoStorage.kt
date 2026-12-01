package com.hostelcare.app.data.local

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/**
 * Durable app-private media storage for HostelCare complaint and profile photos.
 *
 * Stores compressed/decoded image binaries strictly under `filesDir/hostelcare_media/`
 * (never `cacheDir` and never raw Base64 strings inside Room tables).
 */
class LocalPhotoStorage(private val filesRootDir: File) {

    constructor(context: Context) : this(context.filesDir)

    companion object {
        private const val TAG = "LocalPhotoStorage"
        private const val MEDIA_DIR_NAME = "hostelcare_media"
        private const val COMPLAINTS_DIR_NAME = "complaints"
        private const val PROFILES_DIR_NAME = "profiles"
        private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024 // 10 MB safety ceiling

        fun isDataUri(value: String?): Boolean {
            return value?.trim()?.startsWith("data:image", ignoreCase = true) == true
        }

        internal fun sanitizeId(raw: String): String {
            return raw.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "item" }
        }

        internal fun extensionForMimeType(mimeType: String?): String {
            val normalized = mimeType?.lowercase().orEmpty()
            return when {
                normalized.contains("png") -> "png"
                normalized.contains("webp") -> "webp"
                else -> "jpg"
            }
        }
    }

    private val baseMediaDir: File
        get() = File(filesRootDir, MEDIA_DIR_NAME).apply { mkdirs() }

    private val complaintsDir: File
        get() = File(baseMediaDir, COMPLAINTS_DIR_NAME).apply { mkdirs() }

    private val profilesDir: File
        get() = File(baseMediaDir, PROFILES_DIR_NAME).apply { mkdirs() }

    fun saveComplaintPhotoBytes(
        localId: String,
        bytes: ByteArray,
        mimeType: String? = "image/jpeg"
    ): String? {
        if (!isValidImageBytes(bytes)) return null
        val ext = extensionForMimeType(mimeType)
        val safeId = sanitizeId(localId)
        deleteFilesWithPrefix(complaintsDir, "complaint_${safeId}.")
        val target = File(complaintsDir, "complaint_${safeId}.$ext")
        return writeBytesAtomically(target, bytes)
    }

    fun copyUriToComplaintPhoto(
        context: Context,
        localId: String,
        uri: Uri
    ): String? {
        return try {
            val mimeType = context.contentResolver.getType(uri) ?: "image/jpeg"
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                readCappedBytes(input)
            } ?: return null
            saveComplaintPhotoBytes(localId, bytes, mimeType)
        } catch (e: Exception) {
            safeWarn("Unable to copy photo URI for complaint $localId: ${e.javaClass.simpleName}")
            null
        }
    }

    fun cacheRemoteComplaintDataUri(localId: String, photoUrl: String?): String? {
        val decoded = decodeDataUri(photoUrl) ?: return null
        return saveComplaintPhotoBytes(localId, decoded.first, decoded.second)
    }

    /**
     * Resolves `(localPhotoPath, remotePhotoRef)` without ever persisting inline Base64 data in Room.
     */
    fun resolveComplaintPhotoForStorage(
        localId: String,
        photoUrl: String?,
        existingLocalPhotoPath: String?
    ): Pair<String?, String?> {
        val existingValid = existingLocalPhotoPath?.takeIf { path ->
            path.isNotBlank() && File(path).isFile
        }
        val trimmed = photoUrl?.trim()?.takeIf { it.isNotBlank() } ?: return existingValid to null

        if (isDataUri(trimmed)) {
            val cachedFile = cacheRemoteComplaintDataUri(localId, trimmed)
            return (cachedFile ?: existingValid) to null
        }

        if (trimmed.startsWith("/") || trimmed.startsWith("file://")) {
            val filePath = trimmed.removePrefix("file://")
            val resolved = filePath.takeIf { File(it).isFile } ?: existingValid
            return resolved to null
        }

        return existingValid to trimmed
    }

    fun readComplaintPhotoBytes(localPhotoPath: String?): Pair<ByteArray, String>? {
        val cleanPath = localPhotoPath?.trim()?.removePrefix("file://")?.takeIf { it.isNotBlank() } ?: return null
        val file = File(cleanPath)
        if (!file.isFile || !file.canRead()) return null
        val bytes = try {
            file.inputStream().use { input -> readCappedBytes(input) }
        } catch (e: Exception) {
            safeWarn("Unable to read cached complaint photo ${file.name}: ${e.javaClass.simpleName}")
            return null
        } ?: return null
        if (bytes.isEmpty()) return null
        val mimeType = when (file.extension.lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        return bytes to mimeType
    }

    fun deleteComplaintPhoto(localId: String, explicitPath: String? = null) {
        val safeId = sanitizeId(localId)
        deleteFilesWithPrefix(complaintsDir, "complaint_${safeId}.")
        if (!explicitPath.isNullOrBlank()) {
            runCatching {
                val f = File(explicitPath)
                if (f.isFile && f.canonicalPath.startsWith(complaintsDir.canonicalPath)) {
                    f.delete()
                }
            }
        }
    }

    fun saveProfilePhotoBytes(
        userId: String,
        bytes: ByteArray,
        mimeType: String? = "image/jpeg"
    ): String? {
        if (!isValidImageBytes(bytes)) return null
        val ext = extensionForMimeType(mimeType)
        val safeId = sanitizeId(userId)
        deleteFilesWithPrefix(profilesDir, "profile_${safeId}.")
        val target = File(profilesDir, "profile_${safeId}.$ext")
        return writeBytesAtomically(target, bytes)
    }

    fun cacheRemoteProfileDataUri(userId: String, photoUrl: String?): String? {
        val decoded = decodeDataUri(photoUrl) ?: return null
        return saveProfilePhotoBytes(userId, decoded.first, decoded.second)
    }

    /**
     * Resolves profile photo reference for Room storage without storing inline Base64 strings.
     */
    fun resolveProfilePhotoForStorage(
        userId: String,
        photoUrl: String?,
        existingProfilePhotoRef: String? = null
    ): String? {
        val trimmed = photoUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (isDataUri(trimmed)) {
            val cached = cacheRemoteProfileDataUri(userId, trimmed)
            return cached ?: existingProfilePhotoRef?.takeIf { !isDataUri(it) && File(it).isFile }
        }
        return trimmed
    }

    fun deleteProfilePhoto(userId: String) {
        deleteFilesWithPrefix(profilesDir, "profile_${sanitizeId(userId)}.")
    }

    private fun decodeDataUri(dataUri: String?): Pair<ByteArray, String?>? {
        if (!isDataUri(dataUri)) return null
        val trimmed = dataUri!!.trim()
        val commaIndex = trimmed.indexOf(',')
        if (commaIndex <= 0 || commaIndex == trimmed.lastIndex) return null

        val header = trimmed.substring(0, commaIndex)
        if (!header.contains(";base64", ignoreCase = true)) return null
        val mimeType = header.substringAfter("data:", "").substringBefore(";").ifBlank { "image/jpeg" }
        val payload = trimmed.substring(commaIndex + 1).replace("\\s+".toRegex(), "")
        if (payload.isEmpty()) return null

        val bytes = try {
            try {
                Base64.decode(payload, Base64.DEFAULT)
            } catch (_: Throwable) {
                java.util.Base64.getDecoder().decode(payload)
            }
        } catch (_: Throwable) {
            safeWarn("Failed to decode Base64 photo payload (length=${payload.length})")
            return null
        }

        if (!isValidImageBytes(bytes)) {
            safeWarn("Decoded photo payload did not pass image validation")
            return null
        }
        return bytes to mimeType
    }

    internal fun isValidImageBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return false
        // In Android runtime, BitmapFactory catches corrupt image streams; on JVM stub BitmapFactory,
        // fall back cleanly to magic header inspection so pure-JVM tests stay reliable.
        val bounds = try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outWidth > 0 && options.outHeight > 0) true else null
        } catch (_: Throwable) {
            null
        }
        if (bounds == true) return true
        return hasRecognizedImageHeader(bytes)
    }

    private fun hasRecognizedImageHeader(bytes: ByteArray): Boolean {
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) return true // JPEG

        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) return true // PNG

        if (bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() && // R
            bytes[1] == 0x49.toByte() && // I
            bytes[2] == 0x46.toByte() && // F
            bytes[3] == 0x46.toByte() && // F
            bytes[8] == 0x57.toByte() && // W
            bytes[9] == 0x45.toByte() && // E
            bytes[10] == 0x42.toByte() && // B
            bytes[11] == 0x50.toByte()    // P
        ) return true // WEBP

        if (bytes.size >= 6 &&
            bytes[0] == 0x47.toByte() && // G
            bytes[1] == 0x49.toByte() && // I
            bytes[2] == 0x46.toByte()    // F
        ) return true // GIF

        return false
    }

    private fun readCappedBytes(input: java.io.InputStream): ByteArray? {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(chunk)
            if (read == -1) break
            total += read
            if (total > MAX_IMAGE_BYTES) return null
            buffer.write(chunk, 0, read)
        }
        return buffer.toByteArray()
    }

    private fun deleteFilesWithPrefix(dir: File, prefix: String) {
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(prefix)) {
                runCatching { file.delete() }
            }
        }
    }

    private fun writeBytesAtomically(target: File, bytes: ByteArray): String? {
        val temp = File(target.parentFile, "${target.name}.tmp")
        return try {
            FileOutputStream(temp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            if (target.exists()) {
                target.delete()
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target.absolutePath
        } catch (e: Exception) {
            runCatching { temp.delete() }
            safeError("Failed writing media file ${target.name}: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun safeWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    private fun safeError(message: String) {
        runCatching { Log.e(TAG, message) }
    }
}
