package io.github.ilshang2.hyreadbatch.app

import io.github.ilshang2.hyreadbatch.core.Bounds
import io.github.ilshang2.hyreadbatch.core.Driver
import io.github.ilshang2.hyreadbatch.core.UiNode

/** core Driver 的 Android 實作：服務斷線時一律回 null／false，狀態機會安全停止。 */
class AndroidDriver : Driver {
    private val svc get() = HyReadService.instance

    override fun snapshot(): UiNode? = try { svc?.snapshot() } catch (e: Exception) { null }
    override val screen: Bounds get() = svc?.screenBounds() ?: Bounds(0, 0, 1264, 1680)
    override val density: Float get() = svc?.resources?.displayMetrics?.density ?: 1.5f
    override fun click(node: UiNode): Boolean = svc?.click(node) ?: false
    override fun setText(node: UiNode, text: String): Boolean = svc?.setText(node, text) ?: false
    override fun back(): Boolean = svc?.back() ?: false
    override fun swipe(x: Int, fromY: Int, toY: Int): Boolean = svc?.swipe(x, fromY, toY) ?: false
    override fun drainToasts(): List<String> = svc?.drainToasts() ?: emptyList()
}
