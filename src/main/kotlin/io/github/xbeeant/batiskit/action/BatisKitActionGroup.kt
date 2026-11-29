package io.github.xbeeant.batiskit.action

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.project.DumbAware
import io.github.xbeeant.batiskit.intention.EditorActionIds
import io.github.xbeeant.batiskit.settings.ModuleToggles

/**
 * 编辑器 / 项目视图右键的统一父菜单。
 *
 * 子项各自还有上下文判断（例如 Git 链接要仓库、字符串转换要选区），这里只负责
 * 「没有工程 / 没有编辑器或文件上下文时整个父菜单不出现」，避免在任何空白处右键
 * 都多出一个点开是空的 Batis Kit 菜单。
 *
 * 动作按 [EditorActionIds.ROOT_REFERENCES] 动态解析，不在 plugin.xml 里写 `<reference>`：
 * 这些动作分散在基础配置与 Java / Database / Git 的 optional config-file 中，XML 引用
 * 会在主配置注册阶段找不到尚未加载的动作而报 PluginException。动态解析还能让缺少
 * 可选依赖的 IDE 只显示真正注册过的入口，顺序仍与目录一致。
 */
class BatisKitActionGroup : DefaultActionGroup(), DumbAware {

    override fun update(event: AnActionEvent) {
        val hasContext = event.project != null && (
            event.getData(CommonDataKeys.EDITOR) != null ||
                event.getData(CommonDataKeys.VIRTUAL_FILE) != null ||
                event.getData(CommonDataKeys.PSI_ELEMENT) != null
            )
        event.presentation.isEnabledAndVisible = hasContext
    }

    /** 按目录顺序解析已注册的动作；模块开关关闭或依赖缺失的项直接跳过 */
    override fun getChildren(event: AnActionEvent?): Array<AnAction> {
        val manager = ActionManager.getInstance()
        val allEnabled = ModuleToggles.MODULES.all { ModuleToggles.isEnabled(it) }
        val resolved = EditorActionIds.ROOT_REFERENCES.map { id ->
            if (allEnabled || EditorActionIds.moduleEnabled(id)) manager.getAction(id) else null
        }

        val children = mutableListOf<AnAction>()
        resolved.forEachIndexed { index, action ->
            // 与原来的 XML 分组一致：时序图之后、字符串转换之后各一条分隔线
            if (index == 9 || index == 11) {
                if (action != null && children.isNotEmpty()) children += Separator.getInstance()
            }
            if (action != null) children += action
        }
        return children.toTypedArray()
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
}
