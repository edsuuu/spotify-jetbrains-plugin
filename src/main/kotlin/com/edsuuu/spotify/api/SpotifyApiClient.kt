package com.edsuuu.spotify.api

import com.edsuuu.spotify.api.SpotifyResult.Empty
import com.edsuuu.spotify.api.SpotifyResult.Failed
import com.edsuuu.spotify.api.SpotifyResult.Loaded
import com.google.gson.Gson
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

data class ActionResult(val success: Boolean, val error: String? = null) {
    companion object {
        val OK = ActionResult(true)
        fun fail(msg: String) = ActionResult(false, msg)
    }
}

/** O limite do HttpRequest para de contar quando chega o cabeçalho; este vale até o fim do corpo. */
internal fun <T> HttpClient.sendWithin(
    request: HttpRequest, handler: HttpResponse.BodyHandler<T>, timeoutMs: Long = 20_000,
): HttpResponse<T> {
    val exchange = sendAsync(request, handler)
    try {
        return exchange.get(timeoutMs, TimeUnit.MILLISECONDS)
    } finally {
        exchange.cancel(true)
    }
}

/** Um cliente para a IDE inteira: a espera do 429 e a de falha de rede valem para todas as telas. */
@Service(Service.Level.APP)
class SpotifyApiClient(private val auth: SpotifyAuthService = SpotifyAuthService.getInstance()) {

    private val log = logger<SpotifyApiClient>()
    private val gson = Gson()
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .build()
    private val networkBackoff = RetryBackoff(log)

    @Volatile private var rateLimitedUntilMs = 0L

    fun getQueue(): SpotifyResult<QueueResponse> = read("/me/player/queue", QueueResponse::class.java)

    fun getPlaybackState(): SpotifyResult<PlaybackState> =
        read("/me/player?additional_types=track,episode", PlaybackState::class.java)

    fun areSaved(uris: List<String>): SpotifyResult<Map<String, Boolean>> {
        if (uris.isEmpty()) return Loaded(emptyMap())
        val asked = uris.take(MAX_LIBRARY_URIS)
        val query = asked.joinToString(",") { enc(it) }
        return when (val flags = read("/me/library/contains?uris=$query", BooleanArray::class.java)) {
            is Loaded -> Loaded(asked.zip(flags.value.toList()).toMap())
            is Empty -> Empty
            is Failed -> flags
        }
    }

    fun play(): ActionResult = act("PUT", "/me/player/play")
    fun pause(): ActionResult = act("PUT", "/me/player/pause")
    fun next(): ActionResult = act("POST", "/me/player/next")
    fun previous(): ActionResult = act("POST", "/me/player/previous")

    fun setShuffle(on: Boolean): ActionResult =
        act("PUT", "/me/player/shuffle?state=$on")

    fun playTrack(uri: String): ActionResult =
        act("PUT", "/me/player/play", body = gson.toJson(mapOf("uris" to listOf(uri))))

    fun playTrackInContext(trackUri: String, contextUri: String?): ActionResult {
        if (contextUri != null) {
            val body = gson.toJson(
                mapOf("context_uri" to contextUri, "offset" to mapOf("uri" to trackUri))
            )
            val result = act("PUT", "/me/player/play", body = body)
            if (result.success) return result
        }
        return playTrack(trackUri)
    }

    fun setSaved(uri: String, saved: Boolean): ActionResult {
        val method = if (saved) "PUT" else "DELETE"
        return act(method, "/me/library?uris=${enc(uri)}")
    }

    /** Nulo quando a imagem não veio: a capa é opcional e a tela guarda o lugar dela. */
    fun downloadImage(url: String): BufferedImage? = try {
        val request = HttpRequest.newBuilder(URI.create(url)).build()
        val response = http.sendWithin(request, HttpResponse.BodyHandlers.ofByteArray())
        if (response.statusCode() == 200) ImageIO.read(ByteArrayInputStream(response.body())) else null
    } catch (exception: Exception) {
        if (exception is InterruptedException) Thread.currentThread().interrupt()
        log.debug("Capa não baixada", exception)
        null
    }

    private fun act(method: String, path: String, body: String = ""): ActionResult =
        when (val result = send(method, path, body)) {
            is Failed -> ActionResult.fail(result.message)
            else -> ActionResult.OK
        }

    private fun <T> read(path: String, type: Class<T>): SpotifyResult<T> =
        when (val result = send("GET", path)) {
            is Loaded -> runCatching { gson.fromJson(result.value, type) }.getOrNull()?.let { Loaded(it) }
                ?: Failed("O Spotify respondeu algo inesperado.")
            is Empty -> Empty
            is Failed -> result
        }

    /**
     * A espera de falha de rede segura só as leituras, que se repetem sozinhas; o clique da pessoa tenta na hora.
     * O 429 segura tudo.
     */
    private fun send(
        method: String, path: String, body: String? = null, isRetry: Boolean = false,
    ): SpotifyResult<String> {
        val isUserAction = method != "GET"
        if (System.currentTimeMillis() < rateLimitedUntilMs) return Failed(RATE_LIMITED)
        if (!isUserAction) networkBackoff.currentError()?.let { return Failed(it) }

        val token = when (val result = auth.getAccessToken(isUserAction)) {
            is Loaded -> result.value
            is Empty -> return Failed("Conecte sua conta do Spotify nas configurações.")
            is Failed -> return result
        }
        val response = try {
            http.sendWithin(buildRequest(method, path, body, token), HttpResponse.BodyHandlers.ofString())
        } catch (exception: Exception) {
            if (exception is InterruptedException) Thread.currentThread().interrupt()
            networkBackoff.recordFailure(NO_CONNECTION, exception)
            return Failed(NO_CONNECTION)
        }
        if (response.statusCode() == 401) {
            auth.discardAccessToken(token)
            if (!isRetry) return send(method, path, body, isRetry = true)
            networkBackoff.recordFailure(SESSION_EXPIRED)
            return Failed(SESSION_EXPIRED)
        }
        networkBackoff.reset()
        return interpret(response)
    }

    private fun buildRequest(method: String, path: String, body: String?, token: String): HttpRequest {
        val builder = HttpRequest.newBuilder()
            .uri(URI.create(SpotifyUrls.apiBase + path))
            .header("Authorization", "Bearer $token")
        if (method == "GET") return builder.GET().build()
        return builder
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body.orEmpty()))
            .build()
    }

    private fun interpret(response: HttpResponse<String>): SpotifyResult<String> = when (response.statusCode()) {
        in 200..299 -> if (response.body().isNullOrBlank()) Empty else Loaded(response.body())
        403 -> Failed("Ação não permitida (requer Premium ou está restrita).")
        404 -> Failed("Nenhum dispositivo ativo. Abra o Spotify em algum aparelho.")
        429 -> {
            val retryAfter = response.headers().firstValue("Retry-After").orElse("").toLongOrNull() ?: 5L
            rateLimitedUntilMs = System.currentTimeMillis() + retryAfter.coerceIn(1, 86_400) * 1000
            Failed(RATE_LIMITED)
        }
        else -> Failed("Erro do Spotify (${response.statusCode()}).")
    }

    companion object {
        const val NO_CONNECTION = "Sem conexão com o Spotify."
        private const val MAX_LIBRARY_URIS = 40
        private const val RATE_LIMITED = "Muitas requisições — aguarde um instante."
        private const val SESSION_EXPIRED = "Sessão expirada. Reconecte nas configurações."

        fun getInstance(): SpotifyApiClient =
            ApplicationManager.getApplication().getService(SpotifyApiClient::class.java)

        private fun enc(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8)
    }
}
