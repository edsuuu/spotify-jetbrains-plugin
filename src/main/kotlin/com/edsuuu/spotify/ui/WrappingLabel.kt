package com.edsuuu.spotify.ui

import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import javax.swing.JTextArea

/** Rótulo que quebra a linha na largura que tiver. O JLabel cortaria a mensagem com reticências. */
internal class WrappingLabel : JTextArea() {

    init {
        isEditable = false
        isFocusable = false
        isOpaque = false
        lineWrap = true
        wrapStyleWord = true
        font = JBFont.label()
        border = JBUI.Borders.empty()
    }

    /** Escondido, o rótulo ainda não tem largura: usa a do contêiner para a altura já nascer certa. */
    fun showText(newText: String?) {
        val message = newText.orEmpty()
        if (text == message) return
        text = message
        val container = parent ?: return
        if (width == 0) setSize(container.width - container.insets.left - container.insets.right, Short.MAX_VALUE.toInt())
    }
}
