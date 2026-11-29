package io.github.xbeeant.batiskit.sequence

import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics2D
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/**
 * 时序图导出：按当前页签保存 SVG / PlantUML / Mermaid，图形页签另存 PNG，以及文本复制剪贴板。
 * 只依赖传入的图、文件名与状态回调，与对话框的 UI 状态解耦。
 */
internal object SequenceDiagramExports {

    /** 统一保存入口：按当前选中页签决定内容与扩展名（图形→SVG / PlantUML→puml / Mermaid→mmd） */
    fun saveCurrent(
        project: Project,
        displayName: String,
        selectedTab: Int?,
        plantUmlText: String,
        mermaidText: String,
        diagram: SequenceDiagram,
        onStatus: (String) -> Unit,
    ) {
        val (extension, description, content) = when (selectedTab ?: 0) {
            1 -> Triple("puml", "PlantUML 文本", plantUmlText)
            2 -> Triple("mmd", "Mermaid 文本", mermaidText)
            else -> Triple("svg", "SVG 图片", SvgRenderer.render(SequenceLayout(diagram), diagram))
        }
        val descriptor = FileSaverDescriptor("保存时序图", "把当前页签导出为$description", extension)
        val wrapper = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
            .save(null as VirtualFile?, "$displayName.$extension") ?: return
        val outcome = runCatching { FileUtil.writeToFile(wrapper.file, content) }
        onStatus(outcome.fold(
            onSuccess = { "已保存 ${wrapper.file.name}" },
            onFailure = { "保存失败：${it.message ?: "未知错误"}" },
        ))
        outcome.exceptionOrNull()?.let {
            com.intellij.openapi.diagnostic.Logger.getInstance(SequenceDiagramDialog::class.java)
                .warn("保存时序图失败", it)
        }
    }

    /** 把图形页签的 Swing 面板离屏画到 BufferedImage，再用 ImageIO 写出（不引 Batik 等第三方库） */
    fun savePng(
        project: Project,
        displayName: String,
        diagram: SequenceDiagram,
        onStatus: (String) -> Unit,
    ) {
        val descriptor = FileSaverDescriptor("保存时序图", "把图形页签导出为 PNG 图片", "png")
        val wrapper = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project)
            .save(null as VirtualFile?, "$displayName.png") ?: return
        val outcome = runCatching {
            if (!ImageIO.write(renderPanelImage(diagram, project), "png", wrapper.file)) {
                throw IllegalStateException("当前 JRE 没有 PNG 编码器")
            }
        }
        onStatus(outcome.fold(
            onSuccess = { "已保存 ${wrapper.file.name}" },
            onFailure = { "保存失败：${it.message ?: "未知错误"}" },
        ))
        outcome.exceptionOrNull()?.let {
            com.intellij.openapi.diagnostic.Logger.getInstance(SequenceDiagramDialog::class.java)
                .warn("保存时序图 PNG 失败", it)
        }
    }

    private fun renderPanelImage(diagram: SequenceDiagram, project: Project): BufferedImage {
        // 用一份离屏副本：直接改屏幕上 panel 的 size 会打乱 scrollpane 的布局
        val offscreen = SequenceDiagramPanel(diagram, project)
        val size: Dimension = offscreen.preferredSize
        val width = size.width.coerceAtLeast(1)
        val height = size.height.coerceAtLeast(1)
        offscreen.setSize(width, height)
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics() as Graphics2D
        try {
            // 面板非 opaque、自己不画背景；RGB 图初始是黑的，按 SVG 导出的口径铺白底
            g.color = Color.WHITE
            g.fillRect(0, 0, width, height)
            offscreen.paint(g)
        } finally {
            g.dispose()
        }
        return image
    }

    fun copy(text: String, what: String, onStatus: (String) -> Unit) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        onStatus("已复制 $what")
    }
}
