package org.schabi.newpipe.videoprime

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.playlist.PlaylistMetadataEntry
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.local.playlist.LocalPlaylistManager
import org.schabi.newpipe.local.playlist.RemotePlaylistManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.util.image.ImageStrategy

/**
 * VideoPrime: the "Library" section: shortcuts and the playlists (the user's own and the saved
 * YouTube ones) as a grid of covers. A long press offers renaming, keeping offline and removing.
 */
class LibraryFragment : Fragment() {
    private val disposables = CompositeDisposable()
    private var state by mutableStateOf(LibraryState())

    /** While reordering: the order being built (saved with "Done"), else null. */
    private var reorder by mutableStateOf<List<LibraryPlaylist>?>(null)

    /** The order just saved, applied to database emissions until the write has finished. */
    private var pendingOrder: List<String>? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        val dark = !ThemeHelper.isLightThemeSelected(requireContext())
        val fm = { requireActivity().supportFragmentManager }
        val actions = LibraryActions(
            onDownloads = { DownloadsFragment.open(fm()) },
            onOffline = { OfflineFragment.open(fm()) },
            onQueues = { QueuesFragment.open(fm()) },
            onHistory = { NavigationHelper.openStatisticFragment(fm()) },
            onOpen = ::open,
            onMore = ::showMenu,
            onReorder = { reorder = state.playlists },
            onReorderDone = ::saveOrder,
            onMove = ::move
        )
        setContent {
            val order = reorder
            val shown = if (order == null) state else state.copy(playlists = order, reordering = true)
            VideoPrimeTheme(dark = dark) { LibraryScreen(shown, actions) }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val context = requireContext().applicationContext
        val database = NewPipeDatabase.getInstance(context)
        val local = LocalPlaylistManager(database)
        val remote = RemotePlaylistManager(database)
        disposables.add(
            Flowable.combineLatest(local.playlists, remote.playlists) { mine, saved ->
                mine to saved
            }
                // the playlists' query reads the streams table, which the feed writes all the
                // time: at most one rebuild a second
                .throttleLatest(1, TimeUnit.SECONDS, true)
                .map { (mine, saved) -> merge(context, mine, saved, local) }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                    { playlists ->
                        state = LibraryState(
                            loading = false,
                            playlists = pendingOrder?.let { inOrder(playlists, it) } ?: playlists
                        )
                        // while reordering, follow deletions, new playlists and renames
                        reorder?.let { order -> reorder = inOrder(playlists, order.map(::keyOf)) }
                    },
                    { state = state.copy(loading = false) }
                )
        )
    }

    override fun onResume() {
        super.onResume()
        // the "available offline" badges may have changed in the offline screen (read off the
        // main thread: the offline worker may be holding the index)
        val context = requireContext().applicationContext
        disposables.add(
            Single.fromCallable { OfflineMusic.load(context) }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                    { offline ->
                        state = state.copy(
                            playlists = state.playlists.map { it.copy(offline = isOffline(it, offline)) }
                        )
                    },
                    { }
                )
        )
    }

    override fun onPause() {
        // leaving the screen while reordering keeps what the user did
        if (reorder != null) saveOrder()
        super.onPause()
    }

    override fun onDestroyView() {
        disposables.clear()
        super.onDestroyView()
    }

    /** The user's playlists and the saved ones, in the order the user gave them. */
    private fun merge(
        context: Context,
        mine: List<PlaylistMetadataEntry>,
        saved: List<PlaylistRemoteEntity>,
        local: LocalPlaylistManager
    ): List<LibraryPlaylist> {
        val offline = OfflineMusic.load(context)
        val items = ArrayList<Pair<Long, LibraryPlaylist>>()
        mine.forEach { entry ->
            // only the few covers, not every song of every list (this runs on each feed write)
            val covers = runCatching {
                NewPipeDatabase.getInstance(context).playlistStreamDAO().getCoverUrls(entry.uid, COVERS)
            }.getOrDefault(emptyList())
                .ifEmpty { listOfNotNull(entry.thumbnailUrl) }
            val playlist = LibraryPlaylist(
                id = entry.uid,
                isRemote = false,
                name = entry.orderingName ?: "",
                uploader = null,
                url = null,
                serviceId = -1,
                streamCount = entry.streamCount,
                covers = covers.map { url ->
                    ImageStrategy.choosePreferredImage(ImageStrategy.dbUrlToImageList(url)) ?: url
                },
                offline = false
            )
            items += (entry.displayIndex ?: Long.MAX_VALUE) to
                playlist.copy(offline = isOffline(playlist, offline))
        }
        saved.forEach { entry ->
            val playlist = LibraryPlaylist(
                id = entry.uid,
                isRemote = true,
                name = entry.orderingName ?: "",
                uploader = entry.uploader,
                url = entry.url,
                serviceId = entry.serviceId,
                streamCount = entry.streamCount ?: -1,
                covers = listOfNotNull(entry.thumbnailUrl),
                offline = false
            )
            items += entry.displayIndex to playlist.copy(offline = isOffline(playlist, offline))
        }
        return items.sortedBy { it.first }.map { it.second }
    }

    private fun keyOf(playlist: LibraryPlaylist) = (if (playlist.isRemote) "r" else "l") + playlist.id

    /** [playlists] in the order of [keys]; ones not in it (new) go first, as new ones do. */
    private fun inOrder(playlists: List<LibraryPlaylist>, keys: List<String>): List<LibraryPlaylist> {
        val position = keys.withIndex().associate { (index, key) -> key to index }
        return playlists.sortedBy { position[keyOf(it)] ?: -1 }
    }

    private fun move(playlist: LibraryPlaylist, delta: Int) {
        val list = reorder?.toMutableList() ?: return
        val from = list.indexOfFirst { it.isRemote == playlist.isRemote && it.id == playlist.id }
        val to = from + delta
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        reorder = list
    }

    /**
     * Writes the new order (display_index 0, 1, 2… across the user's and the saved playlists) in
     * one transaction. A playlist created meanwhile keeps -1 and shows first, as new ones do.
     */
    private fun saveOrder() {
        val order = reorder ?: return
        reorder = null
        // show it right away; emissions read before the write would bring the old order back,
        // so they are put in this order until the write has finished
        val keys = order.map(::keyOf)
        pendingOrder = keys
        state = state.copy(playlists = inOrder(state.playlists, keys))
        val database = NewPipeDatabase.getInstance(requireContext().applicationContext)
        // not tied to the view: saving from onPause must not be cancelled by onDestroyView
        @Suppress("CheckResult")
        Completable.fromAction {
            database.runInTransaction {
                val db = database.openHelper.writableDatabase
                order.forEachIndexed { index, playlist ->
                    val table = if (playlist.isRemote) "remote_playlists" else "playlists"
                    db.execSQL(
                        "UPDATE $table SET display_index = ? WHERE uid = ?",
                        arrayOf<Any?>(index.toLong(), playlist.id)
                    )
                }
            }
        }
            .subscribeOn(Schedulers.io())
            .subscribe({ }, { })
    }

    private fun isOffline(playlist: LibraryPlaylist, index: OfflineMusic.Index): Boolean {
        val collection = collectionOf(playlist) ?: return false
        return index.collections.any { it.type == collection.type && it.ref == collection.ref }
    }

    private fun collectionOf(playlist: LibraryPlaylist): OfflineCollection? = if (playlist.isRemote) {
        playlist.url?.let { OfflineCollection(OfflineCollection.TYPE_REMOTE, it, playlist.name) }
    } else {
        OfflineCollection(OfflineCollection.TYPE_LOCAL, playlist.id.toString(), playlist.name)
    }

    private fun open(playlist: LibraryPlaylist) {
        val fm = requireActivity().supportFragmentManager
        if (playlist.isRemote) {
            playlist.url?.let { NavigationHelper.openPlaylistFragment(fm, playlist.serviceId, it, playlist.name) }
        } else {
            NavigationHelper.openLocalPlaylistFragment(fm, playlist.id, playlist.name)
        }
    }

    private fun showMenu(playlist: LibraryPlaylist) {
        val context = requireContext()
        val collection = collectionOf(playlist)
        val options = buildList {
            if (!playlist.isRemote) add(getString(R.string.rename) to { rename(playlist) })
            if (collection != null) {
                add(
                    getString(if (playlist.offline) R.string.offline_unpin else R.string.offline_available) to {
                        val app = context.applicationContext
                        disposables.add(
                            Completable.fromAction { OfflineMusic.togglePinned(app, collection) }
                                .subscribeOn(Schedulers.io())
                                .observeOn(AndroidSchedulers.mainThread())
                                .subscribe({ if (isResumed) onResume() }, { })
                        )
                    }
                )
            }
            add(getString(R.string.delete) to { confirmDelete(playlist) })
        }
        AlertDialog.Builder(context)
            .setTitle(playlist.name)
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .show()
    }

    private fun rename(playlist: LibraryPlaylist) {
        val input = EditText(requireContext()).apply { setText(playlist.name) }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.rename_playlist)
            .setView(input)
            .setPositiveButton(R.string.rename) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    disposables.add(
                        LocalPlaylistManager(NewPipeDatabase.getInstance(requireContext()))
                            .renamePlaylist(playlist.id, name)
                            .observeOn(AndroidSchedulers.mainThread())
                            .subscribe({ }, { })
                    )
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(playlist: LibraryPlaylist) {
        val context = requireContext()
        AlertDialog.Builder(context)
            .setTitle(playlist.name)
            .setMessage(
                if (playlist.isRemote) R.string.library_remove_saved else R.string.delete_playlist_prompt
            )
            .setPositiveButton(R.string.delete) { _, _ ->
                val database = NewPipeDatabase.getInstance(context)
                disposables.add(
                    Completable.fromAction {
                        if (playlist.isRemote) {
                            database.playlistRemoteDAO().deletePlaylist(playlist.id)
                        } else {
                            database.playlistDAO().deletePlaylist(playlist.id)
                        }
                        collectionOf(playlist)?.let { OfflineMusic.setPinned(context, it, false) }
                    }
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(
                            { Toast.makeText(context, R.string.library_deleted, Toast.LENGTH_SHORT).show() },
                            { }
                        )
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    companion object {
        private const val COVERS = 4
    }
}
