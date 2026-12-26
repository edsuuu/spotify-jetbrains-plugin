package com.edsuuu.spotify.api

import com.edsuuu.spotify.api.SpotifyResult.Empty
import com.edsuuu.spotify.api.SpotifyResult.Failed
import com.edsuuu.spotify.api.SpotifyResult.Loaded
import com.edsuuu.spotify.settings.SpotifySettings
import com.google.gson.Gson
import com.intellij.credentialStore.ACCESS_TO_KEY_CHAIN_DENIED
import com.intellij.credentialStore.CANNOT_UNLOCK_KEYCHAIN
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.BrowserUtil
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.concurrency.AppExecutorUtil
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Service(Service.Level.APP)
class SpotifyAuthService(private val vaultRetryMs: Long = 120_000) : Disposable {

    private val log = logger<SpotifyAuthService>()
    private val gson = Gson()
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .build()
    private val vaultExecutor = AppExecutorUtil.createBoundedScheduledExecutorService("Spotify Vault", 1)
    private val refreshLock = ReentrantLock()
    private val refreshBackoff = RetryBackoff(log)

    @Volatile private var refreshToken: String? = null
    private var refreshTokenChanged = false
    private var vaultFailures = 0
    private var nextVaultRead: ScheduledFuture<*>? = null
    private var accessToken: String? = null
    private var accessTokenExpiryMs: Long = 0
    private var callbackServer: HttpServer? = null
    private var loginTimeout: ScheduledFuture<*>? = null
    private var finishLogin: ((String) -> Unit)? = null
    private var activeFlow: AtomicBoolean? = null
    private val vaultRead: CompletableFuture<Void> = CompletableFuture.runAsync(::readVault, vaultExecutor)

    fun isConfigured(): Boolean = SpotifySettings.getInstance().clientId.isNotEmpty()

    /** Responde pela memória. Antes de a leitura do cofre dar certo, a resposta é "não". */
    fun isAuthorized(): Boolean = refreshToken != null

    /** Espera só a primeira leitura, tenha dado certo ou não. Nunca chamar na thread de tela. */
    fun awaitVaultRead() {
        vaultRead.join()
    }

    fun onVaultRead(action: () -> Unit) {
        vaultRead.thenRun(action)
    }

    /**
     * Vazio quer dizer sem conta conectada. Pode fazer rede: nunca chamar na thread de tela.
     * Só a renovação espera pela renovação; Conectar e Desconectar usam a outra trava.
     */
    fun getAccessToken(isUserAction: Boolean = false): SpotifyResult<String> {
        awaitVaultRead()
        validAccessToken()?.let { return Loaded(it) }
        return refreshLock.withLock {
            val current = validAccessToken()
            val refresh = refreshToken
            val waitingError = if (isUserAction) null else refreshBackoff.currentError()
            when {
                current != null -> Loaded(current)
                refresh == null -> Empty
                waitingError != null -> Failed(waitingError)
                else -> refreshAccessToken(refresh)
            }
        }
    }

    @Synchronized
    private fun validAccessToken(): String? =
        accessToken?.takeIf { System.currentTimeMillis() < accessTokenExpiryMs - 30_000 }

    @Synchronized
    fun discardAccessToken(rejected: String) {
        if (accessToken == rejected) accessToken = null
    }

    @Synchronized
    fun logout() {
        clearTokens()
        finishLogin?.invoke("Login cancelado.")
    }

    @Synchronized
    fun authorize(onComplete: (Boolean, String) -> Unit) {
        val clientId = SpotifySettings.getInstance().clientId
        if (clientId.isEmpty()) {
            onComplete(false, "Informe o Client ID nas configurações antes de conectar.")
            return
        }
        val redirectUri = SpotifySettings.getInstance().redirectUri
        val redirect = runCatching { URI(redirectUri) }.getOrNull()
        if (redirect == null || redirect.isOpaque || redirect.host == null ||
            !redirect.scheme.equals("http", ignoreCase = true)
        ) {
            onComplete(false, "Redirect URI inválido: $redirectUri")
            return
        }
        val address = loopbackAddress(redirect.host)
        if (address == null) {
            onComplete(
                false,
                "O Redirect URI precisa usar o endereço desta máquina, como ${SpotifySettings.DEFAULT_REDIRECT_URI}",
            )
            return
        }
        val port = if (redirect.port > 0) redirect.port else 80
        val path = redirect.path.orEmpty().ifEmpty { "/" }

        abandonLogin()

        val verifier = PkceUtil.generateCodeVerifier()
        val challenge = PkceUtil.challengeFor(verifier)
        val stateNonce = PkceUtil.generateCodeVerifier()

        val server = try {
            HttpServer.create(InetSocketAddress(address, port), 0)
        } catch (e: Exception) {
            onComplete(false, "Não consegui abrir ${redirect.host}:$port para o login (porta ocupada?): ${e.message}")
            return
        }
        val completed = AtomicBoolean(false)
        activeFlow = completed
        callbackServer = server

        val completeOnce: (Boolean, String) -> Unit = { ok, message ->
            if (completed.compareAndSet(false, true)) {
                AppExecutorUtil.getAppScheduledExecutorService()
                    .schedule({ stopServer(server) }, 1, TimeUnit.SECONDS)
                onComplete(ok, message)
            }
        }
        finishLogin = { message -> completeOnce(false, message) }

        server.createContext(path) { exchange ->
            handleCallback(exchange, clientId, redirectUri, verifier, stateNonce, completed, completeOnce)
        }
        server.executor = AppExecutorUtil.getAppExecutorService()
        server.start()

        loginTimeout = AppExecutorUtil.getAppScheduledExecutorService().schedule({
            completeOnce(false, "Tempo de login esgotado. Tente conectar novamente.")
        }, 3, TimeUnit.MINUTES)

        val authUrl = buildString {
            append(SpotifyUrls.authorize)
            append("?client_id=").append(enc(clientId))
            append("&response_type=code")
            append("&redirect_uri=").append(enc(redirectUri))
            append("&code_challenge_method=S256")
            append("&code_challenge=").append(enc(challenge))
            append("&scope=").append(enc(SCOPES))
            append("&state=").append(enc(stateNonce))
        }
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(authUrl), null)
        }
        BrowserUtil.browse(authUrl)
    }

    private fun handleCallback(
        exchange: HttpExchange,
        clientId: String,
        redirectUri: String,
        verifier: String,
        expectedState: String,
        completed: AtomicBoolean,
        completeOnce: (Boolean, String) -> Unit,
    ) {
        val params = parseQuery(exchange.requestURI)
        if (params["state"] != expectedState || completed.get()) {
            respond(exchange, false, "Requisição ignorada.")
            return
        }
        val error = params["error"]
        val code = params["code"]
        val (ok, message) = when {
            error != null -> false to "Autorização negada: $error"
            code == null -> false to "Nenhum código recebido do Spotify."
            else -> exchangeCodeForToken(clientId, redirectUri, code, verifier, completed)
        }
        try {
            respond(exchange, ok, message)
        } finally {
            completeOnce(ok, message)
        }
    }

    private fun exchangeCodeForToken(
        clientId: String, redirectUri: String, code: String, verifier: String, completed: AtomicBoolean,
    ): Pair<Boolean, String> {
        val form = formEncode(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to redirectUri,
            "client_id" to clientId,
            "code_verifier" to verifier,
        )
        val token = try {
            postToken(form)
        } catch (exception: Exception) {
            log.warn("Falha ao trocar o código pelo token", exception)
            return false to "Não consegui trocar o código pelo token."
        }
        if (token.accessToken == null || token.refreshToken == null) {
            return false to (token.errorDescription ?: token.error ?: "Resposta de token inválida.")
        }
        synchronized(this) {
            // Desconectar ou trocar o Client ID durante a troca do código invalida este login.
            if (completed.get()) return false to "Login cancelado."
            saveTokens(token, token.refreshToken)
        }
        return true to "Conectado ao Spotify com sucesso."
    }

    private fun refreshAccessToken(refresh: String): SpotifyResult<String> {
        val clientId = SpotifySettings.getInstance().clientId
        if (clientId.isEmpty()) return Empty
        val form = formEncode(
            "grant_type" to "refresh_token",
            "refresh_token" to refresh,
            "client_id" to clientId,
        )
        val token = try {
            postToken(form)
        } catch (exception: Exception) {
            if (exception is InterruptedException) Thread.currentThread().interrupt()
            refreshBackoff.recordFailure(SpotifyApiClient.NO_CONNECTION, exception)
            return Failed(SpotifyApiClient.NO_CONNECTION)
        }
        synchronized(this) {
            // A conta pode ter mudado durante a rede: o que chegou é da conta antiga.
            if (refreshToken != refresh) return accessToken?.let { Loaded(it) } ?: Empty
            if (token.accessToken != null) {
                saveTokens(token, token.refreshToken ?: refresh)
                return Loaded(token.accessToken)
            }
        }
        if (token.error == "invalid_grant") return replaceRefusedToken(refresh)
        val error = "O Spotify recusou a renovação do acesso (${token.error ?: "sem motivo"}). Confira o Client ID."
        refreshBackoff.recordFailure(error)
        return Failed(error)
    }

    /**
     * Outra IDE aberta usa o mesmo cofre e pode ter trocado o token antes: só desconecta se não houver outro lá.
     * Sem conseguir ler o cofre, nada é apagado dele.
     */
    private fun replaceRefusedToken(refused: String): SpotifyResult<String> {
        val read = CompletableFuture.supplyAsync({ runCatching(::storedRefreshToken) }, vaultExecutor).join()
        val replacement = synchronized(this) {
            if (refreshToken != refused) return accessToken?.let { Loaded(it) } ?: Empty
            val stored = read.getOrElse { failure ->
                refreshToken = null
                accessToken = null
                refreshTokenChanged = false
                scheduleVaultRead(failure)
                return Empty
            }
            if (stored == null || stored == refused) {
                log.warn("O Spotify não aceita mais o acesso salvo; é preciso conectar de novo")
                clearTokens()
                return Empty
            }
            refreshToken = stored
            stored
        }
        return refreshAccessToken(replacement)
    }

    private fun postToken(form: String): TokenResponse {
        val request = HttpRequest.newBuilder()
            .uri(URI.create(SpotifyUrls.token))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build()
        val response = http.sendWithin(request, HttpResponse.BodyHandlers.ofString())
        return gson.fromJson(response.body(), TokenResponse::class.java)
            ?: throw IOException("Resposta de token vazia (${response.statusCode()})")
    }

    @Synchronized
    private fun stopServer(server: HttpServer) {
        runCatching { server.stop(0) }
        if (callbackServer !== server) return
        loginTimeout?.cancel(false)
        callbackServer = null
        finishLogin = null
    }

    @Synchronized
    private fun abandonLogin() {
        activeFlow?.set(true)
        callbackServer?.let { stopServer(it) }
    }

    @Synchronized
    private fun saveTokens(token: TokenResponse, refresh: String) {
        accessToken = token.accessToken
        accessTokenExpiryMs = System.currentTimeMillis() + (token.expiresIn ?: 3600) * 1000
        refreshBackoff.reset()
        if (refresh != refreshToken) storeRefreshToken(refresh)
    }

    @Synchronized
    private fun clearTokens() {
        accessToken = null
        refreshBackoff.reset()
        storeRefreshToken(null)
    }

    private fun credentialAttributes(): CredentialAttributes =
        CredentialAttributes(generateServiceName("Spotify Player", "refresh-token"))

    /** Cofre bloqueado ou acesso negado não chega como exceção: a plataforma devolve uma credencial marcada. */
    private fun storedRefreshToken(): String? {
        val credentials = PasswordSafe.instance.get(credentialAttributes())
        if (credentials == ACCESS_TO_KEY_CHAIN_DENIED || credentials == CANNOT_UNLOCK_KEYCHAIN) {
            throw IOException("Cofre de senhas bloqueado ou com acesso negado")
        }
        return credentials?.getPasswordAsString()?.takeIf { it.isNotEmpty() }
    }

    private fun readVault() {
        if (synchronized(this) { refreshTokenChanged }) return
        val read = runCatching(::storedRefreshToken)
        synchronized(this) {
            // Um login ou um Desconectar durante a leitura vale mais do que ela.
            if (refreshTokenChanged) return
            read.onSuccess {
                refreshToken = it
                vaultFailures = 0
            }.onFailure(::scheduleVaultRead)
        }
    }

    /**
     * Espera de 2, 4, 8, 16 e 32 minutos. A plataforma repete a negativa da pessoa por um minuto, contado da última
     * leitura: uma espera menor nunca sairia dela, e cada leitura fora dela pode abrir o pedido de senha do sistema.
     */
    private fun scheduleVaultRead(failure: Throwable) {
        log.warn("Não consegui ler o cofre de senhas", failure)
        nextVaultRead?.cancel(false)
        nextVaultRead = vaultExecutor.schedule(
            ::readVault, vaultRetryMs shl vaultFailures.coerceAtMost(4), TimeUnit.MILLISECONDS,
        )
        vaultFailures++
    }

    /** Vale na memória na hora; o cofre é gravado em ordem, fora da thread de tela. */
    private fun storeRefreshToken(value: String?) {
        refreshToken = value
        refreshTokenChanged = true
        val credentials = value?.let { Credentials("spotify", it) }
        vaultExecutor.execute { PasswordSafe.instance.set(credentialAttributes(), credentials) }
    }

    private fun respond(exchange: HttpExchange, ok: Boolean, message: String) {
        val bytes = callbackPage(ok, message).toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    /** Cores do editor da IDE, claro e escuro. A barra é a de progresso: cheia no sucesso, parada no meio no erro. */
    private fun callbackPage(ok: Boolean, message: String): String {
        val title = if (ok) "Tudo certo" else "Login não concluído"
        val nextStep =
            if (ok) "Você já pode fechar esta aba e voltar à sua IDE."
            else "Volte à sua IDE e clique em Conectar ao Spotify para tentar de novo."
        return """
            <!doctype html>
            <html lang="pt-BR">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <meta name="color-scheme" content="light dark">
            <title>$title - Spotify Player</title>
            <style>
            :root { color-scheme: light dark; --page: #f7f8fa; --text: #1e1f22; --muted: #5a5d6b; --track: #d3d5db;
              --ok: #117a37; --error: #b3261e; }
            @media (prefers-color-scheme: dark) {
              :root { --page: #1e1f22; --text: #dfe1e5; --muted: #a8adbd; --track: #43454a; --ok: #1db954; --error: #f2837a; }
            }
            * { box-sizing: border-box; margin: 0; }
            body { min-height: 100vh; display: flex; flex-direction: column; justify-content: center;
              background: var(--page); color: var(--text); overflow-wrap: anywhere;
              font: clamp(1.125rem, 1rem + .6vw, 1.625rem)/1.5 system-ui, "Segoe UI", sans-serif; }
            .bar { height: clamp(6px, .6vw, 10px); background: var(--track); }
            .bar::before { content: ""; display: block; height: 100%; }
            .ok::before { width: 100%; background: var(--ok); }
            .error::before { width: 38%; background: var(--error); }
            main { width: 100%; max-width: 72rem; margin: 0 auto; padding: clamp(2rem, 5vw, 4.5rem) clamp(1.25rem, 5vw, 4rem); }
            h1 { font-size: clamp(2.25rem, 1.25rem + 5vw, 6rem); line-height: 1.05; letter-spacing: -.02em; text-wrap: balance; }
            p { max-width: 38em; margin-top: 1em; }
            p + p { margin-top: .5em; color: var(--muted); }
            </style>
            </head>
            <body>
            <div class="bar ${if (ok) "ok" else "error"}" aria-hidden="true"></div>
            <main>
            <h1>$title</h1>
            <p>${StringUtil.escapeXmlEntities(message)}</p>
            <p>$nextStep</p>
            </main>
            </body>
            </html>
        """.trimIndent()
    }

    @Synchronized
    override fun dispose() {
        nextVaultRead?.cancel(false)
        abandonLogin()
    }

    companion object {
        private const val SCOPES =
            "user-read-playback-state user-modify-playback-state " +
                "user-read-currently-playing user-library-read user-library-modify"

        fun getInstance(): SpotifyAuthService =
            ApplicationManager.getApplication().getService(SpotifyAuthService::class.java)

        /** Só IP literal: resolver nome faria rede e poderia abrir a porta para fora desta máquina. */
        private fun loopbackAddress(host: String): InetAddress? {
            val isLiteral = host.startsWith("[") || host.all { it.isDigit() || it == '.' }
            if (!isLiteral) return null
            return runCatching { InetAddress.getByName(host) }.getOrNull()?.takeIf { it.isLoopbackAddress }
        }

        private fun enc(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8)

        private fun formEncode(vararg pairs: Pair<String, String>): String =
            pairs.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }

        private fun parseQuery(uri: URI): Map<String, String> =
            uri.rawQuery?.split("&")?.mapNotNull {
                val i = it.indexOf('='); if (i < 0) null else
                    java.net.URLDecoder.decode(it.substring(0, i), StandardCharsets.UTF_8) to
                        java.net.URLDecoder.decode(it.substring(i + 1), StandardCharsets.UTF_8)
            }?.toMap().orEmpty()
    }
}
