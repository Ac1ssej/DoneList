package com.donelist.app

import android.app.Application
import android.content.*
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import com.donelist.app.data.repository.WeeklyShowcase
import com.donelist.app.domain.model.ColorPalette
import com.donelist.app.ui.blueprint.ShowcaseBitmap
import com.donelist.app.ui.theme.colors
import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ShowcaseBitmapTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val week = "2026-12-21"
    private val sample = WeeklyShowcase(1, 2, 1200, listOf(WeeklyShowcase.TrackFocus("p", "数学", 1200)),
        75.0, 1.25, WeeklyShowcase.Breakthrough("a", "积分", 1.5, 20.0), listOf("积分"))

    @Test fun darkLongTextAndAllPalettesStayWithinImageBounds() {
        val long = "推导矩阵与积分 · ".repeat(600)
        val data = sample.copy(tracks = List(15) { WeeklyShowcase.TrackFocus("$it", long, 80) },
            breakthrough = sample.breakthrough!!.copy(label = long), highlights = List(6) { long })
        var compactHeight = 0
        for (palette in ColorPalette.entries) for (dark in listOf(false, true)) {
            val image = ShowcaseBitmap.render(if (dark) data else sample, palette.colors(dark))
            assertEquals(1080, image.width)
            assertTrue(image.height in 1..2600)
            if (dark) assertTrue(image.height > compactHeight) else compactHeight = image.height
            image.recycle()
        }
    }

    private class Gallery(val file: File) : ContentProvider() {
        val events = mutableListOf<String>()
        var publish = true
        var writable = true
        var onOpen: () -> Unit = {}
        val target = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "17")
        override fun onCreate() = true
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            assertEquals(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, uri)
            assertEquals("image/png", values!!.getAsString(MediaStore.MediaColumns.MIME_TYPE))
            assertEquals("Pictures/DoneList", values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
            events += "insert-${values.getAsInteger(MediaStore.MediaColumns.IS_PENDING)}"
            return target
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            assertEquals(target, uri)
            events += "write"
            onOpen()
            return ParcelFileDescriptor.open(file, if (writable)
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE else ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
            assertEquals(target, uri)
            assertTrue(file.length() > 0)
            events += "publish-${values!!.getAsInteger(MediaStore.MediaColumns.IS_PENDING)}"
            return if (publish) 1 else 0
        }
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
            assertEquals(target, uri)
            events += "delete"
            file.delete()
            return 1
        }
        override fun getType(uri: Uri) = "image/png"
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    }

    private fun gallery() = Gallery(File.createTempFile("showcase", ".png", context.cacheDir)).apply {
        attachInfo(context, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", this)
    }

    @Test fun pngIsPublishedOnlyAfterWritingAndCanBeDecoded() = runBlocking {
        val gallery = gallery()
        val image = ShowcaseBitmap.render(sample, ColorPalette.OCEAN.colors(true))
        val uri = ShowcaseBitmap.saveToGallery(context, image, week).getOrThrow()
        assertEquals(gallery.target, uri)
        assertEquals(listOf("insert-1", "write", "publish-0"), gallery.events)
        val decoded = BitmapFactory.decodeFile(gallery.file.path)
        assertEquals(1080, decoded.width)
        assertEquals(image.height, decoded.height)
        decoded.recycle()
        image.recycle()
    }

    @Test fun publishFailureAndCompressionErrorRemoveIncompleteFiles() = runBlocking {
        val gallery = gallery()
        gallery.publish = false
        val image = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        assertTrue(ShowcaseBitmap.saveToGallery(context, image, week).isFailure)
        assertEquals(listOf("insert-1", "write", "publish-0", "delete"), gallery.events)
        assertFalse(gallery.file.exists())
        val second = gallery().apply { writable = false }
        assertTrue(ShowcaseBitmap.saveToGallery(context, image, week).isFailure)
        assertEquals(listOf("insert-1", "write", "delete"), second.events)
        image.recycle()
    }

    @Test fun cancellationAfterInsertDeletesPendingUri() = runBlocking {
        val gallery = gallery()
        val image = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        val job = launch(start = CoroutineStart.LAZY) { ShowcaseBitmap.saveToGallery(context, image, week) }
        gallery.onOpen = { job.cancel() }
        job.start()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf("insert-1", "write", "delete"), gallery.events)
        image.recycle()
    }
}
