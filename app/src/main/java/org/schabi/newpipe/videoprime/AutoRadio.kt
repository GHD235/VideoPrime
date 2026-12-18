package org.schabi.newpipe.videoprime

import android.util.Log
import androidx.preference.PreferenceManager
import com.google.android.exoplayer2.Player.REPEAT_MODE_OFF
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.IdentityHashMap
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.SinglePlayQueue

/**
 * VideoPrime: songs played as audio (a single song from a search, the car or a voice search, and
 * also a playlist or a queue once its last song starts) go on with the YouTube Music radio of the
 * song playing: about 25 similar songs, of the same artist and others, and more when they run
 * out. A playlist is never changed before its end: the radio is only added after its last song.
 */
object AutoRadio {
    private const val TAG = "VideoPrimeRadio"

    /** When this few songs are left, the radio of the one playing is added. */
    private const val REFILL_WHEN_LEFT = 3

    /** The queue that is a radio (started with one song), so that it is refilled. */
    private var radioQueue = WeakReference<PlayQueue>(null)
    private var loading: Disposable? = null
    private var loadingFor = WeakReference<PlayQueue>(null)

    /** The radio songs added to [radioQueue] (by identity: the same song may also be in the list). */
    private val radioItems: MutableSet<PlayQueueItem> = Collections.newSetFromMap(IdentityHashMap())

    /** Whether [radioQueue] was a playlist or a queue (not a single song) before the radio. */
    private var startedFromList = false

    /** The song whose radio was last added: not asked for again (if it brought nothing new). */
    private var lastSeed: String? = null

    /**
     * Called when a stream starts playing (its details are known). Returns true when the radio
     * takes care of what comes after this song (then the player's one-related-video auto queue
     * is not needed).
     */
    @JvmStatic
    fun onStreamStarted(player: Player, info: StreamInfo): Boolean {
        val queue = player.playQueue ?: return false
        val context = player.context
        val enabled = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.videoprime_auto_radio_key), true)
        if (!enabled || !player.audioPlayerSelected() || player.repeatMode != REPEAT_MODE_OFF ||
            info.serviceId != ServiceList.YouTube.serviceId ||
            info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM
        ) {
            return false
        }
        val isRadio = radioQueue.get() === queue
        // only songs: a podcast or a talk sent to the background stays alone. A single song, or
        // the last song of a playlist or queue, starts the radio
        val starts = !isRadio && queue.isComplete && queue.index == queue.size() - 1 && isSong(info)
        val runningOut = isRadio && queue.index >= queue.size() - REFILL_WHEN_LEFT && info.url != lastSeed
        if (!starts && !runningOut) return isRadio
        if (loading?.isDisposed == false) {
            if (loadingFor.get() === queue) return true
            loading?.dispose() // a request for a queue that is no longer playing
        }
        // the id first: a song whose id cannot be read leaves nothing marked
        val videoId = runCatching { YoutubeStreamLinkHandlerFactory.getInstance().getId(info.url) }
            .getOrNull() ?: return isRadio
        if (starts) {
            radioQueue = WeakReference(queue)
            radioItems.clear()
            startedFromList = queue.size() > 1
        }
        lastSeed = info.url
        loadingFor = WeakReference(queue)
        loading = Single.fromCallable { radioOf(videoId) }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(
                { songs -> append(queue, songs) },
                { Log.w(TAG, "No radio for $videoId", it) }
            )
        return true
    }

    private fun isSong(info: StreamInfo): Boolean = MusicDetector.isSong(info)

    /** The radio of a song: YouTube Music's first, the plain YouTube mix if that fails. */
    private fun radioOf(videoId: String): List<StreamInfoItem> {
        var lastError: Exception? = null
        for (list in listOf("RDAMVM$videoId", "RD$videoId")) {
            try {
                val info = PlaylistInfo.getInfo(
                    ServiceList.YouTube,
                    "https://www.youtube.com/watch?v=$videoId&list=$list"
                )
                if (info.relatedItems.isNotEmpty()) return info.relatedItems
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Empty radio")
    }

    private fun append(queue: PlayQueue, songs: List<StreamInfoItem>) {
        if (radioQueue.get() !== queue || queue.isDisposed) return
        val present = queue.streams.map { it.url }.toHashSet()
        val fresh = songs
            .filter {
                it.streamType != StreamType.LIVE_STREAM &&
                    it.streamType != StreamType.AUDIO_LIVE_STREAM &&
                    present.add(it.url)
            }
        if (fresh.isEmpty()) return
        val items = SinglePlayQueue(fresh, 0).streams
        radioItems.addAll(items)
        queue.append(items)
        Log.i(TAG, "${fresh.size} songs added to the radio")
    }

    /**
     * Called right before a queue is shuffled. If the radio was added after the last song of a
     * playlist and that playlist is still playing, the radio songs not played yet are taken out
     * first: shuffling must only mix the playlist's own songs. The radio comes back when the last
     * song of the shuffled playlist starts. A radio started from one song is shuffled as it is.
     */
    @JvmStatic
    fun beforeShuffle(queue: PlayQueue) {
        if (radioQueue.get() !== queue || !startedFromList) return
        val current = queue.item
        if (current != null && radioItems.contains(current)) return // already in the radio
        val streams = queue.streams
        // a list of 2 songs or fewer is not shuffled: keep its radio (it would not come back)
        if (streams.count { it === current || !radioItems.contains(it) } <= 2) return
        if (loadingFor.get() === queue) loading?.dispose()
        for (i in streams.indices.reversed()) {
            val item = streams[i]
            if (item !== current && radioItems.contains(item)) queue.remove(i)
        }
        radioQueue = WeakReference(null)
        radioItems.clear()
        lastSeed = null
    }
}
