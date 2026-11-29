package io.github.xbeeant.batiskit.frontend

import com.intellij.database.psi.DbTable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import io.github.xbeeant.batiskit.config.GeneratorState
import io.github.xbeeant.batiskit.frontend.ui.PopupPreviewDialog
import io.github.xbeeant.batiskit.meta.TableInfoReader
import io.github.xbeeant.batiskit.model.TableInfo

/**
 * Database 视图右键入口：选中表 → 读取字段 → 弹出模板代码预览框。
 *
 * 标签页来自三层弹窗模板（内置 `resources/popup/`、用户工作台、工程
 * `.batiskit/popup/`），默认提供 Ant Design Columns 与 nexus-form-engine Schema，
 * 工程也可以自定义任意产物；只复制剪贴板，不落盘、不修改 PSI。读取表结构与
 * GenerateCodeAction 保持一致：BGT 取选中项、后台 ReadAction 读 DAS 元数据、
 * EDT 弹窗。
 */
class GeneratePopupPreviewAction : AnAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = selectedTables(e).isNotEmpty()
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val tables = selectedTables(e)
        if (tables.isEmpty()) {
            Messages.showInfoMessage(project, "请先在 Database 视图中选择要生成的表", "模板代码预览")
            return
        }
        val config = GeneratorState.getInstance().state.copyOf()

        ProgressManager.getInstance().run(
            object : Task.Backgroundable(project, "读取表结构（模板预览）", true) {
                private var infos: List<TableInfo> = emptyList()

                override fun run(indicator: ProgressIndicator) {
                    indicator.text = "读取所选表的字段"
                    infos = ReadAction.compute<List<TableInfo>, RuntimeException> {
                        tables.map { table -> TableInfoReader.read(table, config) }
                    }
                }

                override fun onSuccess() {
                    if (infos.isEmpty() || infos.all { it.columns.isEmpty() }) {
                        Messages.showWarningDialog(
                            project,
                            "没有读到表字段，请确认数据源已连接且表结构可访问",
                            "模板代码预览",
                        )
                        return
                    }
                    PopupPreviewDialog(project, infos).showAndGet()
                }
            }
        )
    }

    /** 与 GenerateCodeAction 相同的两级通道：多选走 BGT-only 的 PSI_ELEMENT_ARRAY，单选走 PSI_ELEMENT */
    private fun selectedTables(e: AnActionEvent): List<DbTable> {
        val context = e.dataContext
        context.getData(PlatformDataKeys.PSI_ELEMENT_ARRAY)
            ?.filterIsInstance<DbTable>()
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }
        val single = context.getData(CommonDataKeys.PSI_ELEMENT)
        return if (single is DbTable) listOf(single) else emptyList()
    }
}
