package dev.soundwave.app.domain

/**
 * Clean UI <-> Backend boundary.
 *
 * Implemented by [dev.soundwave.app.data.RustCatalogRepository] on device and by
 * [dev.soundwave.app.data.DemoCatalogRepository] in previews/unit tests.
 * All calls are suspend: the Rust core talks to api-v2 off the main thread.
 */
interface CatalogRepository {
    /** Stable numeric profile ID for grouping on-device favorites. Never use a display name as a key. */
    val accountId: String? get() = null

    /** Instant disk-cached home snapshot for zero-wait cold starts, if available. */
    suspend fun getCachedHome(): Pair<List<Track>, HomeFeedData>? = null

    /** Drops in-memory catalog caches so the next fetch hits the network. */
    fun invalidateCache() = Unit

    /** Applies to subsequent requests, including prefetch and alternate sources. */
    fun setStreamQuality(quality: StreamQuality) = Unit

    /** Warms the signed CDN stream URL cache for an upcoming track. */
    suspend fun prefetchStreamUrl(trackId: String) = Unit

    /** A provider-authorized excerpt. Never cache or download it as a full track. */
    suspend fun getPreviewUrl(trackId: String): String? = null

    /** Newest first. Null means this source has no separate cloud library (e.g. previews). */
    suspend fun getLikedTracks(): List<Track>? = null

    suspend fun getAllTracks(): List<Track>
    suspend fun getHomeFeed(): HomeFeedData
    suspend fun getTrending(genre: ChartGenre): List<Track> = emptyList()
    suspend fun getFollowingFeed(): List<FeedItem>
    /** Anonymous, paginated public likers. The offset is opaque, not a row number. */
    suspend fun getTrackLikers(trackId: Long, offset: String?): TrackLikersPage = TrackLikersPage(emptySet())
    suspend fun getRecentLikedTrackIds(userId: Long): Set<String> = emptySet()
    /** Null leaves the existing state intact if no authenticated snapshot is available. */
    suspend fun getRepostedTrackIds(): Set<String>? = null
    suspend fun getPlaylists(): List<Playlist>
    suspend fun getArtists(): List<ArtistSummary>
    suspend fun getGenreTiles(): List<GenreTile>
    suspend fun getCommentsForTrack(trackId: String): List<TimedComment>

    suspend fun postComment(trackId: String, body: String, timestampMs: Long): TimedComment? = null

    /** Full artist profile metadata (avatar, followers, city, track count). */
    suspend fun getArtistProfile(artistId: String): ArtistSummary? = null

    /** Owner only. The server, never the submitted draft, supplies the result. */
    suspend fun loadEditableProfile(ownerId: String): EditableProfile = throw UnsupportedOperationException()
    suspend fun saveProfile(original: EditableProfile, change: ProfileChange): EditableProfile = throw UnsupportedOperationException()

    /** Private uploads and reposts are available only to the current account. */
    suspend fun getProfilePosts(): ProfilePosts? = null
    suspend fun getProfileConnections(kind: ProfileConnections): List<ArtistSummary> = emptyList()

    /** Public profile tracks for an artist. */
    suspend fun getArtistTracks(artistId: String): List<Track> = emptyList()

    /** Public playlists owned by an artist. */
    suspend fun getArtistPlaylists(artistId: String): List<Playlist> = emptyList()

    /** Hydrated playlist with complete track list. */
    suspend fun getPlaylist(playlistId: String): Playlist? = null

    /** Related tracks from SoundCloud's recommendation engine for Autoplay Radio. */
    suspend fun getRelatedTracks(trackId: String): List<Track> = emptyList()

    /** Follow/unfollow an artist; returns the server-confirmed state. */
    suspend fun setFollowing(artistId: String, following: Boolean): Boolean = following
    suspend fun getCurrentArtist(): ArtistSummary? = null

    /** Server-side search. The default keeps the demo repository working. */
    suspend fun search(query: String): SearchResults {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return SearchResults(emptyList(), emptyList(), emptyList())
        val tracks = getAllTracks().filter { track ->
            track.title.lowercase().contains(q) ||
                track.artist.lowercase().contains(q) ||
                track.genre.lowercase().contains(q) ||
                track.audioFormat.codec.lowercase().contains(q) ||
                track.tags.any { it.lowercase().contains(q) }
        }
        return SearchResults(tracks, emptyList(), emptyList())
    }

    /** Returns the server-confirmed state, or throws to let the UI revert. */
    suspend fun setLiked(trackId: String, liked: Boolean): Boolean = liked

    /** Returns the server-confirmed state, or throws to let the UI revert. */
    suspend fun setReposted(trackId: String, reposted: Boolean): Boolean = reposted

    /** Signed CDN url for Media3. Null when the track cannot be played. */
    suspend fun getStreamUrl(trackId: String): String? = null
    suspend fun getAlternateStreamUrl(trackId: String, failedUrl: String, isPreview: Boolean): String? = null

    /** Verifies a SoundCloud `oauth_token` and returns the account name. */
    suspend fun login(token: String, refreshToken: String? = null): String? = null

    /** Returns true only for the first successful login on this install. */
    fun consumeLoginGreeting(): Boolean = false

    /** Restores an encrypted session saved by [login]. */
    suspend fun restoreSession(): String? = null

    suspend fun logout() = Unit

    /** Saves the best stream into app storage and returns the final path. */
    suspend fun downloadTrack(trackId: String): String? = null

    /** Tracks with a finished local file, ready for offline playback. */
    suspend fun getDownloads(): List<Track> = emptyList()

    /** Removes a downloaded file from app storage. */
    suspend fun deleteDownload(trackId: String): Boolean = false

    /** Copies downloads into the public Music collection; returns exported count. */
    suspend fun exportDownloads(): Int = 0

    suspend fun createPlaylist(title: String): Playlist? = null
    suspend fun createPlaylistWithTracks(title: String, trackIds: List<String>): Playlist? = createPlaylist(title)
    suspend fun addTrackToPlaylist(playlistId: String, trackId: String): Boolean = false
    suspend fun removeTrackFromPlaylist(playlistId: String, trackId: String): Boolean = false
}
