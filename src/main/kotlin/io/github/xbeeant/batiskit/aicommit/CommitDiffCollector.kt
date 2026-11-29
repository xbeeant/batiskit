package io.github.xbeeant.batiskit.aicommit

import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ContentRevision
import com.intellij.openapi.vfs.VfsUtilCore

/**
 * 从提交面板选中的 [Change] 与未跟踪文件收集 diff（IDE 层，但不含 UI）。
 *
 * 已跟踪文件直接读 revision 内容而不是调 `git diff`：
 *  - 新增文件没有 HEAD revision，删除文件没有工作区内容，两条路径都要处理；
 *  - 二进制 / 超大内容不做全量读入，超过 [MAX_REVISION_CHARS] 只给提示；
 *  - 每个文件用 LCS 生成精简 unified diff（只保留变更行 + 少量上下文），省 token；
 * 未跟踪文件没有 revision，按「新文件」直接读取当前文本。
 */
object CommitDiffCollector {

    private const val MAX_REVISION_CHARS = 60_000
    private const val MAX_UNVERSIONED_CHARS = MAX_REVISION_CHARS
    private const val MAX_PREVIEW_LINES = 40
    private const val CONTEXT_LINES = 2

    fun collect(changes: Collection<Change>, indicator: ProgressIndicator? = null): List<AiFileDiff> =
        collect(changes, emptyList(), indicator)

    /**
     * 提交面板打开时同时传入已勾选的 [Change] 与未跟踪文件。
     * 未跟踪文件不走 revision，直接从 VirtualFile 读取当前内容并按「新文件」呈现。
     */
    fun collect(
        changes: Collection<Change>,
        unversionedFiles: Collection<FilePath>,
        indicator: ProgressIndicator? = null,
    ): List<AiFileDiff> {
        val total = changes.size + unversionedFiles.size
        var done = 0
        val result = mutableListOf<AiFileDiff>()

        changes.forEach { change ->
            indicator?.checkCanceled()
            indicator?.fraction = done.toDouble() / total.coerceAtLeast(1)
            done++
            val path = displayPath(change)
            val status = statusOf(change)
            val diff = buildDiff(change, path, status)
            if (diff.isNotBlank()) result += AiFileDiff(path, status, diff)
        }
        unversionedFiles.forEach { file ->
            indicator?.checkCanceled()
            indicator?.fraction = done.toDouble() / total.coerceAtLeast(1)
            done++
            val diff = unversionedDiff(file)
            if (diff.isNotBlank()) result += AiFileDiff(file.path, "A", diff)
        }
        return result
    }

    private fun unversionedDiff(file: FilePath): String {
        val virtualFile = file.virtualFile ?: return "(未跟踪文件已不在磁盘上)"
        if (file.fileType.isBinary) return "(二进制文件)\n" + file.name
        val text = runCatching { VfsUtilCore.loadText(virtualFile, MAX_UNVERSIONED_CHARS) }.getOrNull()
            ?: return "(未跟踪文件内容不可读)"
        val tailNote = if (virtualFile.length > MAX_UNVERSIONED_CHARS.toLong()) {
            "… 文件过大，仅读取前 $MAX_UNVERSIONED_CHARS 字符"
        } else {
            null
        }
        return "(新文件)\n" + head(text, tailNote = tailNote)
    }

    /** 精简 unified diff：LCS 求最长公共子序列，输出带 `+/-/ ` 前缀的行 */
    fun buildDiff(change: Change, path: String, status: String): String {
        val before = safeContent(change.beforeRevision)
        val after = safeContent(change.afterRevision)
        if (before == null && after == null) return "(二进制文件或内容不可读)"
        if (status == "A") return "(新文件)\n" + head(after.orEmpty())
        if (status == "D") return "(已删除)\n" + head(before.orEmpty())

        val oldLines = before.orEmpty().lines()
        val newLines = after.orEmpty().lines()
        val ops = diffLines(oldLines, newLines)
        val keep = BooleanArray(ops.size) { index ->
            ops[index].first != ' ' || neighborsChanged(ops, index)
        }
        return buildString {
            append("--- a/").append(path).append('\n')
            append("+++ b/").append(path).append('\n')
            var omitted = 0
            ops.forEachIndexed { index, (tag, text) ->
                if (!keep[index]) {
                    if (omitted == 0) append("  … (略)\n")
                    omitted++
                    return@forEachIndexed
                }
                omitted = 0
                append(tag).append(text).append('\n')
            }
        }
    }

    private fun neighborsChanged(ops: List<Pair<Char, String>>, index: Int): Boolean =
        (maxOf(0, index - CONTEXT_LINES)..minOf(ops.lastIndex, index + CONTEXT_LINES)).any {
            ops[it].first != ' '
        }

    /** LCS 行级 diff；超长输入降级为「全删 + 全增」，保证不会 O(n²) 卡住（public 便于单测） */
    fun diffLines(old: List<String>, new: List<String>): List<Pair<Char, String>> {
        if (old.size.toLong() * new.size.toLong() > 4_000_000) {
            return old.map { '-' to it } + new.map { '+' to it }
        }
        val dp = Array(old.size + 1) { IntArray(new.size + 1) }
        for (i in old.indices) {
            for (j in new.indices) {
                dp[i + 1][j + 1] = if (old[i] == new[j]) dp[i][j] + 1
                else maxOf(dp[i][j + 1], dp[i + 1][j])
            }
        }
        val out = mutableListOf<Pair<Char, String>>()
        var i = old.size
        var j = new.size
        while (i > 0 && j > 0) {
            when {
                old[i - 1] == new[j - 1] -> { out += ' ' to old[i - 1]; i--; j-- }
                dp[i][j - 1] >= dp[i - 1][j] -> { out += '+' to new[j - 1]; j-- }
                else -> { out += '-' to old[i - 1]; i-- }
            }
        }
        while (i > 0) { out += '-' to old[i - 1]; i-- }
        while (j > 0) { out += '+' to new[j - 1]; j-- }
        return out.asReversed()
    }

    private fun safeContent(revision: ContentRevision?): String? {
        if (revision == null) return null
        val content = runCatching { revision.getContent() }.getOrNull() ?: return null
        if (content.length > MAX_REVISION_CHARS) return content.take(MAX_REVISION_CHARS)
        return content
    }

    /** 截取预览行数并显式标记省略，避免模型把截断内容当成完整文件。 */
    internal fun head(
        text: String,
        maxLines: Int = MAX_PREVIEW_LINES,
        tailNote: String? = null,
    ): String {
        val lines = text.lines()
        val shown = lines.take(maxLines)
        val omitted = lines.size - shown.size
        return buildString {
            append(shown.joinToString("\n"))
            if (omitted > 0) append("\n… 已省略 ").append(omitted).append(" 行")
            if (tailNote != null) append('\n').append(tailNote)
        }
    }

    private fun displayPath(change: Change): String =
        change.afterRevision?.file?.path ?: change.beforeRevision?.file?.path ?: "(unknown)"

    private fun statusOf(change: Change): String = when {
        change.beforeRevision == null -> "A"
        change.afterRevision == null -> "D"
        else -> "M"
    }
}
