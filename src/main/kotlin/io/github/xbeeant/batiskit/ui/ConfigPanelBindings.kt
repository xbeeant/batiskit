package io.github.xbeeant.batiskit.ui

import com.intellij.openapi.module.Module
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import io.github.xbeeant.batiskit.config.DateKind
import io.github.xbeeant.batiskit.config.GenerationConfig
import io.github.xbeeant.batiskit.config.SqlDialect
import io.github.xbeeant.batiskit.config.dateKindEnum
import io.github.xbeeant.batiskit.config.dialectEnum

/**
 * 生成配置表单的字段集合，以及这些字段与 [GenerationConfig] 之间的双向映射。
 *
 * 只负责「字段 ↔ 配置」的转换，不关心模板方案、项目模板提示与界面布局。
 */
internal class ConfigPanelBindings {
    val moduleCombo = ComboBox<Module>()
    val basePackageField = JBTextField()
    val tablePrefixField = JBTextField()
    val entitySuffixField = JBTextField()
    val authorField = JBTextField()

    val sqlKeywordsEditor = TagEditor()
    val overwriteMethods = JBCheckBox("同签名方法实现有差异时覆盖（关闭则只补缺不覆盖）", true)
    val previewBeforeWrite = JBCheckBox("写入前显示变更预览（可逐文件 / 逐模板取消）", true)
    val markGenerated = JBCheckBox("新建的 Java 产物加 @Generated 来源标记", true)
    val useLombok = JBCheckBox("Lombok：实体 / DTO / VO / QueryDTO 用类级 @Getter / @Setter 代替手写 getter / setter", true)
    val ignoreFieldsField = JBTextField()
    val nonFuzzyFieldsField = JBTextField()
    val searchStringField = JBTextField()
    val replaceStringField = JBTextField()
    val databaseNameField = JBTextField()

    val dateKindCombo = choiceCombo(
        Choice(DateKind.LOCAL_DATE_TIME.name, "java.time（LocalDateTime / LocalDate）"),
        Choice(DateKind.JAVA_UTIL_DATE.name, "java.util.Date")
    )
    val dialectCombo = choiceCombo(
        Choice(SqlDialect.MYSQL.name, "MySQL / MariaDB"),
        Choice(SqlDialect.POSTGRESQL.name, "PostgreSQL"),
        Choice(SqlDialect.ORACLE.name, "Oracle")
    )
    val injectionCombo = choiceCombo(
        Choice("JAKARTA_RESOURCE", "@Resource（jakarta.annotation）"),
        Choice("JAVAX_RESOURCE", "@Resource（javax.annotation）"),
        Choice("AUTOWIRED", "@Autowired")
    )

    /** 把配置回填到表单字段 */
    fun resetFrom(config: GenerationConfig, modules: List<Module>, showModuleChooser: Boolean) {
        if (showModuleChooser) {
            moduleCombo.removeAllItems()
            modules.forEach { moduleCombo.addItem(it) }
            val selected = modules.firstOrNull { it.name == config.moduleName } ?: modules.firstOrNull()
            if (selected != null) {
                moduleCombo.selectedItem = selected
            }
        }
        basePackageField.text = config.basePackage
        tablePrefixField.text = config.tablePrefixes
        entitySuffixField.text = config.entitySuffix
        authorField.text = config.author
        databaseNameField.text = config.databaseName
        sqlKeywordsEditor.setTags(config.sqlReservedKeywords.split(','))
        overwriteMethods.isSelected = config.overwriteMethods
        previewBeforeWrite.isSelected = config.previewBeforeWrite
        markGenerated.isSelected = config.markGenerated
        useLombok.isSelected = config.useLombok
        ignoreFieldsField.text = config.ignoreFields
        nonFuzzyFieldsField.text = config.nonFuzzySearchColumns
        searchStringField.text = config.searchString
        replaceStringField.text = config.replaceString
        select(dateKindCombo, config.dateKindEnum.name)
        select(dialectCombo, config.dialectEnum.name)
        select(injectionCombo, config.injectionStyle)
    }

    /** 把表单字段写回配置 */
    fun applyTo(config: GenerationConfig, showModuleChooser: Boolean) {
        if (showModuleChooser) {
            (moduleCombo.selectedItem as? Module)?.let { config.moduleName = it.name }
        }
        config.basePackage = basePackageField.text.trim()
        config.tablePrefixes = tablePrefixField.text.trim()
        config.entitySuffix = entitySuffixField.text.trim()
        config.author = authorField.text.trim()
        config.databaseName = databaseNameField.text.trim()
        config.sqlReservedKeywords = sqlKeywordsEditor.tags().joinToString(",")
        config.overwriteMethods = overwriteMethods.isSelected
        config.previewBeforeWrite = previewBeforeWrite.isSelected
        config.markGenerated = markGenerated.isSelected
        config.useLombok = useLombok.isSelected
        config.ignoreFields = ignoreFieldsField.text.trim()
        config.nonFuzzySearchColumns = nonFuzzyFieldsField.text.trim()
        config.searchString = searchStringField.text.trim()
        config.replaceString = replaceStringField.text.trim()
        config.dateKind = (dateKindCombo.selectedItem as? Choice)?.value ?: DateKind.LOCAL_DATE_TIME.name
        config.dialect = (dialectCombo.selectedItem as? Choice)?.value ?: SqlDialect.MYSQL.name
        config.injectionStyle = (injectionCombo.selectedItem as? Choice)?.value ?: "JAKARTA_RESOURCE"
    }
}
