package io.github.xbeeant.batiskit.sequence

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import java.awt.Dialog
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Window

/**
 * 时序图对话框的窗口几何：可缩放 / 最大化 / 尺寸记忆。
 * [windowProvider] 反查底层 AWT 窗口，[onMaximizeLabel] 用于切换「最大化 / 还原窗口」按钮文案。
 */
internal class SequenceDiagramWindowHelper(
    private val project: Project,
    private val windowProvider: () -> Window?,
    private val onMaximizeLabel: (String) -> Unit,
) {
    /** 最大化之前的窗口 bounds，点「还原窗口」时恢复 */
    private var savedBounds: Rectangle? = null

    /**
     * `DialogWrapper` 建出来的 dialog 默认 `resizable = false`，标题栏没有最大化按钮、拖边框也没用。
     * 这里只碰 AWT 层（JDialog 或 JFrame 都覆盖），不去猜 241 平台里版本差异较大的窗口 API。
     */
    fun configureWindow() {
        val window = windowProvider() ?: return
        runCatching {
            when (window) {
                is Dialog -> window.isResizable = true
                is Frame -> window.isResizable = true
            }
            restoreWindowBounds(window)
        }
    }

    /** 显式按钮：JDialog 没有 `setExtendedState`，用「铺满可用屏幕 + 记住原尺寸」实现最大化 / 还原 */
    fun toggleMaximize() {
        val window = windowProvider() ?: return
        runCatching {
            val previous = savedBounds
            if (previous == null) {
                savedBounds = window.bounds
                window.bounds = usableScreenBounds(window)
                onMaximizeLabel("还原窗口")
            } else {
                window.bounds = previous
                savedBounds = null
                onMaximizeLabel("最大化")
            }
        }
    }

    /** 窗口所在显示器去掉任务栏 / 菜单栏后的可用区域；insets 由默认显示器的 maximumWindowBounds 推出来 */
    private fun usableScreenBounds(window: Window): Rectangle {
        val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val screen = (window.graphicsConfiguration ?: env.defaultScreenDevice.defaultConfiguration).bounds
        val max = env.maximumWindowBounds
        val defaultScreen = env.defaultScreenDevice.defaultConfiguration.bounds
        val left = (max.x - defaultScreen.x).coerceAtLeast(0)
        val top = (max.y - defaultScreen.y).coerceAtLeast(0)
        val right = (defaultScreen.x + defaultScreen.width - max.x - max.width).coerceAtLeast(0)
        val bottom = (defaultScreen.y + defaultScreen.height - max.y - max.height).coerceAtLeast(0)
        return Rectangle(
            screen.x + left, screen.y + top,
            (screen.width - left - right).coerceAtLeast(400),
            (screen.height - top - bottom).coerceAtLeast(300),
        )
    }

    fun saveWindowBounds() {
        val window = windowProvider() ?: return
        runCatching {
            val b = window.bounds
            PropertiesComponent.getInstance(project).setValue(
                WINDOW_BOUNDS_KEY, listOf(b.x, b.y, b.width, b.height).joinToString(","),
            )
        }
    }

    /** 最大化后保存的是铺满屏幕的 bounds，下次打开自然还是最大化状态 */
    private fun restoreWindowBounds(window: Window) {
        val raw = PropertiesComponent.getInstance(project).getValue(WINDOW_BOUNDS_KEY) ?: return
        val parts = raw.split(',').mapNotNull { it.trim().toIntOrNull() }
        if (parts.size != 4) return
        val (x, y, w, h) = parts
        if (w < 400 || h < 300 || w > 10000 || h > 10000) return
        val rect = Rectangle(x, y, w, h)
        // 换显示器 / 改分辨率后旧坐标可能整个落在屏幕外，这种情况别把窗口「恢复」到看不见的地方
        val visible = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { device ->
            device.configurations.any { it.bounds.intersects(rect) }
        }
        if (visible) window.bounds = rect
    }

    companion object {
        private const val WINDOW_BOUNDS_KEY = "batiskit.sequence.diagram.window.bounds"
    }
}
