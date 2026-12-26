package dev.thathunky.meteora.library

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.playback.LocalSong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's own music files. In the queue such a file is a track whose id starts with [PREFIX]:
 * YouTube knows nothing of it, so nothing about it is ever asked of or told to YouTube or the PC.
 */
@Singleton
class DeviceFiles @Inject constructor(@ApplicationContext private val context: Context) {
    fun allowed(): Boolean = ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** By title. Meteora's own downloads are left out: they have their own list. */
    suspend fun songs(): List<LocalSong> = withContext(Dispatchers.IO) {
        val columns = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION, MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
        )
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, "${MediaStore.Audio.Media.TITLE} COLLATE LOCALIZED",
        )?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    if (c.getString(6) == context.packageName) continue
                    add(
                        LocalSong(
                            videoId = PREFIX + c.getLong(0),
                            title = c.getString(1).orEmpty(),
                            artist = c.getString(2).takeIf { it != MediaStore.UNKNOWN_STRING }.orEmpty(),
                            album = c.getString(3),
                            durationSec = c.getLong(5) / 1000.0,
                            artworkUrl = ContentUris.withAppendedId(ALBUM_ART, c.getLong(4)).toString(),
                        ),
                    )
                }
            }
        }.orEmpty()
    }

    companion object {
        /** YouTube's ids are 11 letters, digits, `_` or `-`; the dot keeps the two apart. */
        const val PREFIX = "device."
        private val ALBUM_ART: Uri by lazy { Uri.parse("content://media/external/audio/albumart") }
        val PERMISSION = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

        fun isDevice(videoId: String): Boolean = mediaId(videoId) != null
        fun mediaId(videoId: String): Long? = videoId.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toLongOrNull()
        fun uri(videoId: String): Uri? = mediaId(videoId)?.let { ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it) }
    }
}
