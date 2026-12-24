package com.auvalys.music.feature.library

import android.content.Context
import coil3.ComponentRegistry
import coil3.ImageLoader
import com.auvalys.music.feature.downloads.DownloadsModule
import com.auvalys.music.feature.local.LocalModule

/**
 * The library's part of the app's image loader (called from AuvalysApp.newImageLoader): phone-file covers, the disk
 * cache size setting and the offline cover copies.
 */
object LibraryImages {
    fun components(context: Context, registry: ComponentRegistry.Builder) {
        runCatching { LocalModule.addImageComponents(context, registry) }
        runCatching { DownloadsModule.addImageComponents(context, registry) }
    }

    fun configure(context: Context, builder: ImageLoader.Builder): ImageLoader.Builder =
        runCatching { DownloadsModule.configureImages(context, builder) }.getOrDefault(builder)
}
