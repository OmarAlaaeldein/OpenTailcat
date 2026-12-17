package com.tailcat.vpn.core.qr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.StringRes
import com.tailcat.vpn.R
import com.tailcat.vpn.ui.text.UiTextException
import com.tailcat.vpn.ui.text.uiText
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Uses the picker URI grant, no camera/storage permission or persistent copy.
 * Errors meant for the user are [UiTextException]s; anything else (I/O,
 * permission) is a platform error the UI describes generically.
 */
object QrImageImporter {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_DIMENSION = 2048
    private const val MAX_SOURCE_DIMENSION = 16384
    private const val MAX_SOURCE_PIXELS = 64L * 1024 * 1024

    suspend fun read(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        if (uri.scheme != "content") fail(R.string.qr_not_from_picker)
        val stream = context.contentResolver.openInputStream(uri)
            ?: fail(R.string.qr_cannot_open)
        stream.use(::decode)
    }

    internal fun checkSourceSize(width: Int, height: Int) {
        if (!(width in 1..MAX_SOURCE_DIMENSION && height in 1..MAX_SOURCE_DIMENSION)) {
            fail(R.string.qr_unsupported_image)
        }
        if (width.toLong() * height > MAX_SOURCE_PIXELS) fail(R.string.qr_too_many_pixels)
    }

    /**
     * The power-of-two sample that brings both sides within [MAX_DIMENSION].
     * Decoders may round a scaled side up (4097 px / 2 gives 2049), so the
     * test rounds up too.
     */
    internal fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while ((width + sample - 1) / sample > MAX_DIMENSION || (height + sample - 1) / sample > MAX_DIMENSION) {
            sample *= 2
        }
        return sample
    }

    internal fun decode(stream: InputStream): String = try {
        decodeBounded(stream)
    } catch (_: OutOfMemoryError) {
        fail(R.string.qr_too_large_for_device)
    }

    private fun decodeBounded(stream: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_BYTES) fail(R.string.qr_file_too_large)
            output.write(buffer, 0, count)
        }
        val bytes = output.toByteArray()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        checkSourceSize(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: fail(R.string.qr_cannot_decode)
        try {
            if (bitmap.width > MAX_DIMENSION || bitmap.height > MAX_DIMENSION) fail(R.string.qr_cannot_resize)
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return QrCodeDecoder.decode(pixels, bitmap.width, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }

    private fun fail(@StringRes id: Int): Nothing = throw UiTextException(uiText(id))
}
