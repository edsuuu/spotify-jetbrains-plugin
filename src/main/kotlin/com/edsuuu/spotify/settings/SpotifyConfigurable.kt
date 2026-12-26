package com.edsuuu.spotify.settings

import com.edsuuu.spotify.api.SpotifyAuthService
import com.edsuuu.spotify.ui.WrappingLabel
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.options.Configurable
import com.intellij.ui.components.BrowserLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.FlowLayout
import javax.swing.Box
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

class SpotifyConfigurable : Configurable {

    private val clientIdField = JBPasswordField()
    private val maskChar = clientIdField.echoChar
    private val revealButton = JButton(AllIcons.Actions.Show).apply {
        margin = JBUI.emptyInsets()
        preferredSize = JBUI.size(38, 30)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    }
    private val redirectField = JBTextField()
    private val statusLabel = WrappingLabel()
    private val connectButton = JButton("Conectar ao Spotify")
    private val disconnectButton = JButton("Desconectar")
    private var panel: JPanel? = null
    private var loginAttempt = 0

    override fun getDisplayName(): String = "Spotify Player"

    override fun createComponent(): JComponent {
        val auth = SpotifyAuthService.getInstance()

        val steps = JBLabel(
            "<html><b>Configuração (1x, ~2 min):</b><br>" +
                "1. No painel do Spotify, crie ou abra um app.<br>" +
                "2. Em <b>Redirect URIs</b>, cadastre o mesmo valor do campo \"Redirect URI\" abaixo.<br>" +
                "3. Marque <b>Web API</b>, salve e copie o <b>Client ID</b> aqui.</html>"
        )

        revealButton.addActionListener { showClientId(clientIdField.echoChar == maskChar) }
        connectButton.addActionListener { onConnect() }
        disconnectButton.addActionListener {
            auth.logout()
            showConnection()
        }

        val clientIdRow = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            add(clientIdField, BorderLayout.CENTER)
            add(revealButton, BorderLayout.EAST)
        }

        val buttons = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            add(connectButton)
            add(Box.createHorizontalStrut(JBUI.scale(8)))
            add(disconnectButton)
        }

        val form = FormBuilder.createFormBuilder()
            .addComponent(steps)
            .addComponent(BrowserLink("Abrir o painel do Spotify", DASHBOARD_URL))
            .addLabeledComponent("Client ID:", clientIdRow)
            .addLabeledComponent("Redirect URI:", redirectField)
            .addComponent(buttons)
            .addComponent(statusLabel)
            .panel

        panel = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(12)
            add(form, BorderLayout.NORTH)
        }

        reset()
        return panel!!
    }

    private fun onConnect() {
        apply()
        if (SpotifySettings.getInstance().clientId.isEmpty()) {
            statusLabel.text = "Informe o Client ID primeiro."
            return
        }
        statusLabel.text =
            "Abrindo o navegador… (a URL de login também foi copiada — cole no navegador se a aba não aparecer)"
        val auth = SpotifyAuthService.getInstance()
        val attempt = ++loginAttempt
        auth.authorize { _, message ->
            whileOpen {
                // Clicar de novo recomeça o login; o fim da tentativa anterior não interessa mais.
                if (attempt != loginAttempt) return@whileOpen
                statusLabel.text = message
                disconnectButton.isEnabled = auth.isAuthorized()
            }
        }
    }

    /** O login e o cofre respondem depois; com as configurações fechadas, a resposta é ignorada. */
    private fun whileOpen(update: () -> Unit) {
        ApplicationManager.getApplication().invokeLater({ if (panel != null) update() }, ModalityState.any())
    }

    private fun showClientId(isVisible: Boolean) {
        clientIdField.echoChar = if (isVisible) 0.toChar() else maskChar
        val hint = if (isVisible) "Ocultar o Client ID" else "Mostrar o Client ID"
        revealButton.toolTipText = hint
        revealButton.accessibleContext.accessibleName = hint
    }

    private fun showConnection() {
        val isConnected = SpotifyAuthService.getInstance().isAuthorized()
        disconnectButton.isEnabled = isConnected
        statusLabel.text = if (isConnected) "Conectado ao Spotify." else "Não conectado."
    }

    private fun clientIdText(): String = String(clientIdField.password).trim()

    override fun isModified(): Boolean {
        val s = SpotifySettings.getInstance()
        return clientIdText() != s.clientId || redirectField.text.trim() != s.redirectUri
    }

    override fun apply() {
        val s = SpotifySettings.getInstance()
        val clientId = clientIdText()
        if (clientId != s.clientId) {
            // O acesso salvo só vale para o app que o emitiu.
            SpotifyAuthService.getInstance().logout()
            showConnection()
        }
        s.clientId = clientId
        s.redirectUri = redirectField.text
        // Campo vazio vira o endereço padrão; mostrar isso aqui evita que Apply fique ligado para sempre.
        redirectField.text = s.redirectUri
    }

    override fun reset() {
        val s = SpotifySettings.getInstance()
        clientIdField.text = s.clientId
        showClientId(false)
        redirectField.text = s.redirectUri
        showConnection()
        SpotifyAuthService.getInstance().onVaultRead { whileOpen(::showConnection) }
    }

    override fun disposeUIResources() {
        panel = null
    }

    companion object {
        private const val DASHBOARD_URL = "https://developer.spotify.com/dashboard"
    }
}
