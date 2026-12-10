package org.schabi.newpipe.player.mediabrowser

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.core.net.toUri
import androidx.media.MediaBrowserServiceCompat
import androidx.media.MediaBrowserServiceCompat.BrowserRoot.EXTRA_RECENT
import androidx.media.MediaBrowserServiceCompat.Result
import androidx.media.utils.MediaConstants
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.function.Consumer
import org.schabi.newpipe.App
import org.schabi.newpipe.MainActivity.DEBUG
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.history.model.StreamHistoryEntry
import org.schabi.newpipe.database.playlist.PlaylistLocalItem
import org.schabi.newpipe.database.playlist.PlaylistMetadataEntry
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.InfoItem.InfoType
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.bookmark.MergedPlaylistManager
import org.schabi.newpipe.local.playlist.LocalPlaylistManager
import org.schabi.newpipe.local.playlist.RemotePlaylistManager
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.videoprime.CarArt
import org.schabi.newpipe.videoprime.CarText

/**
 * This class is used to cleanly separate the Service implementation (in
 * [org.schabi.newpipe.player.PlayerService]) and the media browser implementation (in this file).
 *
 * @param notifyChildrenChanged takes the parent id of the children that changed
 */
class MediaBrowserImpl(
    private val context: Context,
    // parentId
    private val notifyChildrenChanged: Consumer<String>
) {
    private val packageValidator = PackageValidator(context)
    private val database = NewPipeDatabase.getInstance(context)
    private var disposables = CompositeDisposable()

    init {
        // this will listen to changes in the bookmarks until this MediaBrowserImpl is dispose()d
        disposables.add(
            // PulsePlay: the lists' query also watches the songs table, which the feed and the
            // history write all the time: only what the car shows of the lists counts, else the
            // grid was redrawn (and its pictures loaded again) every few seconds
            getMergedPlaylists()
                .map { lists -> lists.map { listShownAs(it) } }
                .distinctUntilChanged()
                .skip(1)
                .retry(3)
                .subscribe({ notifyChildrenChanged.accept(ID_BOOKMARKS) }, { Log.e(TAG, "lists", it) })
        )
    }

    /** What the car draws of a list in the grid. */
    private fun listShownAs(playlist: PlaylistLocalItem): List<Any?> {
        val count = when (playlist) {
            is PlaylistMetadataEntry -> playlist.streamCount
            is PlaylistRemoteEntity -> playlist.streamCount
            else -> null
        }
        return listOf(playlist is PlaylistRemoteEntity, playlist.uid, playlist.orderingName, playlist.thumbnailUrl, count)
    }

    /** PulsePlay: the queue the car's "Now playing"/"Up next" was last drawn with. */
    private var bookmarksQueue: String? = null

    /**
     * VideoPrime: the song or the queue changed: the car redraws "Now playing" and "Up next".
     * PulsePlay: only what changed ([CarMedia.queueSignature]); [force] redraws anyway (after
     * shuffle, the car may have kept an answer it asked for while coming back).
     */
    fun onQueueChanged(force: Boolean = false) {
        val signature = CarMedia.queueSignature()
        if (force || signature != bookmarksQueue) {
            bookmarksQueue = signature
            notifyChildrenChanged.accept(ID_BOOKMARKS)
        }
        // a playlist the car showed may be the queue: it is drawn in the queue's order (and
        // goes back to its own order when it stops being the queue)
        synchronized(openedPlaylists) { openedPlaylists.toMap() }.forEach { (id, shown) ->
            val drawnAs = if (CarMedia.isPlayingPlaylist(shown.urls, shown.exact)) signature else null
            if (force && drawnAs != null || drawnAs != shown.drawnAs) {
                shown.drawnAs = drawnAs
                notifyChildrenChanged.accept(id)
            }
        }
    }

    /**
     * A playlist the car opened (it goes back to it after the player screen).
     * @param drawnAs the queue it was drawn as ([CarMedia.queueSignature]), null in its own order
     */
    private class ShownPlaylist(val urls: Set<String>, val exact: Boolean, @Volatile var drawnAs: String?)

    /** The playlists the car opened last, by their media id. */
    private val openedPlaylists = LinkedHashMap<String, ShownPlaylist>()

    //region Cleanup
    fun dispose() {
        disposables.dispose()
    }
    //endregion

    //region onGetRoot
    fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): MediaBrowserServiceCompat.BrowserRoot? {
        if (DEBUG) {
            Log.d(TAG, "onGetRoot($clientPackageName, $clientUid, $rootHints)")
        }

        if (!packageValidator.isKnownCaller(clientPackageName, clientUid)) {
            // this is a caller we can't trust (see PackageValidator's rules taken from uamp)
            return null
        }

        if (rootHints?.getBoolean(EXTRA_RECENT, false) == true) {
            // the system is asking for a root to do media resumption, but we can't handle that yet,
            // see https://developer.android.com/media/implement/surfaces/mobile#mediabrowserservice_implementation
            return null
        }

        val extras = Bundle()
        extras.putBoolean(
            MediaConstants.BROWSER_SERVICE_EXTRAS_KEY_SEARCH_SUPPORTED,
            true
        )
        // VideoPrime: songs as lists with their cover, folders and lists as big covers
        extras.putInt(
            MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
            MediaConstants.DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        )
        return MediaBrowserServiceCompat.BrowserRoot(ID_ROOT, extras)
    }
    //endregion

    //region onLoadChildren
    fun onLoadChildren(parentId: String, result: Result<List<MediaBrowserCompat.MediaItem>>) {
        if (DEBUG) {
            Log.d(TAG, "onLoadChildren($parentId)")
        }

        result.detach() // allows sendResult() to happen later
        disposables.add(
            onLoadChildren(parentId)
                .subscribe(
                    { result.sendResult(it) },
                    { throwable ->
                        // null indicates an error, see the docs of MediaSessionCompat.onSearch()
                        result.sendResult(null)
                        Log.e(TAG, "onLoadChildren error for parentId=$parentId: $throwable")
                    }
                )
        )
    }

    private fun onLoadChildren(parentId: String): Single<List<MediaBrowserCompat.MediaItem>> {
        try {
            val parentIdUri = parentId.toUri()
            val path = ArrayList(parentIdUri.pathSegments)

            if (path.isEmpty()) {
                return Single.just(
                    listOf(
                        // VideoPrime: the car shows these four sections, as tabs
                        createRootMediaItem(
                            ID_BOOKMARKS,
                            context.resources.getString(R.string.tab_bookmarks_short),
                            R.drawable.ic_bookmark_white
                        ),
                        createRootMediaItem(
                            CarMedia.ID_FEED,
                            context.resources.getString(R.string.fragment_feed_title),
                            R.drawable.ic_subscriptions_white
                        ),
                        createRootMediaItem(
                            CarMedia.ID_DOWNLOADS,
                            context.resources.getString(R.string.downloads),
                            R.drawable.ic_file_download_white
                        ),
                        createRootMediaItem(
                            ID_HISTORY,
                            context.resources.getString(R.string.action_history),
                            R.drawable.ic_history_white
                        )
                    )
                )
            }

            CarMedia.children(context, parentIdUri)?.let { return it }

            when (path.removeAt(0)) {
                ID_BOOKMARKS -> {
                    if (path.isEmpty()) {
                        return populateBookmarks()
                    }
                    if (path.size == 2) {
                        val localOrRemote = path[0]
                        val playlistId = path[1].toLong()
                        if (localOrRemote == ID_LOCAL) {
                            return populateLocalPlaylist(parentId, playlistId)
                        } else if (localOrRemote == ID_REMOTE) {
                            return populateRemotePlaylist(parentId, playlistId)
                        }
                    }
                    Log.w(TAG, "Unknown playlist URI: $parentId")
                    throw parseError(parentId)
                }

                ID_HISTORY -> return populateHistory()

                else -> throw parseError(parentId)
            }
        } catch (e: ContentNotAvailableException) {
            return Single.error(e)
        }
    }

    private fun createRootMediaItem(
        mediaId: String?,
        folderName: String?,
        @DrawableRes iconResId: Int
    ): MediaBrowserCompat.MediaItem {
        val builder = MediaDescriptionCompat.Builder()
        builder.setMediaId(mediaId)
        builder.setTitle(folderName)
        val resources = context.resources
        builder.setIconUri(
            Uri.Builder()
                .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
                .authority(resources.getResourcePackageName(iconResId))
                .appendPath(resources.getResourceTypeName(iconResId))
                .appendPath(resources.getResourceEntryName(iconResId))
                .build()
        )

        val extras = Bundle()
        extras.putString(
            MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE,
            context.getString(R.string.app_name)
        )
        builder.setExtras(extras)
        return MediaBrowserCompat.MediaItem(
            builder.build(),
            MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
        )
    }

    private fun createPlaylistMediaItem(playlist: PlaylistLocalItem): MediaBrowserCompat.MediaItem {
        val builder = MediaDescriptionCompat.Builder()
        builder
            .setMediaId(createMediaIdForInfoItem(playlist is PlaylistRemoteEntity, playlist.uid))
            .setTitle(playlist.orderingName)
            .setIconUri(imageUriOrNullIfDisabled(playlist.thumbnailUrl))

        val count = when (playlist) {
            is PlaylistMetadataEntry -> playlist.streamCount
            is PlaylistRemoteEntity -> playlist.streamCount
            else -> null
        }
        if (count != null && count >= 0) {
            builder.setSubtitle(
                context.resources.getQuantityString(R.plurals.videoprime_songs, count.toInt(), count.toInt())
            )
        }

        val extras = Bundle()
        extras.putString(
            MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE,
            context.resources.getString(R.string.videoprime_your_lists)
        )
        // VideoPrime: the lists show as big covers, their songs as a list
        extras.putInt(
            MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM,
            MediaConstants.DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )
        extras.putInt(
            MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
            MediaConstants.DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        )
        builder.setExtras(extras)
        return MediaBrowserCompat.MediaItem(
            builder.build(),
            MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
        )
    }

    private fun createInfoItemMediaItem(item: InfoItem): MediaBrowserCompat.MediaItem? {
        val builder = MediaDescriptionCompat.Builder()
        builder.setMediaId(createMediaIdForInfoItem(item))
            .setTitle(item.name)

        when (item.infoType) {
            InfoType.STREAM -> builder.setSubtitle(CarText.artist((item as StreamInfoItem).uploaderName))
            InfoType.PLAYLIST -> builder.setSubtitle((item as PlaylistInfoItem).uploaderName)
            InfoType.CHANNEL -> builder.setSubtitle((item as ChannelInfoItem).description)
            else -> return null
        }

        ImageStrategy.choosePreferredImage(item.thumbnails)?.let {
            builder.setIconUri(imageUriOrNullIfDisabled(it))
        }

        return MediaBrowserCompat.MediaItem(
            builder.build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
    }

    private fun buildMediaId(): Uri.Builder {
        return Uri.Builder().authority(ID_AUTHORITY)
    }

    private fun buildPlaylistMediaId(playlistType: String?): Uri.Builder {
        return buildMediaId()
            .appendPath(ID_BOOKMARKS)
            .appendPath(playlistType)
    }

    private fun buildLocalPlaylistItemMediaId(isRemote: Boolean, playlistId: Long): Uri.Builder {
        return buildPlaylistMediaId(if (isRemote) ID_REMOTE else ID_LOCAL)
            .appendPath(playlistId.toString())
    }

    private fun buildInfoItemMediaId(item: InfoItem): Uri.Builder {
        return buildMediaId()
            .appendPath(ID_INFO_ITEM)
            .appendPath(infoItemTypeToString(item.infoType))
            .appendPath(item.serviceId.toString())
            .appendQueryParameter(ID_URL, item.url)
    }

    private fun createMediaIdForInfoItem(isRemote: Boolean, playlistId: Long): String {
        return buildLocalPlaylistItemMediaId(isRemote, playlistId)
            .build().toString()
    }

    private fun createLocalPlaylistStreamMediaItem(
        playlistId: Long,
        item: PlaylistStreamEntry,
        index: Int
    ): MediaBrowserCompat.MediaItem {
        val builder = MediaDescriptionCompat.Builder()
        builder.setMediaId(createMediaIdForPlaylistIndex(false, playlistId, index, item.streamEntity.url))
            .setTitle(item.streamEntity.title)
            .setSubtitle(CarText.artist(item.streamEntity.uploader))
            .setIconUri(imageUriOrNullIfDisabled(item.streamEntity.thumbnailUrl))

        return MediaBrowserCompat.MediaItem(
            builder.build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
    }

    private fun createRemotePlaylistStreamMediaItem(
        playlistId: Long,
        item: StreamInfoItem,
        index: Int
    ): MediaBrowserCompat.MediaItem {
        val builder = MediaDescriptionCompat.Builder()
        builder.setMediaId(createMediaIdForPlaylistIndex(true, playlistId, index, item.url))
            .setTitle(item.name)
            .setSubtitle(CarText.artist(item.uploaderName))

        ImageStrategy.choosePreferredImage(item.thumbnails)?.let {
            builder.setIconUri(imageUriOrNullIfDisabled(it))
        }

        return MediaBrowserCompat.MediaItem(
            builder.build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
    }

    /**
     * PulsePlay: with the song's address too, so that the song touched is the one that plays even
     * if the playlist read again has another order (an unavailable song left out or added back).
     */
    private fun createMediaIdForPlaylistIndex(
        isRemote: Boolean,
        playlistId: Long,
        index: Int,
        url: String?
    ): String {
        val builder = buildLocalPlaylistItemMediaId(isRemote, playlistId)
            .appendPath(index.toString())
        if (!url.isNullOrEmpty()) builder.appendQueryParameter(ID_URL, url)
        return builder.build().toString()
    }

    private fun createMediaIdForInfoItem(item: InfoItem): String {
        return buildInfoItemMediaId(item).build().toString()
    }

    private fun populateHistory(): Single<List<MediaBrowserCompat.MediaItem>> {
        // PulsePlay: the last videos, each once. The whole history (a thousand videos after
        // syncing with other devices) did not fit in what the car can receive: it showed nothing
        return database.streamHistoryDAO().getRecentHistory(CAR_HISTORY_ROWS)
            .map { items ->
                items.distinctBy { it.streamId }
                    .take(CAR_HISTORY_SIZE)
                    .map { this.createHistoryMediaItem(it) }
            }
    }

    private fun createHistoryMediaItem(streamHistoryEntry: StreamHistoryEntry): MediaBrowserCompat.MediaItem {
        val builder = MediaDescriptionCompat.Builder()
        val mediaId = buildMediaId()
            .appendPath(ID_HISTORY)
            .appendPath(streamHistoryEntry.streamId.toString())
            .build().toString()
        builder.setMediaId(mediaId)
            .setTitle(streamHistoryEntry.streamEntity.title)
            .setSubtitle(CarText.artist(streamHistoryEntry.streamEntity.uploader))
            .setIconUri(imageUriOrNullIfDisabled(streamHistoryEntry.streamEntity.thumbnailUrl))

        return MediaBrowserCompat.MediaItem(
            builder.build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
    }

    private fun getMergedPlaylists(): Flowable<MutableList<PlaylistLocalItem>> {
        return MergedPlaylistManager.getMergedOrderedPlaylists(
            LocalPlaylistManager(database),
            RemotePlaylistManager(database)
        )
    }

    private fun populateBookmarks(): Single<List<MediaBrowserCompat.MediaItem>> {
        val playlists = getMergedPlaylists().firstOrError()
            .map { playlist -> playlist.map { this.createPlaylistMediaItem(it) } }
        // VideoPrime: what plays and what comes next on top, the lists as a grid of covers below
        // (PulsePlay: each item once, should a list come twice from the database)
        return Single.zip(
            CarMedia.nowPlaying(context).onErrorReturnItem(emptyList()),
            playlists
        ) { nowPlaying, lists -> (nowPlaying + lists).distinctBy { it.mediaId } }
    }

    /**
     * VideoPrime: the list that plays is drawn in the order it plays (shuffle included), the
     * others as they are; either way it is remembered, to redraw it when the queue changes.
     */
    private fun playlistOrQueue(
        parentId: String,
        urls: Set<String>,
        exact: Boolean,
        ownOrder: () -> List<MediaBrowserCompat.MediaItem>
    ): List<MediaBrowserCompat.MediaItem> {
        val asQueue = CarMedia.playlistAsQueue(context, urls, exact)
        val drawnAs = if (asQueue != null) CarMedia.queueSignature() else null
        synchronized(openedPlaylists) {
            openedPlaylists.remove(parentId)
            openedPlaylists[parentId] = ShownPlaylist(urls, exact, drawnAs)
            if (openedPlaylists.size > MAX_OPENED_PLAYLISTS) {
                openedPlaylists.remove(openedPlaylists.keys.first())
            }
        }
        return asQueue ?: ownOrder()
    }

    private fun populateLocalPlaylist(
        parentId: String,
        playlistId: Long
    ): Single<List<MediaBrowserCompat.MediaItem>> {
        val playlist = LocalPlaylistManager(database).getPlaylistStreams(playlistId).firstOrError()
        return playlist
            .observeOn(AndroidSchedulers.mainThread())
            .map { items ->
                playlistOrQueue(parentId, items.mapTo(HashSet()) { it.streamEntity.url }, true) {
                    items.mapIndexed { index, item ->
                        createLocalPlaylistStreamMediaItem(playlistId, item, index)
                    }
                }
            }
    }

    private fun populateRemotePlaylist(
        parentId: String,
        playlistId: Long
    ): Single<List<MediaBrowserCompat.MediaItem>> {
        return RemotePlaylistManager(database).getPlaylist(playlistId).firstOrError()
            .flatMap { ExtractorHelper.getPlaylistInfo(it.serviceId, it.url, false) }
            .observeOn(AndroidSchedulers.mainThread())
            .map {
                // ignore it.errors, i.e. ignore errors about specific items, since there would
                // be no way to show the error properly in Android Auto anyway
                playlistOrQueue(parentId, it.relatedItems.mapTo(HashSet()) { item -> item.url }, false) {
                    it.relatedItems.mapIndexed { index, item ->
                        createRemotePlaylistStreamMediaItem(playlistId, item, index)
                    }
                }
            }
    }
    //endregion

    //region Search
    fun onSearch(
        query: String,
        result: Result<List<MediaBrowserCompat.MediaItem>>
    ) {
        if (DEBUG) {
            Log.d(TAG, "onSearch($query)")
        }

        result.detach() // allows sendResult() to happen later
        disposables.add(
            searchMusicBySongTitle(query)
                // ignore it.errors, i.e. ignore errors about specific items, since there would
                // be no way to show the error properly in Android Auto anyway
                .map { it.relatedItems.mapNotNull(this::createInfoItemMediaItem) }
                .subscribeOn(Schedulers.io())
                .subscribe(
                    { result.sendResult(it) },
                    { throwable ->
                        // null indicates an error, see the docs of MediaSessionCompat.onSearch()
                        result.sendResult(null)
                        Log.e(TAG, "Search error for query=\"$query\": $throwable")
                    }
                )
        )
    }

    private fun searchMusicBySongTitle(query: String?): Single<SearchInfo> {
        val serviceId = ServiceHelper.getSelectedServiceId(context)
        return ExtractorHelper.searchFor(serviceId, query, listOf(), "")
    }
    //endregion

    companion object {
        private val TAG: String = MediaBrowserImpl::class.java.getSimpleName()
        private const val MAX_OPENED_PLAYLISTS = 5
        private const val CAR_HISTORY_SIZE = 100
        private const val CAR_HISTORY_ROWS = 400

        /** PulsePlay: square local pictures for the car ([CarArt]). */
        fun imageUriOrNullIfDisabled(url: String?): Uri? {
            return if (ImageStrategy.shouldLoadImages()) {
                CarArt.uriFor(App.instance, url)
            } else {
                null
            }
        }
    }
}
