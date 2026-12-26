package com.edsuuu.spotify

import com.edsuuu.spotify.api.PlayerState
import com.edsuuu.spotify.api.RetryBackoff
import com.edsuuu.spotify.api.SpotifyApiClient
import com.edsuuu.spotify.api.SpotifyAuthService
import com.edsuuu.spotify.api.SpotifyPlayerService
import com.edsuuu.spotify.api.SpotifyResult
import com.edsuuu.spotify.api.sendWithin
import com.edsuuu.spotify.settings.SpotifyConfigurable
import com.edsuuu.spotify.settings.SpotifySettings
import com.edsuuu.spotify.ui.SpotifyPanel
import com.intellij.credentialStore.ACCESS_TO_KEY_CHAIN_DENIED
import com.intellij.credentialStore.CANNOT_UNLOCK_KEYCHAIN
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.ide.browsers.BrowserLauncher
import com.intellij.ide.browsers.WebBrowser
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.UIUtil
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPasswordField
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.SwingUtilities

/** Rede de verdade contra um servidor local; nenhuma chamada sai da máquina e nenhum cofre real é tocado. */
class SpotifyNetworkTest : BasePlatformTestCase() {

    private class Reply(val status: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

    private class FakeVault(@Volatile var refreshToken: String?) : PasswordSafe() {
        val reads = AtomicInteger()
        @Volatile var touchedUiThread = false
        @Volatile var lockedAnswer: (() -> Credentials)? = null

        override var isRememberPasswordByDefault = true
        override val isMemoryOnly = true

        override fun get(attributes: CredentialAttributes): Credentials? {
            touchedUiThread = touchedUiThread || SwingUtilities.isEventDispatchThread()
            reads.incrementAndGet()
            lockedAnswer?.let { return it() }
            return refreshToken?.let { Credentials("spotify", it) }
        }

        override fun set(attributes: CredentialAttributes, credentials: Credentials?) {
            touchedUiThread = touchedUiThread || SwingUtilities.isEventDispatchThread()
            refreshToken = credentials?.getPasswordAsString()
        }

        override fun set(attributes: CredentialAttributes, credentials: Credentials?, memoryOnly: Boolean) =
            set(attributes, credentials)

        override fun isPasswordStoredOnlyInMemory(attributes: CredentialAttributes, credentials: Credentials) = true
    }

    private class FakeBrowser : BrowserLauncher() {
        val opened = CompletableFuture<String>()

        override fun open(url: String) = Unit
        override fun browse(file: File) = Unit
        override fun browse(file: Path) = Unit
        override fun browse(url: String, browser: WebBrowser?, project: Project?) {
            opened.complete(url)
        }
    }

    private val vault = FakeVault("refresh-1")
    private val replies = ConcurrentHashMap<String, (String) -> Reply>()
    private val hits = ConcurrentHashMap<String, AtomicInteger>()
    private val requestLines = CopyOnWriteArrayList<String>()
    private lateinit var server: HttpServer
    private lateinit var auth: SpotifyAuthService
    private lateinit var api: SpotifyApiClient

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            hits.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
            requestLines += "${exchange.requestMethod} ${exchange.requestURI}"
            val sent = exchange.requestBody.readBytes().decodeToString()
            val authorization = exchange.requestHeaders.getFirst("Authorization").orEmpty()
            val reply = replies[path]?.invoke(sent.ifEmpty { authorization }) ?: Reply(404)
            reply.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            val bytes = reply.body.toByteArray()
            exchange.sendResponseHeaders(reply.status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val base = "http://127.0.0.1:${server.address.port}"
        System.setProperty(API_PROPERTY, base)
        System.setProperty(TOKEN_PROPERTY, base + TOKEN)
        SpotifySettings.getInstance().clientId = "client-a"
        ApplicationManager.getApplication().replaceService(PasswordSafe::class.java, vault, testRootDisposable)
        replies[TOKEN] = { token("access-1") }
        auth = SpotifyAuthService()
        Disposer.register(testRootDisposable, auth)
        api = SpotifyApiClient(auth)
    }

    override fun tearDown() {
        try {
            server.stop(0)
            System.clearProperty(API_PROPERTY)
            System.clearProperty(TOKEN_PROPERTY)
            SpotifySettings.getInstance().clientId = ""
            SpotifySettings.getInstance().redirectUri = ""
        } finally {
            super.tearDown()
        }
    }

    fun `test 204 means nothing playing`() {
        replies[PLAYER] = { Reply(204) }

        assertEquals(SpotifyResult.Empty, api.getPlaybackState())
    }

    fun `test server error is a failure and not nothing playing`() {
        replies[PLAYER] = { Reply(502) }

        assertInstanceOf(api.getPlaybackState(), SpotifyResult.Failed::class.java)
    }

    fun `test connection error keeps the last good state`() {
        replies[PLAYER] = { playing("Faixa de teste") }
        val states = CopyOnWriteArrayList<PlayerState>()
        val player = SpotifyPlayerService(auth, api)
        player.subscribe(testRootDisposable, isPanel = true) { states += it }
        waitFor("primeira faixa") { states.any { it.playback != null } }

        System.setProperty(API_PROPERTY, "http://127.0.0.1:1")
        waitFor("falha de rede") { states.last().error != null }

        assertEquals("Sem conexão com o Spotify.", states.last().error)
        assertEquals("Faixa de teste", states.last().playback?.item?.name)
        assertTrue(states.last().connected)
    }

    fun `test network failure waits before the next read but not before a user action`() {
        replies[TOKEN] = { Reply(500, "<html>fora do ar</html>") }

        repeat(3) { assertInstanceOf(api.getPlaybackState(), SpotifyResult.Failed::class.java) }
        assertEquals(1, hitsOf(TOKEN))

        assertFalse(api.next().success)
        assertEquals(2, hitsOf(TOKEN))
    }

    fun `test 401 renews the access token once`() {
        val accessTokens = AtomicInteger()
        replies[TOKEN] = { token("access-${accessTokens.incrementAndGet()}") }
        replies[PLAYER] = { sent -> if (sent == "Bearer access-2") playing("Faixa de teste") else Reply(401) }

        assertInstanceOf(api.getPlaybackState(), SpotifyResult.Loaded::class.java)
        assertEquals("a primeira renovação e mais uma depois do 401", 2, hitsOf(TOKEN))
        assertEquals(2, hitsOf(PLAYER))
    }

    fun `test 401 that persists does not loop`() {
        replies[PLAYER] = { Reply(401) }

        repeat(3) {
            assertEquals(
                SpotifyResult.Failed("Sessão expirada. Reconecte nas configurações."), api.getPlaybackState(),
            )
        }
        assertEquals(2, hitsOf(PLAYER))
    }

    fun `test 429 holds every call until Retry-After`() {
        replies[PLAYER] = { Reply(429, headers = mapOf("Retry-After" to "2")) }
        replies[QUEUE] = { Reply(200, """{"queue":[]}""") }
        replies[NEXT] = { Reply(204) }
        api.getPlaybackState()
        val limitedAt = System.nanoTime()

        assertInstanceOf(api.getQueue(), SpotifyResult.Failed::class.java)
        assertEquals("Muitas requisições — aguarde um instante.", api.next().error)
        assertEquals(0, hitsOf(QUEUE) + hitsOf(NEXT))

        waitFor("fim da espera") { api.getQueue() is SpotifyResult.Loaded }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - limitedAt) >= 1_900)
        assertTrue(api.next().success)
    }

    fun `test favorites use the library routes with uris`() {
        replies[LIBRARY] = { Reply(200) }
        replies[CONTAINS] = { Reply(200, "[true,false]") }

        assertTrue(api.setSaved("spotify:track:a", true).success)
        assertTrue(api.setSaved("spotify:track:a", false).success)
        assertEquals(
            SpotifyResult.Loaded(mapOf("spotify:track:a" to true, "spotify:episode:b" to false)),
            api.areSaved(listOf("spotify:track:a", "spotify:episode:b")),
        )

        assertEquals(
            listOf(
                "PUT /me/library?uris=spotify%3Atrack%3Aa",
                "DELETE /me/library?uris=spotify%3Atrack%3Aa",
                "GET /me/library/contains?uris=spotify%3Atrack%3Aa,spotify%3Aepisode%3Ab",
            ),
            requestLines.filter { LIBRARY in it },
        )
    }

    fun `test invalid_grant forgets the refresh token`() {
        replies[TOKEN] = { Reply(400, """{"error":"invalid_grant"}""") }

        assertEquals(
            SpotifyResult.Failed("Conecte sua conta do Spotify nas configurações."), api.getPlaybackState(),
        )
        assertFalse(auth.isAuthorized())
        waitFor("cofre vazio") { vault.refreshToken == null }
        api.getPlaybackState()
        assertEquals(1, hitsOf(TOKEN))
    }

    fun `test invalid_grant adopts the token another ide stored`() {
        replies[PLAYER] = { Reply(204) }
        replies[TOKEN] = { sent ->
            if (sent.contains("refresh_token=refresh-1")) Reply(400, """{"error":"invalid_grant"}""")
            else token("access-1")
        }
        auth.awaitVaultRead()
        vault.refreshToken = "refresh-2"

        assertEquals(SpotifyResult.Empty, api.getPlaybackState())
        assertTrue(auth.isAuthorized())
        assertEquals("refresh-2", vault.refreshToken)
        assertEquals(2, hitsOf(TOKEN))
    }

    fun `test vault is read once and never on the ui thread`() {
        replies[PLAYER] = { Reply(204) }
        replies[TOKEN] = { token("access-1", refresh = "refresh-2") }
        repeat(3) { api.getPlaybackState() }
        waitFor("refresh token novo no cofre") { vault.refreshToken == "refresh-2" }
        SwingUtilities.invokeAndWait {
            assertTrue(auth.isAuthorized())
            auth.logout()
        }
        waitFor("cofre vazio") { vault.refreshToken == null }

        assertEquals(1, vault.reads.get())
        assertFalse(vault.touchedUiThread)
    }

    fun `test locked vault is read again until it opens`() {
        val lockedAnswers = listOf<() -> Credentials>(
            { ACCESS_TO_KEY_CHAIN_DENIED }, { CANNOT_UNLOCK_KEYCHAIN }, { throw IllegalStateException("cofre fora do ar") },
        )
        for (lockedAnswer in lockedAnswers) {
            val readAt = CopyOnWriteArrayList<Long>()
            vault.lockedAnswer = {
                readAt += System.nanoTime()
                lockedAnswer()
            }
            val locked = authWithShortRetry()
            waitFor("três leituras") { readAt.size >= 3 }
            assertFalse(locked.isAuthorized())
            val waits = readAt.zipWithNext { first, second -> TimeUnit.NANOSECONDS.toMillis(second - first) }
            assertTrue("a espera cresce: $waits", waits[0] >= 190 && waits[1] >= 390)

            vault.lockedAnswer = null
            waitFor("conta de volta") { locked.isAuthorized() }
        }
        assertEquals("refresh-1", vault.refreshToken)
        assertFalse(vault.touchedUiThread)
    }

    fun `test empty vault is not read again`() {
        vault.refreshToken = null
        val readsBefore = vault.reads.get()
        val empty = authWithShortRetry()
        Thread.sleep(600)

        assertFalse(empty.isAuthorized())
        assertEquals(1, vault.reads.get() - readsBefore)
    }

    fun `test login while the vault is locked wins over the next read`() {
        vault.lockedAnswer = { CANNOT_UNLOCK_KEYCHAIN }
        auth = authWithShortRetry()
        val (state, _) = startLogin()
        replies[TOKEN] = { token("access-1", refresh = "refresh-novo") }
        httpGet("$redirectUri?state=$state&code=codigo")
        vault.lockedAnswer = null
        val readsBefore = vault.reads.get()
        Thread.sleep(1_000)

        assertTrue(auth.isAuthorized())
        assertEquals("refresh-novo", vault.refreshToken)
        assertEquals("com conta nova não há o que ler", readsBefore, vault.reads.get())
    }

    fun `test logout during a repeated vault read does not bring the account back`() {
        vault.lockedAnswer = { CANNOT_UNLOCK_KEYCHAIN }
        val locked = authWithShortRetry()
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        vault.lockedAnswer = {
            reading.countDown()
            release.await(20, TimeUnit.SECONDS)
            Credentials("spotify", "refresh-1")
        }
        try {
            assertTrue(reading.await(10, TimeUnit.SECONDS))
            CompletableFuture.runAsync { locked.logout() }.get(5, TimeUnit.SECONDS)
        } finally {
            release.countDown()
        }

        waitFor("cofre vazio") { vault.refreshToken == null }
        assertFalse(locked.isAuthorized())
    }

    fun `test invalid_grant with a locked vault keeps the token another ide stored`() {
        replies[PLAYER] = { Reply(204) }
        replies[TOKEN] = { sent ->
            if (sent.contains("refresh_token=refresh-1")) Reply(400, """{"error":"invalid_grant"}""")
            else token("access-1")
        }
        val shared = authWithShortRetry()
        val sharedApi = SpotifyApiClient(shared)
        vault.refreshToken = "refresh-2"
        vault.lockedAnswer = { ACCESS_TO_KEY_CHAIN_DENIED }

        assertInstanceOf(sharedApi.getPlaybackState(), SpotifyResult.Failed::class.java)
        assertFalse(shared.isAuthorized())

        vault.lockedAnswer = null
        waitFor("conta de volta") { shared.isAuthorized() }
        assertEquals("refresh-2", vault.refreshToken)
        assertEquals(SpotifyResult.Empty, sharedApi.getPlaybackState())
    }

    fun `test logout does not wait for a renewal and wins over it`() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        replies[TOKEN] = {
            arrived.countDown()
            release.await(20, TimeUnit.SECONDS)
            token("access-1", refresh = "refresh-2")
        }
        val renewal = CompletableFuture.supplyAsync { auth.getAccessToken() }
        try {
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            CompletableFuture.runAsync { auth.logout() }.get(5, TimeUnit.SECONDS)
        } finally {
            release.countDown()
        }

        assertEquals(SpotifyResult.Empty, renewal.get(10, TimeUnit.SECONDS))
        assertFalse(auth.isAuthorized())
        waitFor("cofre vazio") { vault.refreshToken == null }
    }

    fun `test two subscribers share one request per cycle`() {
        val bothSubscribed = CountDownLatch(1)
        replies[PLAYER] = {
            bothSubscribed.await(10, TimeUnit.SECONDS)
            playing("Faixa de teste")
        }
        replies[QUEUE] = { Reply(200, """{"queue":[]}""") }
        replies[CONTAINS] = { Reply(200, "[true]") }
        val player = SpotifyPlayerService(auth, api)
        val projects = Disposer.newDisposable(testRootDisposable, "projetos")
        val first = CopyOnWriteArrayList<PlayerState>()
        val second = CopyOnWriteArrayList<PlayerState>()
        player.subscribe(projects, isPanel = true) { if (it.playback != null) first += it }
        player.subscribe(projects, isPanel = true) { if (it.playback != null) second += it }
        bothSubscribed.countDown()

        waitFor("quatro ciclos") { cyclesOf(first) >= 4 && cyclesOf(second) >= 4 }
        Disposer.dispose(projects)
        Thread.sleep(1_500)
        val requests = hitsOf(PLAYER)
        assertTrue("$requests requisições", requests in cyclesOf(first)..cyclesOf(first) + 1)
        assertEquals(cyclesOf(first), cyclesOf(second))
        assertEquals("fila a cada três ciclos", 2, hitsOf(QUEUE))
        assertTrue(first.last().saved.getValue("spotify:track:track-1"))

        Thread.sleep(1_500)
        assertEquals("sem assinante não há requisição", requests, hitsOf(PLAYER))
    }

    fun `test favorite changed during the query is not undone by its answer`() {
        val asked = CountDownLatch(1)
        val release = CountDownLatch(1)
        replies[PLAYER] = { playing("Faixa de teste") }
        replies[QUEUE] = { Reply(200, """{"queue":[{"id":"track-2","uri":"spotify:track:track-2","name":"Outra"}]}""") }
        replies[LIBRARY] = { Reply(200) }
        replies[CONTAINS] = {
            asked.countDown()
            release.await(20, TimeUnit.SECONDS)
            Reply(200, "[false,false]")
        }
        val states = CopyOnWriteArrayList<PlayerState>()
        val player = SpotifyPlayerService(auth, api)
        player.subscribe(testRootDisposable, isPanel = true) { states += it }
        try {
            assertTrue(asked.await(10, TimeUnit.SECONDS))
            assertTrue(player.setSaved("spotify:track:track-1", true).success)
        } finally {
            release.countDown()
        }

        waitFor("fila") { states.any { it.queue.isNotEmpty() } }
        assertEquals(true, states.first { it.queue.isNotEmpty() }.saved["spotify:track:track-1"])
        waitFor("a consulta seguinte volta a valer") { states.last().saved["spotify:track:track-1"] == false }
    }

    fun `test widget alone does not ask for the queue`() {
        replies[PLAYER] = { playing("Faixa de teste") }
        val states = CopyOnWriteArrayList<PlayerState>()
        SpotifyPlayerService(auth, api).subscribe(testRootDisposable, isPanel = false) { states += it }
        waitFor("faixa") { states.last().playback != null }
        Thread.sleep(2_500)

        assertEquals("ciclo de 5 s", 1, hitsOf(PLAYER))
        assertEquals(0, hitsOf(QUEUE))
    }

    fun `test redirect host outside loopback is refused`() {
        val browser = replaceBrowser()
        for (host in listOf("192.0.2.10", "0.0.0.0", "example.com", "localhost", "127.0.0.1.example.com")) {
            SpotifySettings.getInstance().redirectUri = "http://$host:8888/callback"
            val answer = CompletableFuture<String>()
            auth.authorize { success, message -> answer.complete("$success $message") }

            val message = answer.get(1, TimeUnit.SECONDS)
            assertTrue(message, message.startsWith("false O Redirect URI precisa usar o endereço desta máquina"))
        }
        assertFalse(browser.opened.isDone)
    }

    fun `test login exchanges the code and stores the refresh token`() {
        val (state, answer) = startLogin()
        replies[TOKEN] = { sent ->
            assertTrue(sent, sent.contains("code=codigo") && sent.contains("client_id=client-a"))
            token("access-1", refresh = "refresh-novo")
        }

        val page = httpGet("$redirectUri?state=$state&code=codigo")

        savePage("callback-ok", page)
        assertTrue(page, page.contains("Conectado ao Spotify com sucesso."))
        assertEquals("true Conectado ao Spotify com sucesso.", answer.get(5, TimeUnit.SECONDS))
        assertTrue(auth.isAuthorized())
        waitFor("refresh token no cofre") { vault.refreshToken == "refresh-novo" }
    }

    fun `test callback page escapes the error from the url`() {
        val (state, _) = startLogin()

        val page = httpGet("$redirectUri?state=$state&error=%3Cscript%3Ealert(1)%3C%2Fscript%3E")

        savePage("callback-erro", page)
        assertFalse(page, page.contains("<script>"))
        assertTrue(page, page.contains("&lt;script&gt;"))
    }

    fun `test logout cancels a login in progress`() {
        val (state, answer) = startLogin()

        auth.logout()

        assertEquals("false Login cancelado.", answer.get(5, TimeUnit.SECONDS))
        runCatching { httpGet("$redirectUri?state=$state&code=codigo") }
        assertFalse(auth.isAuthorized())
        assertEquals(0, hitsOf(TOKEN))
    }

    fun `test dispose closes the callback server`() {
        startLogin()

        Disposer.dispose(auth)

        assertTrue(runCatching { httpGet(redirectUri) }.isFailure)
    }

    fun `test changing the client id disconnects`() {
        replaceAuth()
        auth.awaitVaultRead()
        SwingUtilities.invokeAndWait {
            val configurable = SpotifyConfigurable()
            val form = configurable.createComponent()
            configurable.apply()
            assertTrue("aplicar sem trocar mantém a conta", auth.isAuthorized())

            UIUtil.findComponentOfType(form, JPasswordField::class.java)!!.text = "client-b"
            configurable.apply()
        }

        assertFalse(auth.isAuthorized())
        assertEquals("client-b", SpotifySettings.getInstance().clientId)
        waitFor("cofre vazio") { vault.refreshToken == null }
    }

    fun `test empty redirect uri goes back to the default and leaves nothing to apply`() {
        replaceAuth()
        val configurable = SpotifyConfigurable()
        SwingUtilities.invokeAndWait {
            val form = configurable.createComponent()
            val redirectField = UIUtil.findComponentsOfType(form, JTextField::class.java).single { it !is JPasswordField }
            redirectField.text = ""
            assertTrue(configurable.isModified)
            configurable.apply()

            assertFalse(configurable.isModified)
            assertEquals(SpotifySettings.DEFAULT_REDIRECT_URI, redirectField.text)
            configurable.disposeUIResources()
        }
    }

    fun `test connect can be clicked again and nothing changes after the settings close`() {
        replaceAuth()
        auth.awaitVaultRead()
        val browser = replaceBrowser()
        val port = ServerSocket(0).use { it.localPort }
        SpotifySettings.getInstance().redirectUri = "http://127.0.0.1:$port/callback"
        val configurable = SpotifyConfigurable()
        lateinit var form: JComponent
        SwingUtilities.invokeAndWait { form = configurable.createComponent() }
        SwingUtilities.invokeAndWait {
            val connect = UIUtil.findComponentsOfType(form, JButton::class.java).single { it.text == "Conectar ao Spotify" }
            connect.doClick()
            assertTrue(connect.isEnabled)
            connect.doClick()
        }
        browser.opened.get(5, TimeUnit.SECONDS)
        val status = UIUtil.findComponentOfType(form, JTextArea::class.java)!!
        SwingUtilities.invokeAndWait { assertTrue(status.text, status.text.startsWith("Abrindo o navegador")) }

        SwingUtilities.invokeAndWait { configurable.disposeUIResources() }
        auth.logout()
        SwingUtilities.invokeAndWait { assertTrue(status.text, status.text.startsWith("Abrindo o navegador")) }
    }

    fun `test a body that never ends does not hold the thread`() {
        val release = CountDownLatch(1)
        server.createContext("/preso") { exchange ->
            exchange.sendResponseHeaders(200, 10)
            exchange.responseBody.flush()
            release.await(20, TimeUnit.SECONDS)
            exchange.close()
        }
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${server.address.port}/preso")).build()
        try {
            assertThrows(TimeoutException::class.java) {
                HttpClient.newHttpClient().sendWithin(request, HttpResponse.BodyHandlers.ofString(), timeoutMs = 500)
            }
        } finally {
            release.countDown()
        }
    }

    fun `test platform creates the services and the panel`() {
        assertNotSame(auth, SpotifyAuthService.getInstance())
        replaceAuth()
        SwingUtilities.invokeAndWait {
            Disposer.register(testRootDisposable, SpotifyPanel(project))
        }

        assertSame(SpotifyPlayerService.getInstance(), SpotifyPlayerService.getInstance())
        assertSame(SpotifyApiClient.getInstance(), SpotifyApiClient.getInstance())
    }

    fun `test backoff grows from 5 to 60 seconds`() {
        var now = 1_000_000L
        val backoff = RetryBackoff(logger<SpotifyNetworkTest>()) { now }
        val waits = (1..6).map {
            backoff.recordFailure("falhou")
            val start = now
            while (backoff.currentError() != null) now += 1_000
            (now - start) / 1_000
        }

        assertEquals(listOf(5L, 10L, 20L, 40L, 60L, 60L), waits)
        backoff.recordFailure("falhou")
        backoff.reset()
        assertNull(backoff.currentError())
    }

    private val redirectUri: String get() = SpotifySettings.getInstance().redirectUri

    /** Serviço novo, com a primeira leitura do cofre já feita e espera curta entre as seguintes. */
    private fun authWithShortRetry(): SpotifyAuthService = SpotifyAuthService(vaultRetryMs = 200).also {
        Disposer.register(testRootDisposable, it)
        it.awaitVaultRead()
    }

    private fun startLogin(): Pair<String, CompletableFuture<String>> {
        val browser = replaceBrowser()
        val port = ServerSocket(0).use { it.localPort }
        SpotifySettings.getInstance().redirectUri = "http://127.0.0.1:$port/callback"
        val answer = CompletableFuture<String>()
        auth.authorize { success, message -> answer.complete("$success $message") }
        return browser.opened.get(5, TimeUnit.SECONDS).substringAfter("&state=") to answer
    }

    /** O CI fotografa estas páginas nos três navegadores. */
    private fun savePage(name: String, html: String) =
        File("build/telas").apply { mkdirs() }.resolve("$name.html").writeText(html)

    private fun replaceAuth() =
        ApplicationManager.getApplication().replaceService(SpotifyAuthService::class.java, auth, testRootDisposable)

    private fun replaceBrowser(): FakeBrowser = FakeBrowser().also {
        ApplicationManager.getApplication().replaceService(BrowserLauncher::class.java, it, testRootDisposable)
    }

    private fun httpGet(url: String): String = HttpClient.newHttpClient()
        .send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString()).body()

    private fun hitsOf(path: String): Int = hits[path]?.get() ?: 0

    private fun cyclesOf(states: List<PlayerState>): Int = states.distinctBy { it.playbackAtMs }.size

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!condition()) {
            assertTrue("Não aconteceu: $what", System.nanoTime() < deadline)
            Thread.sleep(20)
        }
    }

    companion object {
        private const val API_PROPERTY = "spotify.api.base.url"
        private const val TOKEN_PROPERTY = "spotify.accounts.token.url"
        private const val TOKEN = "/api/token"
        private const val PLAYER = "/me/player"
        private const val QUEUE = "/me/player/queue"
        private const val NEXT = "/me/player/next"
        private const val LIBRARY = "/me/library"
        private const val CONTAINS = "$LIBRARY/contains"

        private fun token(access: String, refresh: String? = null) = Reply(
            200,
            """{"access_token":"$access","expires_in":3600""" +
                (refresh?.let { ""","refresh_token":"$it"""" } ?: "") + "}",
        )

        private fun playing(name: String) = Reply(
            200,
            """{"is_playing":true,"progress_ms":1000,"item":{"id":"track-1","uri":"spotify:track:track-1","name":"$name","duration_ms":200000}}""",
        )
    }
}
