package com.edsuuu.spotify

import com.edsuuu.spotify.api.Album
import com.edsuuu.spotify.api.Artist
import com.edsuuu.spotify.api.Image
import com.edsuuu.spotify.api.PlaybackState
import com.edsuuu.spotify.api.PlayerState
import com.edsuuu.spotify.api.SpotifyApiClient
import com.edsuuu.spotify.api.Track
import com.edsuuu.spotify.settings.SpotifyConfigurable
import com.edsuuu.spotify.ui.SpotifyPanel
import com.intellij.ide.ui.UITheme
import com.intellij.ide.ui.laf.darcula.DarculaLaf
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.impl.ActionButton
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.IconLoader
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.ColorUtil
import com.intellij.ui.IconManager
import com.intellij.ui.JBColor
import com.intellij.ui.icons.CoreIconManager
import com.intellij.util.ui.UIUtil
import com.sun.net.httpserver.HttpServer
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JTextArea
import javax.swing.UIManager
import javax.swing.event.ListDataEvent
import javax.swing.event.ListDataListener

/** O painel fora da IDE, com estado fixo. As pinturas em build/telas são uma aproximação da janela real. */
class SpotifyPanelTest : BasePlatformTestCase() {

    private lateinit var server: HttpServer
    private val coverHits = AtomicInteger()
    private val originalLaf = UIManager.getLookAndFeel()

    override fun setUp() {
        super.setUp()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/capa") { exchange ->
            coverHits.incrementAndGet()
            val bytes = coverPng(exchange.requestURI.path.substringAfterLast('/').toInt())
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/quebrada") { exchange ->
            coverHits.incrementAndGet()
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
    }

    override fun tearDown() {
        try {
            server.stop(0)
            JBColor.setDark(false)
            IconLoader.setUseDarkIcons(false)
            UIManager.setLookAndFeel(originalLaf)
        } finally {
            super.tearDown()
        }
    }

    fun `test icons have enough contrast in both themes`() {
        for (name in listOf("shuffle", "shuffleOn", "heart", "heartFilled")) {
            assertContrast("$name.svg", iconColor("$name.svg"), 3.0, "#FFFFFF", "#F7F8FA")
            assertContrast("${name}_dark.svg", iconColor("${name}_dark.svg"), 3.0, "#2B2D30", "#1E1F22")
        }
        // Ligado, o botão da plataforma ganha um fundo próprio.
        for (name in listOf("shuffleOn", "heartFilled")) {
            assertContrast("$name.svg", iconColor("$name.svg"), 3.0, "#DBDCDE")
            assertContrast("${name}_dark.svg", iconColor("${name}_dark.svg"), 3.0, "#4B4C4F")
        }
    }

    fun `test secondary text has enough contrast in both themes`() {
        assertContrast("texto claro", Color(SpotifyPanel.SECONDARY_TEXT.rgb), 4.5, "#FFFFFF", "#F7F8FA")
        JBColor.setDark(true)
        assertContrast("texto escuro", Color(SpotifyPanel.SECONDARY_TEXT.rgb), 4.5, "#2B2D30", "#1E1F22")
    }

    fun `test paints the panel in both themes`() {
        for (isDark in listOf(false, true)) {
            installTheme(isDark)
            val theme = if (isDark) "escuro" else "claro"
            for (width in listOf(240, 320, 480)) {
                paint("painel-tocando-$theme-$width", newPanel(), playing(), Dimension(width, 420))
                paint(
                    "painel-sem-rede-$theme-$width", newPanel(),
                    playing().copy(error = SpotifyApiClient.NO_CONNECTION), Dimension(width, 420),
                )
                paint(
                    "painel-vazio-$theme-$width", newPanel(),
                    PlayerState(connected = true, error = LONG_ERROR), Dimension(width, 420),
                )
                paint("painel-entrada-$theme-$width", newPanel(), PlayerState(), Dimension(width, 420))
            }
            val settings = SpotifyConfigurable()
            val form = settings.createComponent()
            save("configuracoes-$theme", form, Dimension(620, 300))
            UIUtil.findComponentOfType(form, JTextArea::class.java)!!.text =
                "O Redirect URI precisa usar o endereço desta máquina, como http://127.0.0.1:8888/callback"
            save("configuracoes-erro-$theme", form, Dimension(480, 300))
            settings.disposeUIResources()
        }
    }

    fun `test nothing playing only when spotify says so`() {
        val panel = newPanel()

        panel.render(PlayerState(connected = true))
        assertTrue("Nada tocando" in textsOf(panel))

        panel.render(playing())
        panel.render(playing().copy(error = SpotifyApiClient.NO_CONNECTION))
        assertTrue("Faixa de teste 1" in textsOf(panel))
        assertTrue("Sem conexão. Tentando de novo…" in textsOf(panel))

        panel.render(PlayerState(connected = true, error = SpotifyApiClient.NO_CONNECTION))
        assertFalse("Nada tocando" in textsOf(panel))
    }

    fun `test queue is rebuilt only when it changes`() {
        val panel = newPanel()
        panel.render(playing())
        val list = UIUtil.findComponentOfType(panel, JList::class.java)!!
        val changes = AtomicInteger()
        list.model.addListDataListener(object : ListDataListener {
            override fun intervalAdded(event: ListDataEvent) = Unit.also { changes.incrementAndGet() }
            override fun intervalRemoved(event: ListDataEvent) = Unit.also { changes.incrementAndGet() }
            override fun contentsChanged(event: ListDataEvent) = Unit.also { changes.incrementAndGet() }
        })

        panel.render(playing())
        assertEquals(0, changes.get())

        panel.render(playing().copy(queue = listOf(track(9))))
        assertTrue(changes.get() > 0)
        assertEquals(1, list.model.size)
    }

    fun `test cover that failed is not asked again on every cycle`() {
        val broken = track(1).copy(album = Album("Álbum", listOf(Image("${base()}/quebrada", 64, 64))))
        val panel = newPanel()
        repeat(5) {
            panel.render(playing().copy(playback = playback(broken), queue = emptyList()))
            Thread.sleep(100)
        }

        assertEquals(1, coverHits.get())
    }

    fun `test buttons have a name and can be reached by keyboard`() {
        val panel = newPanel()
        panel.render(playing())
        waitForToolbars(panel)

        val buttons = UIUtil.findComponentsOfType(panel, ActionButton::class.java)
        assertSameElements(
            buttons.map { it.accessibleContext.accessibleName },
            "Anterior", "Pausar", "Próxima", "Desativar modo aleatório", "Remover dos favoritos",
        )
        assertTrue(buttons.all { it.isFocusable })
    }

    fun `test track name is never drawn as html`() {
        val panel = newPanel()
        val name = "<html><b>Faixa</b>"
        panel.render(playing().copy(playback = playback(track(1).copy(name = name))))

        val label = UIUtil.findComponentsOfType(panel, JLabel::class.java).single { it.text == name }
        assertNull(label.getClientProperty("html"))
        assertTrue(label.toolTipText, label.toolTipText.contains("&lt;b&gt;"))
    }

    private fun newPanel(): SpotifyPanel = SpotifyPanel(project).also { Disposer.register(testRootDisposable, it) }

    private fun base(): String = "http://127.0.0.1:${server.address.port}"

    private fun track(number: Int): Track = Track(
        id = "faixa-$number",
        uri = "spotify:track:faixa-$number",
        name = if (number == 3) "Faixa de teste 3 com um nome comprido que não cabe na largura da janela" else "Faixa de teste $number",
        artists = listOf(Artist("Artista de teste")),
        album = Album("Álbum de teste", listOf(Image("${base()}/capa/$number", 300, 300))),
        durationMs = 207_000,
    )

    private fun playback(track: Track): PlaybackState = PlaybackState(track, null, 83_000, true, true, false)

    private fun playing(): PlayerState = PlayerState(
        connected = true,
        playback = playback(track(1)),
        playbackAtMs = System.currentTimeMillis(),
        queue = (2..12).map(::track),
        saved = mapOf("spotify:track:faixa-1" to true),
    )

    private fun paint(name: String, panel: SpotifyPanel, state: PlayerState, size: Dimension) {
        panel.size = size
        layoutTree(panel)
        panel.render(state)
        waitForToolbars(panel)
        save(name, panel, size)
        if (state.playback == null) return
        // As capas são pedidas na primeira pintura e chegam do servidor local.
        repeat(20) {
            Thread.sleep(25)
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        }
        save(name, panel, size)
    }

    private fun waitForToolbars(panel: SpotifyPanel) {
        UIUtil.findComponentsOfType(panel, JComponent::class.java).filterIsInstance<ActionToolbar>().forEach {
            PlatformTestUtil.waitForFuture(it.updateActionsAsync(), 10_000)
        }
        // Numa janela o próprio botão faz isto ao aparecer.
        UIUtil.findComponentsOfType(panel, ActionButton::class.java).forEach { it.update() }
    }

    private fun save(name: String, component: JComponent, size: Dimension) {
        component.size = size
        component.invalidateTree()
        repeat(3) { layoutTree(component) }
        val image = BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        component.paint(graphics)
        graphics.dispose()
        SCREENS.mkdirs()
        ImageIO.write(image, "png", File(SCREENS, "$name.png"))
    }

    /** Fora de uma janela o Swing não descarta sozinho os tamanhos que guardou. */
    private fun Component.invalidateTree() {
        invalidate()
        if (this is Container) components.forEach { it.invalidateTree() }
    }

    private fun layoutTree(component: Component) {
        component.doLayout()
        if (component is Container) component.components.forEach(::layoutTree)
    }

    private fun installTheme(isDark: Boolean) {
        UIManager.setLookAndFeel(DarculaLaf())
        JBColor.setDark(isDark)
        IconLoader.setUseDarkIcons(isDark)
        val file = "themes/expUI/expUI_${if (isDark) "dark" else "light"}.theme.json"
        val theme = UITheme::class.java.classLoader.getResourceAsStream(file)!!.use {
            UITheme.loadTempThemeFromJson(it, if (isDark) "ExperimentalDark" else "ExperimentalLight")
        }
        theme.applyTheme(UIManager.getLookAndFeelDefaults())
    }

    private fun iconColor(icon: String): Color {
        val svg = javaClass.getResource("/icons/$icon")!!.readText()
        return ColorUtil.fromHex(Regex("#[0-9A-Fa-f]{6}").findAll(svg).map { it.value }.distinct().single())
    }

    private fun assertContrast(what: String, color: Color, minimum: Double, vararg backgrounds: String) {
        for (background in backgrounds) {
            val ratio = contrast(color, ColorUtil.fromHex(background))
            assertTrue("$what sobre $background: $ratio", ratio >= minimum)
        }
    }

    private fun contrast(first: Color, second: Color): Double {
        val luminances = listOf(luminance(first), luminance(second)).sorted()
        return (luminances[1] + 0.05) / (luminances[0] + 0.05)
    }

    private fun luminance(color: Color): Double {
        val (red, green, blue) = listOf(color.red, color.green, color.blue).map {
            val channel = it / 255.0
            if (channel <= 0.04045) channel / 12.92 else Math.pow((channel + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * red + 0.7152 * green + 0.0722 * blue
    }

    private fun textsOf(panel: SpotifyPanel): List<String> =
        UIUtil.findComponentsOfType(panel, JLabel::class.java).map { it.text } +
            UIUtil.findComponentsOfType(panel, JTextArea::class.java).filter { it.isVisible }.map { it.text }

    /** Capa neutra, com uma grade fina que denuncia redução malfeita. */
    private fun coverPng(number: Int): ByteArray {
        val image = BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        graphics.color = Color.getHSBColor(number / 12f, 0.45f, 0.75f)
        graphics.fillRect(0, 0, 300, 300)
        graphics.color = Color.WHITE
        graphics.fillOval(90, 90, 120, 120)
        graphics.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    companion object {
        init {
            IconManager.activate(CoreIconManager())
            IconLoader.activate()
        }

        private val SCREENS = File("build/telas")
        private const val LONG_ERROR = "O Spotify recusou a renovação do acesso (invalid_client). Confira o Client ID."
    }
}
