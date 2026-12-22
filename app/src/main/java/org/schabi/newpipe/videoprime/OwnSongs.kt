package org.schabi.newpipe.videoprime

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.util.image.ImageStrategy

/**
 * PulsePlay: songs the user has as files on the phone (bought without DRM, or the app's own
 * downloads), played instead of a YouTube song that is blocked. Only then: when YouTube plays
 * the official one, that one is always used. A file counts when its title is the song's (at most
 * a couple of extra words, such as "feat. X" or "remastered"), its artist, if it says one, is
 * the song's, and its length is the same within two seconds.
 */
object OwnSongs {
    private const val MAX_LENGTH_DIFFERENCE = 2L
    private const val MAX_EXTRA_WORDS = 2
    private const val TOPIC = " - Topic"
    private val FEATURING = setOf("feat", "ft", "featuring", "version", "y", "and")

    /** The permission that lets the app see the phone's music. */
    @JvmStatic
    fun permission(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    @JvmStatic
    fun canRead(context: Context): Boolean = ContextCompat.checkSelfPermission(context, permission()) ==
        PackageManager.PERMISSION_GRANTED

    /**
     * Blocking: a file of the song, as a stream info for [url] (the YouTube page it replaces,
     * so history and queue stay the same), or null.
     *
     * @param author the YouTube channel, "<artist> - Topic"
     */
    fun find(
        context: Context,
        url: String,
        title: String,
        author: String,
        authorUrl: String?,
        lengthSeconds: Long,
        thumbnailUrl: String?
    ): StreamInfo? {
        if (lengthSeconds <= 0) return null
        val wantedTitle = AlternateVersion.normalize(title)
        val wantedArtist = AlternateVersion.normalize(author.removeSuffix(TOPIC))
        if (wantedTitle.isEmpty()) return null
        // the closest one: fewest extra words, then the nearest length
        val file = (downloads(context) + phoneMusic(context, lengthSeconds))
            .mapNotNull { file -> file.score(wantedTitle, wantedArtist, lengthSeconds)?.let { file to it } }
            .minByOrNull { it.second }
            ?.first
            ?: return null
        PipLog.log("own song for \"$title\": ${file.title} (${file.seconds}s)")
        val info = StreamInfo(
            ServiceList.YouTube.serviceId,
            url,
            url,
            StreamType.AUDIO_STREAM,
            runCatching { ServiceList.YouTube.streamLHFactory.getId(url) }.getOrDefault(url),
            title,
            0
        )
        // the channel as it is, so the song is still an album track for the radio, history...
        info.uploaderName = author
        authorUrl?.let { info.uploaderUrl = it }
        info.duration = file.seconds
        if (thumbnailUrl != null) {
            info.thumbnails = ImageStrategy.dbUrlToImageList(thumbnailUrl)
        }
        info.audioStreams = listOf(
            AudioStream.Builder()
                // its own id: the player's cache must not mix it with another file or copy
                .setId("own-" + file.uri.hashCode())
                .setContent(file.uri, true)
                .setMediaFormat(file.format ?: MediaFormat.MP3)
                .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
                .setAverageBitrate(AudioStream.UNKNOWN_BITRATE)
                .build()
        )
        return info
    }

    private class Candidate(
        val uri: String,
        val title: String,
        val artist: String?,
        val seconds: Long,
        val format: MediaFormat?
    ) {
        /** @return how far it is from the song (lower is closer), or null if it is not it */
        fun score(wantedTitle: String, wantedArtist: String, wantedSeconds: Long): Int? {
            val difference = kotlin.math.abs(seconds - wantedSeconds)
            if (seconds <= 0 || difference > MAX_LENGTH_DIFFERENCE) return null
            val name = AlternateVersion.normalize(title)
            // the whole title as words: "you" is not "your song"
            if (!AlternateVersion.hasWord(name, wantedTitle)) return null
            val fileArtist = artist?.let { AlternateVersion.normalize(it) }
                ?.takeIf { it.isNotEmpty() && it != "unknown" }
            if (fileArtist != null && wantedArtist.isNotEmpty() &&
                !fileArtist.contains(wantedArtist) && !wantedArtist.contains(fileArtist)
            ) {
                return null
            }
            // a karaoke, an instrumental, a live take... is not the recording
            if (AlternateVersion.OTHER_RECORDINGS.any {
                    AlternateVersion.hasWord(name, it) && !AlternateVersion.hasWord(wantedTitle, it)
                }
            ) {
                return null
            }
            // "01 <artist> & <singer> - <title> (feat. X) (Remastered)" is fine
            val known = (wantedTitle.split(' ') + wantedArtist.split(' ') + fileArtist.orEmpty().split(' '))
                .toSet() + AlternateVersion.DECORATION + FEATURING
            val extra = name.split(' ')
                .count { it.isNotEmpty() && it !in known && it.any { c -> !c.isDigit() } }
            if (extra > MAX_EXTRA_WORDS) return null
            return extra * 10 + difference.toInt()
        }
    }

    /** The app's own audio downloads: no permission needed. */
    private fun downloads(context: Context): List<Candidate> = runCatching {
        LocalMedia.listDownloads(context).filter { it.isAudio }.map {
            Candidate(it.url, it.title, it.artist, it.duration, formatOf(it.url))
        }
    }.getOrDefault(emptyList())

    /** The phone's music library, only songs about as long as the one wanted. */
    private fun phoneMusic(context: Context, seconds: Long): List<Candidate> {
        if (!canRead(context)) return emptyList()
        val found = mutableListOf<Candidate>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.DURATION,
                    MediaStore.Audio.Media.DISPLAY_NAME
                ),
                "${MediaStore.Audio.Media.DURATION} BETWEEN ? AND ?",
                arrayOf(
                    ((seconds - MAX_LENGTH_DIFFERENCE - 1) * 1000).toString(),
                    ((seconds + MAX_LENGTH_DIFFERENCE + 1) * 1000).toString()
                ),
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(4).orEmpty()
                    found += Candidate(
                        uri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            id
                        ).toString(),
                        title = cursor.getString(1)?.takeIf { it.isNotBlank() }
                            ?: name.substringBeforeLast('.'),
                        artist = cursor.getString(2),
                        seconds = Math.round(cursor.getLong(3) / 1000.0),
                        format = formatOf(name)
                    )
                }
            }
        }.onFailure { PipLog.log("own songs: ${it.javaClass.simpleName}") }
        return found
    }

    private fun formatOf(name: String): MediaFormat? = MediaFormat.getFromSuffix(name.substringAfterLast('.', "").lowercase())
}
