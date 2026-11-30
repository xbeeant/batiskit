package io.github.xbeeant.batiskit.aicommit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 回归：AI Commit 的失败提示不能再借 Git Toolbox 的通知组对外显示。 */
class AiCommitNotificationsTest {

    @Test
    fun `AI Commit 使用独立通知组`() {
        assertEquals("AI Commit", AiCommitNotifications.GROUP)

        val pluginXml = File("src/main/resources/META-INF/plugin.xml").readText()
        assertTrue(pluginXml.contains("notificationGroup id=\"AI Commit\""))

        val action = File("src/main/kotlin/io/github/xbeeant/batiskit/aicommit/AiCommitAction.kt").readText()
        assertFalse(action.contains("GitNotifications"))
        assertTrue(action.contains("AiCommitNotifications.error"))
    }
}
