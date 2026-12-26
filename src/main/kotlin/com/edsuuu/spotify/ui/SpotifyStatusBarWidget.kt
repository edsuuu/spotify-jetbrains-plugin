package com.edsuuu.spotify.ui

import com.edsuuu.spotify.api.PlayerState
import com.edsuuu.spotify.api.SpotifyPlayerService
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.Consumer
import java.awt.Component
import java.awt.event.MouseEvent

class SpotifyStatusBarWidgetFactory : StatusBarWidgetFactory {
    override fun getId(): String = WIDGET_ID
    override fun getDisplayName(): String = "Spotify — Tocando agora"
    override fun createWidget(project: Project): StatusBarWidget = SpotifyStatusBarWidget(project)

    companion object {
        const val WIDGET_ID = "SpotifyNowPlaying"
    }
}

class SpotifyStatusBarWidget(private val project: Project) :
    StatusBarWidget, StatusBarWidget.TextPresentation {

    @Volatile private var fullText = ""

    override fun ID(): String = SpotifyStatusBarWidgetFactory.WIDGET_ID

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    override fun install(statusBar: StatusBar) {
        SpotifyPlayerService.getInstance().subscribe(this, isPanel = false) { state ->
            fullText = textFor(state)
            statusBar.updateWidget(ID())
        }
    }

    private fun textFor(state: PlayerState): String {
        val playback = state.playback ?: return ""
        val track = playback.item ?: return ""
        val glyph = if (playback.isPlaying == true) "▶" else "⏸"
        val artists = track.artistNames()
        return buildString {
            append(glyph).append(' ').append(track.name ?: "—")
            if (artists.isNotEmpty()) append(" — ").append(artists)
        }
    }

    override fun getText(): String {
        val full = fullText
        return if (full.length <= MAX_LEN) full else full.take(MAX_LEN - 1) + "…"
    }

    override fun getAlignment(): Float = Component.CENTER_ALIGNMENT

    override fun getTooltipText(): String {
        return "Clique para abrir o player."
    }

    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer {
        ApplicationManager.getApplication().invokeLater({
            ToolWindowManager.getInstance(project).getToolWindow("Spotify")?.show(null)
        }, ModalityState.any(), project.disposed)
    }

    override fun dispose() = Unit

    companion object {
        private const val MAX_LEN = 30
    }
}
