package com.arflix.tv.ui.screens.youtube

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import com.arflix.tv.youtube.DirectfinYoutubeConnection
import com.arflix.tv.youtube.thumbnailBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** No shared Coil URL cache or API key in a model; only bounded, decoded in-memory pixels. */
@Composable
private fun directfinThumbnailBitmap(connection: DirectfinYoutubeConnection, videoId: String): Bitmap? =
    key(connection, videoId) {
        val bitmap by produceState<Bitmap?>(initialValue = null) {
            try {
                val raw = connection.thumbnailBytes(videoId)
                value = withContext(Dispatchers.IO) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
                    if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) null
                    else BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply {
                        inSampleSize = if (maxOf(bounds.outWidth, bounds.outHeight) > 2048) 4 else if (maxOf(bounds.outWidth, bounds.outHeight) > 1024) 2 else 1
                    })
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { value = null }
        }
        bitmap
    }

@Composable
internal fun DirectfinYoutubeThumbnail(connection: DirectfinYoutubeConnection, videoId: String, modifier: Modifier) {
    val image = directfinThumbnailBitmap(connection, videoId)
    if (image == null) Box(modifier)
    else Image(image.asImageBitmap(), contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
}

/** Never give MediaCard a URL or a null painter that could trigger an unauthenticated fetch. */
@Composable
internal fun DirectfinYoutubeThumbnailPainter(connection: DirectfinYoutubeConnection, videoId: String): Painter =
    key(connection, videoId) {
        val image = directfinThumbnailBitmap(connection, videoId)
        remember(image) { if (image == null) ColorPainter(Color.DarkGray) else BitmapPainter(image.asImageBitmap()) }
    }
