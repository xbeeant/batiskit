package io.github.xbeeant.batiskit.console

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope

/**
 * 控制台里 FQN / 方法引用的 Java 符号导航。
 *
 * 接口留在基础配置里，实现只在 Java 模块的 config-file 中注册为 applicationService；
 * 纯平台 IDE（WebStorm / PyCharm 等）里 [getInstance] 返回 null，调用方安静跳过，
 * 控制台着色、过滤与路径跳转照常可用。
 */
interface JavaPsiNavigation {
    companion object {
        /** 当前 IDE 没有 Java 模块（或未注册实现）时返回 null，不要缓存，插件可在运行时启用 */
        fun getInstance(): JavaPsiNavigation? = runCatching {
            ApplicationManager.getApplication()?.getService(JavaPsiNavigation::class.java)
        }.getOrNull()
    }

    fun findClass(project: Project, fqn: String): PsiElement?

    /** `com.e.Demo.run`：先找类，再按名字找方法 / 字段 / 内部类，都找不到落到类上 */
    fun findMember(project: Project, fqn: String, member: String): PsiElement?
}

/** Java 模块可用时才被加载；所有 Java PSI 引用都关在这个实现里 */
class JavaPsiNavigationImpl : JavaPsiNavigation {
    override fun findClass(project: Project, fqn: String): PsiElement? =
        JavaPsiFacade.getInstance(project).findClass(fqn.trimEnd('.'), GlobalSearchScope.allScope(project))

    override fun findMember(project: Project, fqn: String, member: String): PsiElement? {
        val psiClass = JavaPsiFacade.getInstance(project)
            .findClass(fqn, GlobalSearchScope.allScope(project)) ?: return null
        return psiClass.findMethodsByName(member, true).firstOrNull()
            ?: psiClass.findFieldByName(member, true)
            ?: psiClass.findInnerClassByName(member, false)
            ?: psiClass
    }
}
