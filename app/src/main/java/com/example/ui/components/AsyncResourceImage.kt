package com.example.ui.components

import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AsyncResourceImage(
    @DrawableRes resId: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    alpha: Float = 1f
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, resId) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                BitmapFactory.decodeResource(context.resources, resId)?.asImageBitmap()
            }.getOrNull()
        }
    }

    AnimatedVisibility(
        visible = bitmap != null,
        enter = fadeIn(),
        modifier = modifier
    ) {
        bitmap?.let { decoded ->
            Image(
                bitmap = decoded,
                contentDescription = contentDescription,
                contentScale = contentScale,
                alpha = alpha,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
