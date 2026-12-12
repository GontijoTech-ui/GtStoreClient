package com.gontijotech.gtstore.client.resolver

import android.widget.FrameLayout
import java.lang.ref.WeakReference

/**
 * Mantém uma referência fraca para o container oculto na MainActivity onde
 * WebViews temporárias de resolução (Akira/Mocha/VikingFile/Filekeeper) são anexadas
 * para executar JS e Turnstile com dimensões reais de tela.
 */
object HosterWebHost {
    @Volatile
    private var hostRef: WeakReference<FrameLayout>? = null

    fun registerHostContainer(container: FrameLayout?) {
        hostRef = container?.let { WeakReference(it) }
    }

    fun acquireHostContainer(): FrameLayout? {
        val container = hostRef?.get() ?: return null
        return if (container.isAttachedToWindow) container else null
    }
}
