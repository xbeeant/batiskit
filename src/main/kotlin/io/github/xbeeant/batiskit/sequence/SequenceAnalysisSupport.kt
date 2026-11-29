package io.github.xbeeant.batiskit.sequence

import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiMethod
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.OverridingMethodsSearch
import com.intellij.psi.util.PsiUtilCore

/**
 * 两个调用链分析器共用的工程侧判定：本工程类判定、智能接口实现查找、消息上限截断备注。
 *
 * Java PSI 版与 UAST 版只在「拿到实现后映射成各自的 MethodInfo」「接口/抽象方法的前置判断」
 * 上有差别，纯平台侧的逻辑放这里共享，避免两份代码各改一处就走偏。
 */
internal object SequenceAnalysisSupport {

    /**
     * 是否本工程源码里的类。
     *
     * SDK home 里的类一律视为库代码（测试环境的 mock JDK 源码恰好会落在内容根之下，
     * 生产环境的 JDK / 依赖则本来就走 isInContent = false 的分支）。
     */
    fun isProjectClass(cls: PsiClass, project: Project): Boolean {
        val vFile = PsiUtilCore.getVirtualFile(cls) ?: return false
        if (!ProjectFileIndex.getInstance(project).isInContent(vFile)) {
            return false
        }
        val module = ModuleUtilCore.findModuleForPsiElement(cls) ?: return true
        val sdkHome = ModuleRootManager.getInstance(module).sdk?.homePath ?: return true
        return !vFile.path.startsWith(sdkHome)
    }

    /**
     * 智能接口：找出接口 / 抽象方法在本工程里所有带方法体的实现并去重。
     *
     * 找到 0 / 1 / 多个之后怎么画由调用方决定，这里只负责搜索、过滤与去重。
     * 去重键由调用方传入：Java 版用 `methodKey`，UAST 版用等价的全限定名键
     * （两者在 containingClass 为空时的退化值不同，故不在此强行统一）。
     */
    fun implementationsOf(
        target: PsiMethod,
        project: Project,
        keyOf: (PsiMethod) -> String,
    ): List<PsiMethod> = runCatching {
        OverridingMethodsSearch.search(target, GlobalSearchScope.projectScope(project), true)
            .findAll()
            .filter { it.body != null && it.containingClass?.isInterface != true }
            .distinctBy(keyOf)
    }.getOrDefault(emptyList())

    /** 消息条数到上限时补一条备注；一张图只补一次 */
    fun noteTruncated(diagram: SequenceDiagram, at: String, maxMessages: Int) {
        if (diagram.truncated) {
            return
        }
        diagram.truncated = true
        diagram.addMessage(
            SeqMessage(MessageKind.NOTE, at, at, "已达到 $maxMessages 条消息上限，剩余调用被截断"),
        )
    }
}
