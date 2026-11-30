package io.github.xbeeant.batiskit.aicommit

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project

/**
 * AI Commit 自己的通知出口。
 *
 * 之前复用 Git Toolbox 的 notificationGroup，导致模型调用失败也以「Git Toolbox」标题
 * 弹出；这里独立成组，标题固定为「AI Commit」，便于用户区分生成失败和 Git 操作失败。
 */
object AiCommitNotifications {

    const val GROUP: String = "AI Commit"

    fun info(project: Project, content: String) = notify(project, content, NotificationType.INFORMATION)

    fun warn(project: Project, content: String) = notify(project, content, NotificationType.WARNING)

    fun error(project: Project, content: String) = notify(project, content, NotificationType.ERROR)

    private fun notify(project: Project, content: String, type: NotificationType) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(GROUP)
            .createNotification(GROUP, content, type)
            .notify(project)
    }
}
