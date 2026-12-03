package com.example.assistant.camera

import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CameraPhotoStoreTest {
  @get:Rule val temp = TemporaryFolder()

  private lateinit var dir: File

  @Before
  fun setUp() {
    dir = temp.newFolder("photos")
  }

  @Test
  fun listsOnlyFinishedPhotosNewestFirst() {
    val newest = File(dir, "现场拍照-20261203-101500.jpg").apply { writeBytes(byteArrayOf(1)) }
    val older = File(dir, "现场拍照-20261202-090000.jpg").apply { writeBytes(byteArrayOf(1)) }
    File(dir, "capture-20261203-101500.jpg").writeBytes(byteArrayOf(1))
    File(dir, "notes.txt").writeText("x")
    File(dir, "empty.jpg").writeBytes(ByteArray(0))

    val photos = CameraPhotoStore.list(dir)

    assertEquals(listOf(newest.name, older.name), photos.map { it.file.name })
    assertEquals(LocalDateTime.of(2026, 12, 3, 10, 15), photos[0].takenAt)
    assertEquals(1L, photos[0].sizeBytes)
  }

  @Test
  fun fallsBackToLastModifiedWhenNameHasNoTimestamp() {
    val file = File(dir, "老照片.jpg").apply { writeBytes(byteArrayOf(1)) }
    val stamp = Instant.parse("2026-05-01T08:00:00Z").toEpochMilli()
    file.setLastModified(stamp)

    val photo = CameraPhotoStore.list(dir).single()

    assertEquals(
      LocalDateTime.ofInstant(Instant.ofEpochMilli(stamp), ZoneId.systemDefault()),
      photo.takenAt,
    )
  }

  @Test
  fun jpegExtensionIsIncluded() {
    File(dir, "现场拍照-20261203-101500.jpeg").writeBytes(byteArrayOf(1))

    assertEquals(1, CameraPhotoStore.list(dir).size)
  }

  @Test
  fun deleteTreatsMissingFilesAsDone() {
    val existing = File(dir, "现场拍照-20261203-101500.jpg").apply { writeBytes(byteArrayOf(1)) }
    val photo = CameraPhotoStore.list(dir).single()
    val missing = CameraPhoto(File(dir, "missing.jpg"), LocalDateTime.of(2026, 12, 3, 10, 15), 0)

    val result = CameraPhotoStore.delete(listOf(photo, missing))

    assertEquals(2, result.deleted)
    assertEquals(0, result.failed)
    assertFalse(existing.exists())
  }
}
