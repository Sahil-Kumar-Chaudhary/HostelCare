package com.hostelcare.app.data.local

import android.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalPhotoStorageTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private lateinit var storage: LocalPhotoStorage

    // Minimal valid JPEG & PNG signatures for JVM verification
    private val sampleJpeg = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0x4A, 0x46
    )
    private val samplePng = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D
    )

    @Before
    fun setUp() {
        storage = LocalPhotoStorage(tempFolder.root)
    }

    @Test
    fun saveComplaintPhotoBytes_writesDurableFileUnderFilesDirWithStableLocalId() {
        val path = storage.saveComplaintPhotoBytes("cmp-uuid-1", sampleJpeg, "image/jpeg")
        assertNotNull(path)

        val savedFile = File(path!!)
        assertTrue(savedFile.exists())
        assertTrue(savedFile.absolutePath.contains("hostelcare_media"))
        assertTrue(savedFile.name == "complaint_cmp-uuid-1.jpg")
        assertArrayEquals(sampleJpeg, savedFile.readBytes())

        // Re-saving same localId with PNG replaces previous extension cleanly
        val newPath = storage.saveComplaintPhotoBytes("cmp-uuid-1", samplePng, "image/png")
        assertNotNull(newPath)
        assertFalse(savedFile.exists())
        assertTrue(File(newPath!!).exists())
        assertEquals("complaint_cmp-uuid-1.png", File(newPath).name)

        storage.deleteComplaintPhoto("cmp-uuid-1", newPath)
        assertFalse(File(newPath).exists())
    }

    @Test
    fun resolveComplaintPhotoForStorage_decodesBase64DataUriWithoutStoringBase64InRoom() {
        val encoded = java.util.Base64.getEncoder().encodeToString(samplePng)
        val dataUri = "data:image/png;base64,$encoded"

        val (localPath, remoteRef) = storage.resolveComplaintPhotoForStorage(
            localId = "cmp-base64",
            photoUrl = dataUri,
            existingLocalPhotoPath = null
        )

        assertNotNull(localPath)
        assertNull(remoteRef)
        val file = File(localPath!!)
        assertTrue(file.isFile)
        assertArrayEquals(samplePng, file.readBytes())
    }

    @Test
    fun resolveComplaintPhotoForStorage_handlesInvalidImagesGracefullyAndPreservesRemoteUrls() {
        val corruptDataUri = "data:image/jpeg;base64,not_valid_base64!!!"
        val (corruptLocal, corruptRemote) = storage.resolveComplaintPhotoForStorage(
            localId = "cmp-bad",
            photoUrl = corruptDataUri,
            existingLocalPhotoPath = null
        )
        assertNull(corruptLocal)
        assertNull(corruptRemote)

        val nonImagePayload = java.util.Base64.getEncoder().encodeToString("plain text".toByteArray())
        val (nonImgLocal, nonImgRemote) = storage.resolveComplaintPhotoForStorage(
            localId = "cmp-text",
            photoUrl = "data:image/jpeg;base64,$nonImagePayload",
            existingLocalPhotoPath = null
        )
        assertNull(nonImgLocal)
        assertNull(nonImgRemote)

        val (emptyLocal, emptyRemote) = storage.resolveComplaintPhotoForStorage(
            localId = "cmp-empty",
            photoUrl = null,
            existingLocalPhotoPath = null
        )
        assertNull(emptyLocal)
        assertNull(emptyRemote)

        // Remote HTTP URL is preserved as reference alongside valid existing local file
        val existingPath = storage.saveComplaintPhotoBytes("cmp-http", sampleJpeg, "image/jpeg")
        val (resolvedLocal, resolvedRemote) = storage.resolveComplaintPhotoForStorage(
            localId = "cmp-http",
            photoUrl = "https://cdn.hostelcare.edu/complaints/123.jpg",
            existingLocalPhotoPath = existingPath
        )
        assertEquals(existingPath, resolvedLocal)
        assertEquals("https://cdn.hostelcare.edu/complaints/123.jpg", resolvedRemote)
    }

    @Test
    fun profilePhotoStorage_cachesDataUriAndDeletesSafely() {
        val encoded = java.util.Base64.getEncoder().encodeToString(sampleJpeg)
        val resolved = storage.resolveProfilePhotoForStorage(
            userId = "user-42",
            photoUrl = "data:image/jpeg;base64,$encoded"
        )
        assertNotNull(resolved)
        val file = File(resolved!!)
        assertTrue(file.isFile)
        assertTrue(file.name.startsWith("profile_user-42."))
        assertArrayEquals(sampleJpeg, file.readBytes())

        storage.deleteProfilePhoto("user-42")
        assertFalse(file.exists())
    }
}
