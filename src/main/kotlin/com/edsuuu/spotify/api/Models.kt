package com.edsuuu.spotify.api

import com.google.gson.annotations.SerializedName

data class Artist(val name: String?)

data class Image(val url: String?, val width: Int?, val height: Int?)

data class Album(val name: String?, val images: List<Image>?)

data class Track(
    val id: String?,
    val uri: String?,
    val name: String?,
    val artists: List<Artist>?,
    val album: Album?,
    @SerializedName("duration_ms") val durationMs: Long?,
) {
    /** Nulo em arquivo local: tem uri, mas o Spotify não o guarda na biblioteca. */
    val libraryUri: String? get() = uri?.takeIf { id != null }

    fun artistNames(): String = artists.orEmpty().mapNotNull { it.name }.joinToString(", ")

    /** A menor imagem que cobre [pixels]; se nenhuma cobrir, a maior que houver. */
    fun imageUrl(pixels: Int): String? {
        val images = album?.images.orEmpty().sortedBy { it.width ?: 0 }
        return (images.firstOrNull { (it.width ?: 0) >= pixels } ?: images.lastOrNull())?.url
    }
}

data class QueueResponse(
    @SerializedName("currently_playing") val currentlyPlaying: Track?,
    val queue: List<Track>?,
)

data class PlayContext(val uri: String?, val type: String?)

data class PlaybackState(
    val item: Track?,
    val context: PlayContext?,
    @SerializedName("progress_ms") val progressMs: Long?,
    @SerializedName("is_playing") val isPlaying: Boolean?,
    @SerializedName("shuffle_state") val shuffleState: Boolean?,
    @SerializedName("smart_shuffle") val smartShuffle: Boolean?,
)

data class TokenResponse(
    @SerializedName("access_token") val accessToken: String?,
    @SerializedName("refresh_token") val refreshToken: String?,
    @SerializedName("expires_in") val expiresIn: Long?,
    @SerializedName("token_type") val tokenType: String?,
    val error: String?,
    @SerializedName("error_description") val errorDescription: String?,
)

sealed interface SpotifyResult<out T> {
    data class Loaded<T>(val value: T) : SpotifyResult<T>
    data object Empty : SpotifyResult<Nothing>
    data class Failed(val message: String) : SpotifyResult<Nothing>
}

data class PlayerState(
    val connected: Boolean = false,
    val playback: PlaybackState? = null,
    val playbackAtMs: Long = 0,
    val queue: List<Track> = emptyList(),
    val saved: Map<String, Boolean> = emptyMap(),
    val error: String? = null,
)
