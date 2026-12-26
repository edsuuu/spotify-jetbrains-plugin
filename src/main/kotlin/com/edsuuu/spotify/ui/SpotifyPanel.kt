package com.edsuuu.spotify.ui

import com.edsuuu.spotify.api.ActionResult
import com.edsuuu.spotify.api.PlayerState
import com.edsuuu.spotify.api.SpotifyApiClient
import com.edsuuu.spotify.api.SpotifyPlayerService
import com.edsuuu.spotify.api.Track
import com.edsuuu.spotify.settings.SpotifyConfigurable
import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.toolbarLayout.ToolbarLayoutStrategy
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.IdeBorderFactory
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.scale.JBUIScale
import com.intellij.ui.scale.ScaleContext
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.EmptyIcon
import com.intellij.util.ui.ImageUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBImageIcon
import com.intellij.util.ui.JBUI
import com.intellij.xml.util.XmlStringUtil
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.event.ContainerAdapter
import java.awt.event.ContainerEvent
import java.awt.event.HierarchyEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JProgressBar
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingConstants
import javax.swing.Timer
import kotlin.math.ceil

class SpotifyPanel(private val project: Project) : JPanel(BorderLayout()), Disposable {

    private val api = SpotifyApiClient.getInstance()
    private val player = SpotifyPlayerService.getInstance()

    private val albumArt = JLabel().apply {
        preferredSize = JBUI.size(ALBUM_ART)
        horizontalAlignment = SwingConstants.CENTER
    }
    private val titleLabel = plainTextLabel().apply { font = JBFont.label().asBold() }
    private val artistLabel = plainTextLabel().apply { foreground = SECONDARY_TEXT }
    private val progressBar = JProgressBar(0, 1000).apply {
        isStringPainted = false
        accessibleContext.accessibleName = "Progresso da faixa"
    }
    private val elapsedLabel = timeLabel()
    private val totalLabel = timeLabel()
    private val statusLine = WrappingLabel().apply { isVisible = false }
    private val queueModel = DefaultListModel<Track>()

    private val queueList = object : JBList<Track>(queueModel) {
        override fun getScrollableTracksViewportWidth(): Boolean = true
    }

    private val controlsToolbar = createToolbar(
        ControlAction("Anterior", AllIcons.Actions.Play_back, api::previous),
        PlayPauseAction(),
        ControlAction("Próxima", AllIcons.Actions.Play_forward, api::next),
        ShuffleAction(),
    )
    private val favoriteToolbar = createToolbar(FavoriteAction())

    private val cardLayout = CardLayout()
    private val cards = JPanel(cardLayout)
    private var subscription: Disposable? = null
    private val smoothTimer = Timer(250) { tickSmooth() }

    @Volatile private var state = PlayerState()
    private val covers = HashMap<String, Icon>()
    private val coverRetryAtMs = HashMap<String, Long>()
    private var hoveredIndex = -1

    private val currentTrack: Track? get() = state.playback?.item
    private val isPlaying: Boolean get() = state.playback?.isPlaying == true
    private val isShuffleOn: Boolean get() = state.playback?.shuffleState == true
    private val isSmartShuffleOn: Boolean get() = state.playback?.smartShuffle == true

    init {
        cards.add(buildSetupCard(), CARD_SETUP)
        cards.add(buildPlayerCard(), CARD_PLAYER)
        add(cards, BorderLayout.CENTER)
        cardLayout.show(cards, CARD_SETUP)

        wireQueue()
        addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) followPlayer(isShowing)
        }
    }

    private fun followPlayer(isVisible: Boolean) {
        subscription?.let { Disposer.dispose(it) }
        subscription = null
        smoothTimer.stop()
        if (!isVisible) return
        val visiblePeriod = Disposer.newDisposable("Spotify panel visible")
        if (!Disposer.tryRegister(this, visiblePeriod)) return
        subscription = visiblePeriod
        smoothTimer.start()
        player.subscribe(visiblePeriod, isPanel = true) { state -> onEdt { render(state) } }
    }

    private fun buildSetupCard(): JComponent {
        val message = JBLabel(
            "<html><div style='text-align:center'><b>Spotify Player</b><br><br>" +
                "Conecte sua conta do Spotify<br>para começar.</div></html>"
        )
        val openSettings = JButton("Abrir configurações").apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addActionListener {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, SpotifyConfigurable::class.java)
            }
        }
        val firstColumn = GridBagConstraints().apply { gridx = 0; insets = JBUI.insets(8) }
        return JPanel(GridBagLayout()).apply {
            add(message, firstColumn)
            add(openSettings, firstColumn)
        }
    }

    private fun buildPlayerCard(): JComponent {
        val root = JPanel(BorderLayout(0, JBUI.scale(8))).apply { border = JBUI.Borders.empty(10) }

        val texts = JPanel(BorderLayout(0, JBUI.scale(2))).apply {
            add(titleLabel, BorderLayout.NORTH)
            add(artistLabel, BorderLayout.SOUTH)
        }
        val centeredTexts = JPanel(GridBagLayout()).apply {
            add(texts, GridBagConstraints().apply { weightx = 1.0; fill = GridBagConstraints.HORIZONTAL })
        }
        val favorite = JPanel(GridBagLayout()).apply { add(favoriteToolbar.component) }
        val header = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            add(albumArt, BorderLayout.WEST)
            add(centeredTexts, BorderLayout.CENTER)
            add(favorite, BorderLayout.EAST)
        }

        val progress = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            add(elapsedLabel, BorderLayout.WEST)
            add(progressBar, BorderLayout.CENTER)
            add(totalLabel, BorderLayout.EAST)
        }

        val controls = JPanel(FlowLayout(FlowLayout.CENTER, 0, 0)).apply { add(controlsToolbar.component) }

        val north = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(header)
            add(Box.createVerticalStrut(JBUI.scale(8)))
            add(progress)
            add(Box.createVerticalStrut(JBUI.scale(4)))
            add(controls)
        }

        queueList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        queueList.cellRenderer = TrackRenderer()
        queueList.emptyText.setText("Fila vazia", SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, SECONDARY_TEXT))
        queueList.setExpandableItemsEnabled(false)
        queueList.accessibleContext.accessibleName = QUEUE_TITLE
        val queueScroll = JBScrollPane(queueList).apply {
            border = JBUI.Borders.empty()
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        }
        val queue = JPanel(BorderLayout()).apply {
            border = IdeBorderFactory.createTitledBorder(QUEUE_TITLE, false)
            add(queueScroll, BorderLayout.CENTER)
        }

        root.add(north, BorderLayout.NORTH)
        root.add(queue, BorderLayout.CENTER)
        root.add(statusLine, BorderLayout.SOUTH)
        return root
    }

    /** A plataforma só deixa focar os botões da barra com leitor de tela ligado; aqui o Tab chega neles sempre. */
    private fun createToolbar(vararg actions: AnAction): ActionToolbar {
        val toolbar = ActionManager.getInstance()
            .createActionToolbar("SpotifyPlayer", DefaultActionGroup(*actions), true)
        toolbar.targetComponent = this
        toolbar.layoutStrategy = ToolbarLayoutStrategy.NOWRAP_STRATEGY
        toolbar.isReservePlaceAutoPopupIcon = false
        toolbar.component.border = JBUI.Borders.empty()
        toolbar.component.isOpaque = false
        toolbar.component.addContainerListener(object : ContainerAdapter() {
            override fun componentAdded(event: ContainerEvent) {
                event.child.isFocusable = true
            }
        })
        return toolbar
    }

    private fun wireQueue() {
        queueList.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        queueList.registerKeyboardAction(
            { playFromQueue(queueList.selectedIndex) },
            KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0),
            JComponent.WHEN_FOCUSED,
        )
        queueList.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) = maybePopup(event)
            override fun mouseReleased(event: MouseEvent) = maybePopup(event)
            override fun mouseExited(event: MouseEvent) = setHovered(-1)
            override fun mouseClicked(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1 && event.clickCount == 1) playFromQueue(rowAt(event))
            }
        })
        queueList.addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(event: MouseEvent) = setHovered(rowAt(event))
        })
    }

    private fun rowAt(event: MouseEvent): Int {
        val index = queueList.locationToIndex(event.point)
        val isOnRow = index >= 0 && queueList.getCellBounds(index, index)?.contains(event.point) == true
        return if (isOnRow) index else -1
    }

    private fun playFromQueue(index: Int) {
        if (index < 0) return
        val uri = queueModel.getElementAt(index).uri ?: return
        val context = state.playback?.context?.uri
        control { api.playTrackInContext(uri, context) }
    }

    private fun setHovered(index: Int) {
        if (index == hoveredIndex) return
        hoveredIndex = index
        queueList.repaint()
    }

    private fun maybePopup(event: MouseEvent) {
        if (!event.isPopupTrigger) return
        val index = queueList.locationToIndex(event.point)
        if (index < 0) return
        queueList.selectedIndex = index
        val uri = queueModel.getElementAt(index).libraryUri ?: return
        val isSaved = state.saved[uri] == true
        val menu = JPopupMenu()
        menu.add(if (isSaved) REMOVE_FAVORITE else ADD_FAVORITE).addActionListener { setSaved(uri, !isSaved) }
        menu.show(queueList, event.x, event.y)
    }

    private fun setSaved(uri: String, isSaved: Boolean) {
        runInBg({ player.setSaved(uri, isSaved) }) { result -> if (!result.success) notifyError(result.error) }
    }

    internal fun render(newState: PlayerState) {
        val isQueueChanged = newState.queue != state.queue
        state = newState
        cardLayout.show(cards, if (state.connected) CARD_PLAYER else CARD_SETUP)

        val track = currentTrack
        val title = when {
            track != null -> track.name ?: "—"
            state.playback != null -> "Faixa não informada"
            state.error != null -> "Reprodução indisponível"
            else -> "Nada tocando"
        }
        showText(titleLabel, title)
        showText(artistLabel, track?.artistNames().orEmpty())
        albumArt.icon = coverIcon(track, ALBUM_ART)
        albumArt.isVisible = track != null
        showError(state.error)
        tickSmooth()
        controlsToolbar.updateActionsAsync()
        favoriteToolbar.updateActionsAsync()
        if (!isQueueChanged) return
        queueModel.clear()
        state.queue.forEach { queueModel.addElement(it) }
    }

    /** O texto inteiro fica na dica, porque a linha corta com reticências. */
    private fun showText(label: JBLabel, text: String) {
        label.text = text
        label.toolTipText = plainTooltip(text)
        label.isVisible = text.isNotBlank()
    }

    private fun showError(error: String?) {
        statusLine.showText(if (error == SpotifyApiClient.NO_CONNECTION) "Sem conexão. Tentando de novo…" else error)
        statusLine.isVisible = error != null
    }

    private fun tickSmooth() {
        val duration = currentTrack?.durationMs ?: 0L
        val reported = state.playback?.progressMs ?: 0L
        val sinceReported = if (isPlaying) System.currentTimeMillis() - state.playbackAtMs else 0L
        val elapsed = (reported + sinceReported).coerceIn(0, duration)
        progressBar.value = if (duration > 0) (elapsed * 1000 / duration).toInt() else 0
        elapsedLabel.text = formatMs(elapsed)
        totalLabel.text = formatMs(duration)
    }

    /** Nulo enquanto a capa não chega. Download que falhou só é pedido de novo depois de [COVER_RETRY_MS]. */
    private fun coverIcon(track: Track?, size: Int): Icon? {
        val pixels = ceil(JBUI.scale(size) * JBUIScale.sysScale(this)).toInt()
        val url = track?.imageUrl(pixels) ?: return null
        val key = "$pixels $url"
        covers[key]?.let { return it }
        val now = System.currentTimeMillis()
        if (now < (coverRetryAtMs[key] ?: 0L)) return null
        if (coverRetryAtMs.size > MAX_COVERS) {
            covers.clear()
            coverRetryAtMs.clear()
        }
        coverRetryAtMs[key] = now + COVER_RETRY_MS
        val scaleContext = ScaleContext.create(this)
        runInBg({ api.downloadImage(url)?.let { ImageUtil.resize(it, size, scaleContext) } }) { image ->
            if (image == null) return@runInBg
            covers[key] = JBImageIcon(image)
            albumArt.icon = coverIcon(currentTrack, ALBUM_ART)
            queueList.repaint()
        }
        return null
    }

    private fun control(command: () -> ActionResult) {
        runInBg(command) { result ->
            if (!result.success) notifyError(result.error)
            player.refresh()
        }
    }

    private fun <T> runInBg(task: () -> T, onDone: (T) -> Unit) {
        AppExecutorUtil.getAppExecutorService().execute {
            val result = task()
            onEdt { onDone(result) }
        }
    }

    private fun onEdt(block: () -> Unit) =
        ApplicationManager.getApplication().invokeLater(block, ModalityState.any(), project.disposed)

    private fun notifyError(message: String?) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Spotify Player")
            .createNotification(message ?: "Erro no Spotify.", NotificationType.WARNING)
            .notify(project)
    }

    override fun dispose() {
        smoothTimer.stop()
    }

    private open inner class ControlAction(text: String, icon: Icon, private val command: () -> ActionResult) :
        DumbAwareAction(text, null, icon) {

        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
        override fun actionPerformed(event: AnActionEvent) = control(command)
    }

    private inner class PlayPauseAction :
        ControlAction("Tocar", AllIcons.Actions.Execute, { if (isPlaying) api.pause() else api.play() }) {

        override fun update(event: AnActionEvent) {
            event.presentation.text = if (isPlaying) "Pausar" else "Tocar"
            event.presentation.icon = if (isPlaying) AllIcons.Actions.Pause else AllIcons.Actions.Execute
        }
    }

    private inner class ShuffleAction : DumbAwareToggleAction() {
        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
        override fun isSelected(event: AnActionEvent): Boolean = isShuffleOn || isSmartShuffleOn
        override fun setSelected(event: AnActionEvent, isOn: Boolean) = control { api.setShuffle(isOn) }

        override fun update(event: AnActionEvent) {
            super.update(event)
            event.presentation.show(
                text = when {
                    isSmartShuffleOn -> "Desativar ordem aleatória inteligente"
                    isShuffleOn -> "Desativar modo aleatório"
                    else -> "Ativar modo aleatório"
                },
                icon = if (isSelected(event)) SHUFFLE_ON_ICON else SHUFFLE_ICON,
            )
            event.presentation.description =
                if (isSmartShuffleOn) "O Spotify só permite ativar a ordem inteligente no aplicativo dele." else null
        }
    }

    private inner class FavoriteAction : DumbAwareToggleAction() {
        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
        override fun isSelected(event: AnActionEvent): Boolean = state.saved[currentTrack?.libraryUri] == true

        override fun setSelected(event: AnActionEvent, isOn: Boolean) {
            setSaved(currentTrack?.libraryUri ?: return, isOn)
        }

        override fun update(event: AnActionEvent) {
            super.update(event)
            event.presentation.isEnabled = currentTrack?.libraryUri != null
            event.presentation.show(
                text = if (isSelected(event)) REMOVE_FAVORITE else ADD_FAVORITE,
                icon = if (isSelected(event)) HEART_FILLED_ICON else HEART_ICON,
            )
        }
    }

    private fun Presentation.show(text: String, icon: Icon) {
        this.text = text
        this.icon = icon
    }

    private inner class TrackRenderer : DefaultListCellRenderer() {
        init {
            disableHtml(this)
        }

        override fun getListCellRendererComponent(
            list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
        ): Component {
            val track = value as Track
            val artists = track.artistNames()
            val text = buildString {
                append(track.name ?: "—")
                if (artists.isNotEmpty()) append("  —  ").append(artists)
            }
            super.getListCellRendererComponent(list, text, index, isSelected, cellHasFocus)
            toolTipText = plainTooltip(text)
            icon = coverIcon(track, QUEUE_ART) ?: EmptyIcon.create(JBUI.scale(QUEUE_ART))
            iconTextGap = JBUI.scale(8)
            border = JBUI.Borders.empty(3, 6)
            if (!isSelected && index == hoveredIndex) background = JBUI.CurrentTheme.List.Hover.background(true)
            return this
        }
    }

    companion object {
        private const val CARD_SETUP = "setup"
        private const val CARD_PLAYER = "player"
        private const val QUEUE_TITLE = "Próximas na fila"
        private const val ADD_FAVORITE = "Favoritar"
        private const val REMOVE_FAVORITE = "Remover dos favoritos"
        private const val ALBUM_ART = 56
        private const val QUEUE_ART = 28
        private const val MAX_COVERS = 200
        private const val COVER_RETRY_MS = 30_000L

        /** O texto secundário da plataforma fica abaixo de 4,5:1 nos temas padrão, claro e escuro. */
        internal val SECONDARY_TEXT = JBColor(0x5A5D6B, 0xA8ADBD)

        private val SHUFFLE_ICON = pluginIcon("shuffle")
        private val SHUFFLE_ON_ICON = pluginIcon("shuffleOn")
        private val HEART_ICON = pluginIcon("heart")
        private val HEART_FILLED_ICON = pluginIcon("heartFilled")

        private fun pluginIcon(name: String): Icon = IconLoader.getIcon("/icons/$name.svg", SpotifyPanel::class.java)

        private fun plainTextLabel(): JBLabel = JBLabel().also(::disableHtml)

        /** Nome de faixa vem de fora: sem isto, um nome que comece com <html> seria desenhado como página. */
        private fun disableHtml(component: JComponent) = component.putClientProperty("html.disable", true)

        private fun plainTooltip(text: String): String = XmlStringUtil.wrapInHtml(XmlStringUtil.escapeString(text))

        private fun timeLabel(): JBLabel =
            JBLabel("0:00").apply {
                foreground = SECONDARY_TEXT
                font = JBFont.small()
            }

        private fun formatMs(ms: Long): String {
            val totalSec = ms / 1000
            return "%d:%02d".format(totalSec / 60, totalSec % 60)
        }
    }
}
