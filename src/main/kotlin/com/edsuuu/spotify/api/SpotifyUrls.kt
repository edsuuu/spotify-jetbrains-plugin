package com.edsuuu.spotify.api

import java.util.Properties

object SpotifyUrls {
    private val props = Properties().apply {
        SpotifyUrls::class.java.getResourceAsStream("/spotify.properties")?.use { load(it) }
    }

    val apiBase: String get() = url("spotify.api.base.url", "https://api.spotify.com/v1")
    val authorize: String get() = url("spotify.accounts.authorize.url", "https://accounts.spotify.com/authorize")
    val token: String get() = url("spotify.accounts.token.url", "https://accounts.spotify.com/api/token")

    /** A propriedade de sistema de mesmo nome vence, para o teste apontar para um servidor local. */
    private fun url(key: String, default: String): String =
        System.getProperty(key) ?: props.getProperty(key, default)
}
