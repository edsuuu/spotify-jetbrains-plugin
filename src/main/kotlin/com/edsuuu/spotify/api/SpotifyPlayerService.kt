package com.edsuuu.spotify.api

import com.edsuuu.spotify.api.SpotifyResult.Empty
import com.edsuuu.spotify.api.SpotifyResult.Failed
import com.edsuuu.spotify.api.SpotifyResult.Loaded
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Único ponto que consulta o Spotify de tempos em tempos, para todos os projetos abertos. */
@Service(Service.Level.APP)
class SpotifyPlayerService(
    private val auth: SpotifyAuthService = SpotifyAuthService.getInstance(),
    private val api: SpotifyApiClient = SpotifyApiClient.getInstance(),
) : Disposable {

    private class Subscriber(val isPanel: Boolean, val listener: (PlayerState) -> Unit)

    private val log = logger<SpotifyPlayerService>()
    private val executor = AppExecutorUtil.createBoundedScheduledExecutorService("Spotify Player", 1)
    private val subscribers = CopyOnWriteArrayList<Subscriber>()
    private var nextCycle: ScheduledFuture<*>? = null

    @Volatile private var state = PlayerState()
    @Volatile private var panelCycles = 0

    /**
     * Entrega o último estado na hora e um novo a cada ciclo, em qualquer thread. A assinatura acaba com o [parent].
     * O painel assina só enquanto está visível: é ele que põe o ciclo em 1 s e pede fila e favoritos.
     */
    fun subscribe(parent: Disposable, isPanel: Boolean, listener: (PlayerState) -> Unit) {
        val subscriber = Subscriber(isPanel, listener)
        Disposer.register(parent) { unsubscribe(subscriber) }
        val needsCycleNow: Boolean
        synchronized(this) {
            needsCycleNow = if (isPanel) !hasPanel() else subscribers.isEmpty()
            subscribers += subscriber
        }
        listener(state)
        if (!needsCycleNow) return
        if (isPanel) panelCycles = 0
        refresh()
    }

    fun refresh() = schedule(0)

    fun setSaved(uri: String, saved: Boolean): ActionResult {
        val result = api.setSaved(uri, saved)
        if (result.success) publish { it.copy(saved = it.saved + (uri to saved)) }
        return result
    }

    @Synchronized
    private fun unsubscribe(subscriber: Subscriber) {
        subscribers -= subscriber
        if (subscribers.isEmpty()) nextCycle?.cancel(false)
    }

    @Synchronized
    private fun schedule(delayMs: Long) {
        nextCycle?.cancel(false)
        nextCycle = if (subscribers.isEmpty()) null else executor.schedule(::runCycle, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun runCycle() {
        synchronized(this) { nextCycle = null }
        try {
            loadState()
        } catch (exception: Exception) {
            log.warn("Falha no ciclo de consulta ao Spotify", exception)
        }
        synchronized(this) {
            // Um refresh() pedido durante o ciclo já deixou o próximo marcado.
            if (nextCycle == null) schedule(if (hasPanel()) PANEL_CYCLE_MS else WIDGET_CYCLE_MS)
        }
    }

    private fun loadState() {
        auth.awaitVaultRead()
        if (!auth.isConfigured() || !auth.isAuthorized()) {
            publish { PlayerState() }
            return
        }
        val playback = when (val result = api.getPlaybackState()) {
            is Loaded -> result.value
            is Empty -> null
            is Failed -> {
                publish { it.copy(connected = true, error = result.message) }
                return
            }
        }
        publish {
            it.copy(connected = true, playback = playback, playbackAtMs = System.currentTimeMillis(), error = null)
        }
        if (hasPanel() && panelCycles++ % QUEUE_EVERY_CYCLES == 0) loadQueue(playback)
    }

    private fun loadQueue(playback: PlaybackState?) {
        val queue = when (val result = api.getQueue()) {
            is Loaded -> result.value.queue.orEmpty()
            is Empty -> emptyList()
            is Failed -> state.queue
        }
        val uris = (listOf(playback?.item) + queue).mapNotNull { it?.libraryUri }.distinct()
        val savedBefore = state.saved
        val saved = api.areSaved(uris)
        publish {
            // Outro mapa quer dizer que a pessoa mudou um favorito durante a consulta: a resposta é antiga.
            it.copy(queue = queue, saved = if (saved is Loaded && it.saved === savedBefore) saved.value else it.saved)
        }
    }

    private fun hasPanel(): Boolean = subscribers.any { it.isPanel }

    private fun publish(change: (PlayerState) -> PlayerState) {
        val updated = synchronized(this) { change(state).also { state = it } }
        subscribers.forEach { it.listener(updated) }
    }

    @Synchronized
    override fun dispose() {
        subscribers.clear()
        nextCycle?.cancel(false)
    }

    companion object {
        private const val PANEL_CYCLE_MS = 1_000L
        private const val WIDGET_CYCLE_MS = 5_000L
        private const val QUEUE_EVERY_CYCLES = 3

        fun getInstance(): SpotifyPlayerService =
            ApplicationManager.getApplication().getService(SpotifyPlayerService::class.java)
    }
}
