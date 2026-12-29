/*
 * Copyright (C) 2026 ZeroOne OS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.wallpaper.picker.customization.data.content

import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.util.Log
import com.android.wallpaper.R
import com.android.wallpaper.asset.ContentUriAsset
import com.android.wallpaper.picker.data.ColorInfo
import com.android.wallpaper.picker.data.CommonWallpaperData
import com.android.wallpaper.picker.data.Destination
import com.android.wallpaper.picker.data.StaticWallpaperData
import com.android.wallpaper.picker.data.WallpaperId
import com.android.wallpaper.picker.data.WallpaperModel.StaticWallpaperModel
import com.android.wallpaper.picker.di.modules.BackgroundDispatcher
import com.android.wallpaper.util.converter.WallpaperModelFactory.Companion.STATIC_WALLPAPER_CLASS
import com.android.wallpaper.util.converter.WallpaperModelFactory.Companion.STATIC_WALLPAPER_PACKAGE
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** A wallpaper that was used on the home screen. */
data class HistoryWallpaper(val wallpaperModel: StaticWallpaperModel, val isCurrent: Boolean)

/** Reads the wallpapers that the launcher shows in the menu of the home screen. */
@Singleton
class WallpaperHistoryClient
@Inject
constructor(
    @ApplicationContext private val context: Context,
    @BackgroundDispatcher private val backgroundDispatcher: CoroutineDispatcher,
) {
    /**
     * The wallpapers in the order of the launcher, updated when the launcher changes them. Always
     * emits; the list is empty if the launcher has none.
     */
    val wallpapers: Flow<List<HistoryWallpaper>> =
        callbackFlow {
                val observer =
                    object : ContentObserver(null) {
                        override fun onChange(selfChange: Boolean) {
                            trySend(Unit)
                        }
                    }
                try {
                    context.contentResolver.registerContentObserver(
                        WALLPAPERS_URI,
                        /* notifyForDescendants= */ true,
                        observer,
                    )
                } catch (e: SecurityException) {
                    // Thrown when there is no such provider.
                    Log.w(TAG, "The launcher has no wallpaper history", e)
                }
                trySend(Unit)
                awaitClose { context.contentResolver.unregisterContentObserver(observer) }
            }
            .conflate()
            .map { queryWallpapers() }
            .flowOn(backgroundDispatcher)

    private fun queryWallpapers(): List<HistoryWallpaper> =
        try {
            context.contentResolver.query(WALLPAPERS_URI, null, null, null)?.use { cursor ->
                val keyIndex = cursor.getColumnIndexOrThrow(COLUMN_KEY)
                val isCurrentIndex = cursor.getColumnIndexOrThrow(COLUMN_IS_CURRENT)
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            HistoryWallpaper(
                                wallpaperModel = createWallpaperModel(cursor.getString(keyIndex)),
                                isCurrent = cursor.getInt(isCurrentIndex) == 1,
                            )
                        )
                    }
                }
            } ?: emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read the wallpaper history", e)
            emptyList()
        }

    private fun createWallpaperModel(key: String): StaticWallpaperModel {
        val asset = ContentUriAsset(context, WALLPAPERS_URI.buildUpon().appendPath(key).build())
        return StaticWallpaperModel(
            commonWallpaperData =
                CommonWallpaperData(
                    id =
                        WallpaperId(
                            componentName =
                                ComponentName(STATIC_WALLPAPER_PACKAGE, STATIC_WALLPAPER_CLASS),
                            uniqueId = UNIQUE_ID_PREFIX + key,
                            collectionId =
                                context.getString(R.string.image_wallpaper_collection_id),
                        ),
                    title = null,
                    attributions =
                        listOf(context.getString(R.string.my_photos_generic_wallpaper_title)),
                    exploreActionUrl = null,
                    thumbAsset = asset,
                    placeholderColorInfo = ColorInfo(wallpaperColors = null),
                    destination = Destination.NOT_APPLIED,
                ),
            staticWallpaperData = StaticWallpaperData(asset = asset),
            // Not the uri: it is stored with the wallpaper, and the launcher only keeps the last
            // few images.
            imageWallpaperData = null,
            networkWallpaperData = null,
            downloadableWallpaperData = null,
        )
    }

    private companion object {
        const val TAG = "WallpaperHistoryClient"

        // See WallpaperHistoryProvider in Launcher3.
        val WALLPAPERS_URI: Uri =
            Uri.parse("content://com.android.launcher3.wallpaper_history/wallpapers")
        const val COLUMN_KEY = "key"
        const val COLUMN_IS_CURRENT = "is_current"

        // WallpaperService in Launcher3 uses this to recognize its own images.
        const val UNIQUE_ID_PREFIX = "launcher_history:"
    }
}
