package com.rexmusic.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.domain.model.AlbumSummary
import com.rexmusic.app.domain.model.ArtistSummary
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.ui.components.OnlineCatalogCardTile
import com.rexmusic.app.ui.components.OnlineCatalogTrackRow
import com.rexmusic.app.ui.components.PrefetchVisibleSpotifyTracksEffect
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.TrackRowItem
import com.rexmusic.app.ui.components.formatDurationMs
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexGlassEnvironment
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.theme.adaptiveLiquidGlass
import com.rexmusic.app.ui.viewmodel.LibraryViewModel
import com.rexmusic.app.ui.viewmodel.OnlineMusicViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel

private enum class SearchCategoryFilter(val label: String) {
    ALL("All"),
    ARTISTS("Artists"),
    ALBUMS("Albums"),
    PLAYLISTS("Playlists"),
    SONGS("Songs")
}

@Composable
fun SearchScreen(
    libraryViewModel: LibraryViewModel,
    playbackViewModel: PlaybackViewModel,
    onlineMusicViewModel: OnlineMusicViewModel,
    onBack: () -> Unit,
    onOpenLibraryDestination: () -> Unit = {}
) {
    val env = LocalRexGlassEnv.current
    val onlineModeEnabled by onlineMusicViewModel.onlineModeEnabled.collectAsStateWithLifecycle()
    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()

    if (onlineModeEnabled) {
        OnlineSearchContent(
            onlineMusicViewModel = onlineMusicViewModel,
            libraryViewModel = libraryViewModel,
            playbackViewModel = playbackViewModel,
            playbackState = playbackState,
            onBack = onBack
        )
        return
    }

    val query by libraryViewModel.searchQuery.collectAsStateWithLifecycle()
    val bundle by libraryViewModel.searchBundle.collectAsStateWithLifecycle()
    var activeFilter by rememberSaveable { mutableStateOf(SearchCategoryFilter.ALL) }
    var selectedVibe by rememberSaveable { mutableStateOf(com.rexmusic.app.domain.library.TrackVibeTag.ALL) }
    val filteredLocalSongs = androidx.compose.runtime.remember(bundle.tracks, selectedVibe) {
        if (selectedVibe == com.rexmusic.app.domain.library.TrackVibeTag.ALL) bundle.tracks
        else bundle.tracks.filter { com.rexmusic.app.domain.library.TrackVibeClassifier.matchesTag(it, selectedVibe) }
    }

    val showArtists = (activeFilter == SearchCategoryFilter.ALL || activeFilter == SearchCategoryFilter.ARTISTS) &&
        bundle.artists.isNotEmpty()
    val showAlbums = (activeFilter == SearchCategoryFilter.ALL || activeFilter == SearchCategoryFilter.ALBUMS) &&
        bundle.albums.isNotEmpty()
    val showPlaylists = (activeFilter == SearchCategoryFilter.ALL || activeFilter == SearchCategoryFilter.PLAYLISTS) &&
        bundle.playlists.isNotEmpty()
    val showSongs = (activeFilter == SearchCategoryFilter.ALL || activeFilter == SearchCategoryFilter.SONGS) &&
        filteredLocalSongs.isNotEmpty()

    val hasAnyVisibleResults = showArtists || showAlbums || showPlaylists || showSongs

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RexColors.TextPrimary)
            }
            val searchShape = remember { RoundedCornerShape(18.dp) }
            val searchFieldModifier = if (env.isLiquidGlass) {
                val base = if (env.amoledPureBlack) Color(0xFF070B14) else Color(0xFF0E162A)
                val tintAlpha = if (env.quality == LiquidGlassQuality.FULL_REFRACTION) 0.42f else 0.74f
                Modifier
                    .weight(1f)
                    .adaptiveLiquidGlass(
                        shape = searchShape,
                        tint = base.copy(alpha = tintAlpha),
                        blurRadius = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
                        refractionHeight = RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp,
                        refractionAmount = RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp,
                        isOverlaySurface = false
                    )
            } else {
                Modifier.weight(1f)
            }
            OutlinedTextField(
                value = query,
                onValueChange = { libraryViewModel.updateSearchQuery(it) },
                placeholder = { Text("Songs, artists, albums, playlists...") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { libraryViewModel.updateSearchQuery("") }) {
                            Icon(Icons.Rounded.Close, "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = searchShape,
                colors = searchFieldColors(env),
                modifier = searchFieldModifier
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(SearchCategoryFilter.entries) { filter ->
                val count = when (filter) {
                    SearchCategoryFilter.ALL ->
                        bundle.artists.size + bundle.albums.size + bundle.playlists.size + bundle.tracks.size
                    SearchCategoryFilter.ARTISTS -> bundle.artists.size
                    SearchCategoryFilter.ALBUMS -> bundle.albums.size
                    SearchCategoryFilter.PLAYLISTS -> bundle.playlists.size
                    SearchCategoryFilter.SONGS -> bundle.tracks.size
                }
                val label = if (query.isNotBlank() && filter != SearchCategoryFilter.ALL) {
                    "${filter.label} ($count)"
                } else {
                    filter.label
                }
                val selected = activeFilter == filter
                FilterChip(
                    selected = selected,
                    onClick = { activeFilter = filter },
                    label = { Text(label) },
                    shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                    colors = searchFilterChipColors(env),
                    border = searchFilterChipBorder(env, selected)
                )
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(com.rexmusic.app.domain.library.TrackVibeTag.entries) { vibe ->
                val selected = selectedVibe == vibe
                FilterChip(
                    selected = selected,
                    onClick = { selectedVibe = vibe },
                    label = { Text(vibe.label) },
                    shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                    colors = searchFilterChipColors(env),
                    border = searchFilterChipBorder(env, selected)
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = rexChromeBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!hasAnyVisibleResults) {
                item {
                    RexGlassCard(tint = searchCardTint(env, env.accentColor, legacyAlpha = 0.12f, glassWeight = 0.14f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (query.isBlank()) "Nothing in your library yet" else "No matches found",
                                style = MaterialTheme.typography.titleMedium,
                                color = RexColors.TextPrimary
                            )
                            Text(
                                text = if (query.isBlank()) {
                                    "Add a music folder or download songs to search artists, albums, playlists, and tracks."
                                } else {
                                    "Try another artist, album, playlist, or song name for \"${query.trim()}\"."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = RexColors.TextSecondary
                            )
                        }
                    }
                }
            }

            if (showArtists) {
                item(key = "search_hdr_artists") {
                    SearchSectionHeader(
                        title = "Artists (${bundle.artists.size})",
                        icon = Icons.Rounded.Person
                    )
                }
                if (activeFilter == SearchCategoryFilter.ALL) {
                    item(key = "search_row_artists") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(bundle.artists, key = { "sr_art_${it.artist}" }) { artist ->
                                SearchArtistCard(
                                    artist = artist,
                                    accentColor = env.accentColor,
                                    onEnsurePortrait = { libraryViewModel.ensureArtistPortrait(artist.artist) },
                                    onClick = {
                                        onlineMusicViewModel.openArtistByName(
                                            rawArtist = artist.artist,
                                            fallbackArtworkUrl = artist.artworkUri
                                        )
                                    }
                                )
                            }
                        }
                    }
                } else {
                    items(bundle.artists, key = { "sl_art_${it.artist}" }) { artist ->
                        SearchArtistRow(
                            artist = artist,
                            accentColor = env.accentColor,
                            onEnsurePortrait = { libraryViewModel.ensureArtistPortrait(artist.artist) },
                            onClick = {
                                onlineMusicViewModel.openArtistByName(
                                    rawArtist = artist.artist,
                                    fallbackArtworkUrl = artist.artworkUri
                                )
                            }
                        )
                    }
                }
            }

            if (showAlbums) {
                item(key = "search_hdr_albums") {
                    SearchSectionHeader(
                        title = "Albums (${bundle.albums.size})",
                        icon = Icons.Rounded.Album
                    )
                }
                if (activeFilter == SearchCategoryFilter.ALL) {
                    item(key = "search_row_albums") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(bundle.albums, key = { "sr_alb_${it.album}_${it.artist}" }) { album ->
                                SearchAlbumCard(
                                    album = album,
                                    accentColor = env.accentColor,
                                    onClick = {
                                        libraryViewModel.openAlbum(album)
                                        onOpenLibraryDestination()
                                    }
                                )
                            }
                        }
                    }
                } else {
                    items(bundle.albums, key = { "sl_alb_${it.album}_${it.artist}" }) { album ->
                        SearchAlbumRow(
                            album = album,
                            accentColor = env.accentColor,
                            onClick = {
                                libraryViewModel.openAlbum(album)
                                onOpenLibraryDestination()
                            }
                        )
                    }
                }
            }

            if (showPlaylists) {
                item(key = "search_hdr_playlists") {
                    SearchSectionHeader(
                        title = "Playlists (${bundle.playlists.size})",
                        icon = Icons.AutoMirrored.Rounded.QueueMusic
                    )
                }
                items(bundle.playlists, key = { "sl_pl_${it.id}" }) { playlist ->
                    SearchPlaylistRow(
                        playlist = playlist,
                        accentColor = env.accentColor,
                        onClick = {
                            libraryViewModel.openPlaylist(playlist)
                            onOpenLibraryDestination()
                        }
                    )
                }
            }

            if (showSongs) {
                item(key = "search_hdr_songs") {
                    SearchSectionHeader(
                        title = if (selectedVibe == com.rexmusic.app.domain.library.TrackVibeTag.ALL) {
                            "Songs (${filteredLocalSongs.size})"
                        } else {
                            "${selectedVibe.label} Songs (${filteredLocalSongs.size})"
                        },
                        icon = Icons.Rounded.Search
                    )
                }
                itemsIndexed(filteredLocalSongs, key = { _, track -> "sr_trk_${track.id}" }) { index, track ->
                    TrackRowItem(
                        track = track,
                        isCurrent = playbackState.currentTrack?.id == track.id,
                        isPlaying = playbackState.isPlaying,
                        onClick = { playbackViewModel.playTracks(filteredLocalSongs, index) },
                        onToggleFavorite = { libraryViewModel.toggleFavorite(track) },
                        onPlayNext = { playbackViewModel.playNext(track) },
                        onAddToQueue = { playbackViewModel.addToQueue(track) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = RexColors.TextSecondary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = RexColors.TextPrimary
        )
    }
}

@Composable
private fun SearchArtistCard(
    artist: ArtistSummary,
    accentColor: androidx.compose.ui.graphics.Color,
    onEnsurePortrait: () -> Unit,
    onClick: () -> Unit
) {
    LaunchedEffect(artist.artist) {
        onEnsurePortrait()
    }
    val env = LocalRexGlassEnv.current
    RexGlassCard(
        tint = searchCardTint(env, accentColor, legacyAlpha = 0.14f, glassWeight = 0.18f),
        contentPadding = PaddingValues(12.dp),
        onClick = onClick,
        modifier = Modifier.width(126.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            RexArtwork(
                artworkUri = artist.artworkUri,
                title = artist.artist,
                size = 76.dp,
                cornerRadius = 38.dp
            )
            Text(
                text = artist.artist,
                style = MaterialTheme.typography.titleSmall,
                color = RexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Text(
                text = "${artist.trackCount} songs • ${artist.albumCount} albums",
                style = MaterialTheme.typography.labelSmall,
                color = RexColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SearchArtistRow(
    artist: ArtistSummary,
    accentColor: androidx.compose.ui.graphics.Color,
    onEnsurePortrait: () -> Unit,
    onClick: () -> Unit
) {
    LaunchedEffect(artist.artist) {
        onEnsurePortrait()
    }
    val env = LocalRexGlassEnv.current
    RexGlassCard(
        tint = searchCardTint(env, accentColor, legacyAlpha = 0.12f, glassWeight = 0.14f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RexArtwork(
                artworkUri = artist.artworkUri,
                title = artist.artist,
                size = 52.dp,
                cornerRadius = 26.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = artist.artist,
                    style = MaterialTheme.typography.titleMedium,
                    color = RexColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Artist • ${artist.trackCount} songs • ${artist.albumCount} albums",
                    style = MaterialTheme.typography.bodySmall,
                    color = RexColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SearchAlbumCard(
    album: AlbumSummary,
    accentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    RexGlassCard(
        tint = searchCardTint(env, accentColor, legacyAlpha = 0.14f, glassWeight = 0.18f),
        contentPadding = PaddingValues(10.dp),
        onClick = onClick,
        modifier = Modifier.width(142.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RexArtwork(
                artworkUri = album.artworkUri,
                title = album.album,
                size = 122.dp,
                cornerRadius = 12.dp
            )
            Text(
                text = album.album,
                style = MaterialTheme.typography.titleSmall,
                color = RexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${album.artist} • ${album.trackCount} tracks",
                style = MaterialTheme.typography.labelSmall,
                color = RexColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SearchAlbumRow(
    album: AlbumSummary,
    accentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    RexGlassCard(
        tint = searchCardTint(env, accentColor, legacyAlpha = 0.12f, glassWeight = 0.14f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RexArtwork(
                artworkUri = album.artworkUri,
                title = album.album,
                size = 52.dp,
                cornerRadius = 12.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = album.album,
                    style = MaterialTheme.typography.titleMedium,
                    color = RexColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append("Album • ${album.artist} • ${album.trackCount} tracks")
                        if (album.year > 0) append(" • ${album.year}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = RexColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SearchPlaylistRow(
    playlist: Playlist,
    accentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    RexGlassCard(
        tint = searchCardTint(env, accentColor, legacyAlpha = 0.12f, glassWeight = 0.14f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RexArtwork(
                artworkUri = playlist.artworkUri,
                title = playlist.name,
                size = 52.dp,
                cornerRadius = 12.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = RexColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val durationLabel = if (playlist.totalDurationMs > 0L) {
                    " • ${formatDurationMs(playlist.totalDurationMs)}"
                } else ""
                Text(
                    text = "Playlist • ${playlist.trackCount} tracks$durationLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = RexColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun OnlineSearchContent(
    onlineMusicViewModel: OnlineMusicViewModel,
    libraryViewModel: LibraryViewModel,
    playbackViewModel: PlaybackViewModel,
    playbackState: com.rexmusic.app.domain.model.PlaybackUiState,
    onBack: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val query by onlineMusicViewModel.searchQuery.collectAsStateWithLifecycle()
    val activeFilter by onlineMusicViewModel.searchFilter.collectAsStateWithLifecycle()
    val bundle by onlineMusicViewModel.searchBundle.collectAsStateWithLifecycle()
    val suggestions by onlineMusicViewModel.searchSuggestions.collectAsStateWithLifecycle()
    val isSearching by onlineMusicViewModel.isSearching.collectAsStateWithLifecycle()
    val searchError by onlineMusicViewModel.searchError.collectAsStateWithLifecycle()
    val likedVideoIds by onlineMusicViewModel.likedVideoIds.collectAsStateWithLifecycle()
    val activeOnlineSource by onlineMusicViewModel.activeOnlineSource.collectAsStateWithLifecycle()
    var selectedVibe by rememberSaveable { mutableStateOf(com.rexmusic.app.domain.library.TrackVibeTag.ALL) }
    val filteredOnlineSongs = androidx.compose.runtime.remember(bundle.songs, selectedVibe) {
        if (selectedVibe == com.rexmusic.app.domain.library.TrackVibeTag.ALL) bundle.songs
        else bundle.songs.filter { com.rexmusic.app.domain.library.TrackVibeClassifier.matchesTag(it, selectedVibe) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RexColors.TextPrimary)
            }
            val searchShape = remember { RoundedCornerShape(18.dp) }
            val searchFieldModifier = if (env.isLiquidGlass) {
                val base = if (env.amoledPureBlack) Color(0xFF070B14) else Color(0xFF0E162A)
                val tintAlpha = if (env.quality == LiquidGlassQuality.FULL_REFRACTION) 0.42f else 0.74f
                Modifier
                    .weight(1f)
                    .adaptiveLiquidGlass(
                        shape = searchShape,
                        tint = base.copy(alpha = tintAlpha),
                        blurRadius = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
                        refractionHeight = RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp,
                        refractionAmount = RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp,
                        isOverlaySurface = false
                    )
            } else {
                Modifier.weight(1f)
            }
            OutlinedTextField(
                value = query,
                onValueChange = { onlineMusicViewModel.updateSearchQuery(it) },
                placeholder = {
                    Text(
                        if (activeOnlineSource == "SPOTIFY") {
                            "Search Spotify & Device Folder..."
                        } else {
                            "Search YouTube Music & Device Folder..."
                        }
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onlineMusicViewModel.updateSearchQuery("") }) {
                            Icon(Icons.Rounded.Close, "Clear")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onlineMusicViewModel.submitSearchNow() }),
                shape = searchShape,
                colors = searchFieldColors(env),
                modifier = searchFieldModifier
            )
        }

        val isSpotifySource = activeOnlineSource == "SPOTIFY"
        val availableFilters = androidx.compose.runtime.remember(isSpotifySource) {
            OnlineSearchFilter.visibleForSource(isSpotifySource)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(availableFilters) { filter ->
                val selected = activeFilter == filter
                FilterChip(
                    selected = selected,
                    onClick = { onlineMusicViewModel.updateSearchFilter(filter) },
                    label = { Text(filter.label) },
                    shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                    colors = searchFilterChipColors(env),
                    border = searchFilterChipBorder(env, selected)
                )
            }
        }

        // Vibe / Energy / Genre Categorization Chips (music-focused views only)
        val showVibeChips = activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.SONGS
        if (showVibeChips) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(com.rexmusic.app.domain.library.TrackVibeTag.entries) { vibe ->
                    val selected = selectedVibe == vibe
                    FilterChip(
                        selected = selected,
                        onClick = {
                            selectedVibe = vibe
                            if (query.isBlank() && vibe != com.rexmusic.app.domain.library.TrackVibeTag.ALL) {
                                onlineMusicViewModel.updateSearchQuery(vibe.searchQuery)
                                onlineMusicViewModel.submitSearchNow()
                            }
                        },
                        label = { Text(vibe.label) },
                        shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                        colors = searchFilterChipColors(env),
                        border = searchFilterChipBorder(env, selected)
                    )
                }
            }
        }

        if (isSearching) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = if (activeOnlineSource == "SPOTIFY") RexColors.EmeraldGlow else env.accentColor
                )
                Text(
                    text = if (activeOnlineSource == "SPOTIFY") "Searching Spotify..." else "Searching YouTube Music...",
                    style = MaterialTheme.typography.labelSmall,
                    color = RexColors.TextSecondary
                )
            }
        }

        if (suggestions.isNotEmpty() && query.isNotBlank()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(suggestions, key = { idx, sug -> "sug_${idx}_$sug" }) { _, suggestion ->
                    val isQuality = env.quality == LiquidGlassQuality.FULL_REFRACTION
                    val chipBase = if (env.amoledPureBlack) Color(0xFF070B14) else Color(0xFF0E162A)
                    SuggestionChip(
                        onClick = {
                            onlineMusicViewModel.updateSearchQuery(suggestion)
                            onlineMusicViewModel.submitSearchNow()
                        },
                        label = { Text(suggestion) },
                        shape = if (env.isLiquidGlass) CircleShape else SuggestionChipDefaults.shape,
                        colors = if (env.isLiquidGlass) {
                            SuggestionChipDefaults.suggestionChipColors(
                                containerColor = chipBase.copy(alpha = if (isQuality) 0.40f else 0.72f),
                                labelColor = RexColors.TextPrimary
                            )
                        } else {
                            SuggestionChipDefaults.suggestionChipColors()
                        },
                        border = if (env.isLiquidGlass) {
                            BorderStroke(0.9.dp, Color.White.copy(alpha = if (isQuality) 0.30f else 0.20f))
                        } else {
                            SuggestionChipDefaults.suggestionChipBorder(enabled = true)
                        }
                    )
                }
            }
        }

        val onlineSearchListState = rememberLazyListState()
        PrefetchVisibleSpotifyTracksEffect(
            tracks = bundle.songs,
            listState = onlineSearchListState,
            keyForIndex = { idx, tr -> "os_s_${tr.videoId}_$idx" },
            scopeKey = "search_${query.trim()}",
            onPrefetch = { visible, scope -> onlineMusicViewModel.prefetchVisibleSpotifyTracks(visible, scope) }
        )

        LazyColumn(
            state = onlineSearchListState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = rexChromeBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!bundle.sourceFallbackNotice.isNullOrBlank()) {
                item(key = "online_search_fallback_notice") {
                    RexGlassCard(tint = searchCardTint(env, RexColors.WarmAmber, legacyAlpha = 0.16f, glassWeight = 0.20f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Searching via Deezer",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.WarmAmber
                            )
                            Text(
                                bundle.sourceFallbackNotice.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary
                            )
                        }
                    }
                }
            }

            if (!searchError.isNullOrBlank()) {
                item(key = "online_search_err") {
                    RexGlassCard(tint = searchCardTint(env, RexColors.CrimsonRose, legacyAlpha = 0.16f, glassWeight = 0.22f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Online search issue", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                            Text(searchError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = RexColors.TextSecondary)
                            Button(
                                onClick = { onlineMusicViewModel.submitSearchNow() },
                                colors = ButtonDefaults.buttonColors(containerColor = env.accentColor)
                            ) {
                                Text("Retry", color = androidx.compose.ui.graphics.Color.White)
                            }
                        }
                    }
                }
            }

            val showDeviceOnly = activeFilter == OnlineSearchFilter.DEVICE_FOLDER
            if (!showDeviceOnly) {
                bundle.topResult?.let { top ->
                    if (activeFilter == OnlineSearchFilter.ALL) {
                        item(key = "os_top") {
                            SearchSectionHeader("Top Result", Icons.Rounded.Search)
                            Spacer(Modifier.height(6.dp))
                            RexGlassCard(
                                tint = searchCardTint(env, env.accentColor, legacyAlpha = 0.16f, glassWeight = 0.20f),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                                onClick = { onlineMusicViewModel.openCatalogCard(top) }
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RexArtwork(
                                        artworkUri = top.artworkUrl,
                                        title = top.title,
                                        size = 64.dp,
                                        cornerRadius = if (top.itemType == OnlineItemType.ARTIST || top.itemType == OnlineItemType.PROFILE) 32.dp else 14.dp
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(top.title, style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val topTypeBadge = when (top.itemType) {
                                            OnlineItemType.ARTIST -> "Artist"
                                            OnlineItemType.ALBUM -> "Album"
                                            OnlineItemType.PLAYLIST -> "Playlist"
                                            OnlineItemType.PODCAST -> "Podcast"
                                            OnlineItemType.EPISODE -> "Episode"
                                            OnlineItemType.AUDIOBOOK -> "Audiobook"
                                            OnlineItemType.PROFILE -> "Profile"
                                            OnlineItemType.VIDEO -> "Video"
                                            OnlineItemType.SONG -> "Song"
                                        }
                                        val topSub = if (top.subtitle.isNotBlank() && !top.subtitle.equals(topTypeBadge, ignoreCase = true)) {
                                            "$topTypeBadge • ${top.subtitle}"
                                        } else {
                                            topTypeBadge
                                        }
                                        Text(topSub, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                if ((activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.SONGS) && filteredOnlineSongs.isNotEmpty()) {
                    item(key = "os_hdr_songs") {
                        SearchSectionHeader(
                            title = if (selectedVibe == com.rexmusic.app.domain.library.TrackVibeTag.ALL) {
                                "Songs (${filteredOnlineSongs.size})"
                            } else {
                                "${selectedVibe.label} Songs (${filteredOnlineSongs.size})"
                            },
                            icon = Icons.Rounded.Search
                        )
                    }
                    itemsIndexed(filteredOnlineSongs, key = { idx, tr -> "os_s_${tr.videoId}_$idx" }) { idx, tr ->
                        OnlineCatalogTrackRow(
                            track = tr,
                            isCurrent = playbackState.currentTrack?.matchesCatalogVideoId(tr.videoId) == true,
                            onClick = { onlineMusicViewModel.playSingleTrackWithRadio(tr) },
                            onPlayNext = { onlineMusicViewModel.enqueueNext(tr) },
                            onAddToQueue = { onlineMusicViewModel.addToQueue(tr) },
                            onDownload = { onlineMusicViewModel.downloadCatalogTrack(tr) },
                            onOpenArtist = tr.artistBrowseId?.let { art ->
                                { onlineMusicViewModel.openArtistDetail(art, fallbackArtworkUrl = tr.artworkUrl, artistNameHint = tr.artist) }
                            } ?: {
                                onlineMusicViewModel.openArtistByName(tr.artist, fallbackArtworkUrl = tr.artworkUrl)
                            },
                            onOpenAlbum = tr.albumBrowseId?.let { alb -> { onlineMusicViewModel.openAlbumDetail(alb) } },
                            isLiked = tr.videoId in likedVideoIds,
                            onToggleLike = { onlineMusicViewModel.toggleOnlineTrackFavorite(tr) }
                        )
                    }
                }

                if ((activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.ARTISTS) && bundle.artists.isNotEmpty()) {
                    item(key = "os_hdr_artists") {
                        SearchSectionHeader("Artists (${bundle.artists.size})", Icons.Rounded.Person)
                    }
                    item(key = "os_row_artists") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(bundle.artists, key = { idx, c -> "os_art_${idx}_${c.browseId ?: c.title}" }) { _, card ->
                                OnlineCatalogCardTile(card = card, onClick = { onlineMusicViewModel.openCatalogCard(card) })
                            }
                        }
                    }
                }

                if ((activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.ALBUMS) && bundle.albums.isNotEmpty()) {
                    item(key = "os_hdr_albums") {
                        SearchSectionHeader("Albums (${bundle.albums.size})", Icons.Rounded.Album)
                    }
                    item(key = "os_row_albums") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(bundle.albums, key = { idx, c -> "os_alb_${idx}_${c.browseId ?: c.title}" }) { _, card ->
                                OnlineCatalogCardTile(card = card, onClick = { onlineMusicViewModel.openCatalogCard(card) })
                            }
                        }
                    }
                }

                if ((activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.PLAYLISTS) && bundle.playlists.isNotEmpty()) {
                    item(key = "os_hdr_playlists") {
                        SearchSectionHeader("Playlists (${bundle.playlists.size})", Icons.AutoMirrored.Rounded.QueueMusic)
                    }
                    item(key = "os_row_playlists") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(bundle.playlists, key = { idx, c -> "os_pl_${idx}_${c.browseId ?: c.title}" }) { _, card ->
                                OnlineCatalogCardTile(card = card, onClick = { onlineMusicViewModel.openCatalogCard(card) })
                            }
                        }
                    }
                }

                if ((activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.PODCASTS) && bundle.podcasts.isNotEmpty()) {
                    item(key = "os_hdr_podcasts") {
                        SearchSectionHeader("Podcasts (${bundle.podcasts.size})", Icons.Rounded.Podcasts)
                    }
                    item(key = "os_row_podcasts") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(bundle.podcasts, key = { idx, c -> "os_pod_${idx}_${c.browseId ?: c.title}" }) { _, card ->
                                OnlineCatalogCardTile(card = card, onClick = { onlineMusicViewModel.openCatalogCard(card) })
                            }
                        }
                    }
                }

                if ((activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.EPISODES) && bundle.episodes.isNotEmpty()) {
                    item(key = "os_hdr_episodes") {
                        SearchSectionHeader("Episodes (${bundle.episodes.size})", Icons.Rounded.Podcasts)
                    }
                    val episodesToShow = if (activeFilter == OnlineSearchFilter.ALL) bundle.episodes.take(6) else bundle.episodes
                    itemsIndexed(episodesToShow, key = { idx, ep -> "os_ep_${ep.videoId}_$idx" }) { _, ep ->
                        OnlineCatalogTrackRow(
                            track = ep,
                            isCurrent = playbackState.currentTrack?.matchesCatalogVideoId(ep.videoId) == true,
                            onClick = { onlineMusicViewModel.playCatalogTracks(listOf(ep), 0) },
                            onPlayNext = { onlineMusicViewModel.enqueueNext(ep) },
                            onAddToQueue = { onlineMusicViewModel.addToQueue(ep) },
                            onDownload = { onlineMusicViewModel.downloadCatalogTrack(ep) },
                            onOpenArtist = ep.showBrowseId?.let { sid ->
                                { onlineMusicViewModel.openPodcastDetail(sid, ep.artworkUrl, ep.artist) }
                            },
                            isLiked = ep.videoId in likedVideoIds,
                            onToggleLike = { onlineMusicViewModel.toggleOnlineTrackFavorite(ep) }
                        )
                    }
                }

                if ((activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.VIDEOS) && bundle.videos.isNotEmpty()) {
                    item(key = "os_hdr_videos") {
                        SearchSectionHeader("Videos (${bundle.videos.size})", Icons.Rounded.OndemandVideo)
                    }
                    val videosToShow = if (activeFilter == OnlineSearchFilter.ALL) bundle.videos.take(6) else bundle.videos
                    itemsIndexed(videosToShow, key = { idx, vid -> "os_vid_${vid.videoId}_$idx" }) { _, vid ->
                        OnlineCatalogTrackRow(
                            track = vid,
                            isCurrent = playbackState.currentTrack?.matchesCatalogVideoId(vid.videoId) == true,
                            onClick = { onlineMusicViewModel.playSingleTrackWithRadio(vid) },
                            onPlayNext = { onlineMusicViewModel.enqueueNext(vid) },
                            onAddToQueue = { onlineMusicViewModel.addToQueue(vid) },
                            onDownload = { onlineMusicViewModel.downloadCatalogTrack(vid) },
                            onOpenArtist = vid.artistBrowseId?.let { art ->
                                { onlineMusicViewModel.openArtistDetail(art, fallbackArtworkUrl = vid.artworkUrl, artistNameHint = vid.artist) }
                            } ?: {
                                onlineMusicViewModel.openArtistByName(vid.artist, fallbackArtworkUrl = vid.artworkUrl)
                            },
                            isLiked = vid.videoId in likedVideoIds,
                            onToggleLike = { onlineMusicViewModel.toggleOnlineTrackFavorite(vid) }
                        )
                    }
                }

                if ((activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.AUDIOBOOKS) && bundle.audiobooks.isNotEmpty()) {
                    item(key = "os_hdr_audiobooks") {
                        SearchSectionHeader("Audiobooks (${bundle.audiobooks.size})", Icons.Rounded.AutoStories)
                    }
                    item(key = "os_row_audiobooks") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(bundle.audiobooks, key = { idx, c -> "os_ab_${idx}_${c.browseId ?: c.title}" }) { _, card ->
                                OnlineCatalogCardTile(card = card, onClick = { onlineMusicViewModel.openCatalogCard(card) })
                            }
                        }
                    }
                }

                if ((activeFilter == OnlineSearchFilter.ALL || activeFilter == OnlineSearchFilter.PROFILES) && bundle.profiles.isNotEmpty()) {
                    item(key = "os_hdr_profiles") {
                        SearchSectionHeader("Profiles (${bundle.profiles.size})", Icons.Rounded.Person)
                    }
                    item(key = "os_row_profiles") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(bundle.profiles, key = { idx, c -> "os_pr_${idx}_${c.browseId ?: c.title}" }) { _, card ->
                                OnlineCatalogCardTile(card = card, onClick = { onlineMusicViewModel.openCatalogCard(card) })
                            }
                        }
                    }
                }
            }

            if ((showDeviceOnly || (activeFilter == OnlineSearchFilter.ALL && query.isNotBlank())) && bundle.localFolderTracks.isNotEmpty()) {
                item(key = "os_hdr_device") {
                    SearchSectionHeader("From Your Device Folder (${bundle.localFolderTracks.size})", Icons.Rounded.Folder)
                }
                itemsIndexed(bundle.localFolderTracks, key = { _, t -> "os_loc_${t.id}" }) { idx, tr ->
                    TrackRowItem(
                        track = tr,
                        isCurrent = playbackState.currentTrack?.id == tr.id,
                        isPlaying = playbackState.isPlaying,
                        onClick = { playbackViewModel.playTracks(bundle.localFolderTracks, idx) },
                        onToggleFavorite = { libraryViewModel.toggleFavorite(tr) },
                        onPlayNext = { playbackViewModel.playNext(tr) },
                        onAddToQueue = { playbackViewModel.addToQueue(tr) }
                    )
                }
            }

            val hasNothing = bundle.isCatalogEmpty && (!showDeviceOnly || bundle.localFolderTracks.isEmpty())
            if (hasNothing && !isSearching && searchError == null) {
                item(key = "os_empty") {
                    RexGlassCard(tint = searchCardTint(env, env.accentColor, legacyAlpha = 0.12f, glassWeight = 0.14f)) {
                        Text(
                            text = if (query.isBlank() && !showDeviceOnly) {
                                if (activeOnlineSource == "SPOTIFY") {
                                    "Search songs, artists, albums, playlists, podcasts, episodes, and audiobooks on Spotify — or tap \"Device Folder\" for local tracks."
                                } else {
                                    "Search songs, videos, podcasts, episodes, artists, albums, playlists, and profiles on YouTube Music — or tap \"Device Folder\" for local tracks."
                                }
                            } else {
                                "No matches found for \"${query.trim()}\"."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

private fun searchCardTint(
    env: RexGlassEnvironment,
    accent: Color,
    legacyAlpha: Float,
    glassWeight: Float
): Color = if (env.isLiquidGlass) {
    val base = if (env.amoledPureBlack) Color(0xFF080D18) else Color(0xFF0E1628)
    accent.copy(alpha = glassWeight).compositeOver(base).copy(alpha = 0.56f)
} else {
    accent.copy(alpha = legacyAlpha)
}

@Composable
private fun searchFieldColors(env: RexGlassEnvironment) = if (env.isLiquidGlass) {
    OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        focusedBorderColor = env.accentColor.copy(alpha = 0.85f),
        unfocusedBorderColor = Color.Transparent,
        focusedTextColor = RexColors.TextPrimary,
        unfocusedTextColor = RexColors.TextPrimary,
        focusedPlaceholderColor = RexColors.TextSecondary,
        unfocusedPlaceholderColor = RexColors.TextSecondary,
        focusedLeadingIconColor = env.accentColor,
        unfocusedLeadingIconColor = RexColors.TextSecondary,
        focusedTrailingIconColor = RexColors.TextPrimary,
        unfocusedTrailingIconColor = RexColors.TextSecondary,
        cursorColor = env.accentColor
    )
} else {
    OutlinedTextFieldDefaults.colors()
}

@Composable
private fun searchFilterChipColors(env: RexGlassEnvironment) = if (env.isLiquidGlass) {
    val base = if (env.amoledPureBlack) Color(0xFF070B14) else Color(0xFF0E162A)
    val isQuality = env.quality == LiquidGlassQuality.FULL_REFRACTION
    FilterChipDefaults.filterChipColors(
        containerColor = base.copy(alpha = if (isQuality) 0.40f else 0.72f),
        labelColor = RexColors.TextPrimary,
        iconColor = RexColors.TextPrimary,
        selectedContainerColor = env.accentColor.copy(alpha = if (isQuality) 0.28f else 0.26f)
            .compositeOver(base)
            .copy(alpha = if (isQuality) 0.54f else 0.82f),
        selectedLabelColor = Color.White,
        selectedLeadingIconColor = Color.White
    )
} else {
    FilterChipDefaults.filterChipColors()
}

@Composable
private fun searchFilterChipBorder(env: RexGlassEnvironment, selected: Boolean): BorderStroke? = if (env.isLiquidGlass) {
    val isQuality = env.quality == LiquidGlassQuality.FULL_REFRACTION
    if (selected) {
        BorderStroke(1.dp, env.accentColor.copy(alpha = if (isQuality) 0.82f else 0.72f))
    } else {
        BorderStroke(0.9.dp, Color.White.copy(alpha = if (isQuality) 0.30f else 0.20f))
    }
} else {
    FilterChipDefaults.filterChipBorder(enabled = true, selected = selected)
}
