# BatisKit Changelog

BatisKit 是一款模板驱动的 IntelliJ IDEA 插件：从数据库表生成整套 Spring / MyBatis 分层代码，并把 Mapper 开发、日志排查、接口调试与日常编辑效率收进同一个 IDE。

Marketplace 的 change-notes 由 `build.gradle.kts` 从 `[Unreleased]` 的条目标题自动抽取（最多 8 条），因此每条以 `- **标题**：` 开头；完整记录留在这里。

## [Unreleased]

### AI Commit

- **提交工具栏一键生成 commit message（OpenAI 兼容协议）**：入口放在系统「显示提交消息历史」按钮左侧，按提交面板勾选的变更与未跟踪文件生成结果，可编辑后再回填提交框；不再占用 Before Commit 配置区。支持 OpenAI / DeepSeek / Ollama / 自建网关等任意兼容 `/chat/completions` 的服务，可配置多个 provider 并随时切换；API Key 存系统凭据库（PasswordSafe），不进 XML 设置文件，导入导出不泄漏。
- **内置四套 Git commit 提示词预设**：Settings → Tools → Batis Kit → AI Commit 的「内置模板」下拉可直接载入 Conventional Commits（中文 / English）、简洁中文（单行优先）、Gitmoji + Conventional；四段 System / Map / Reduce / Final 模板会一并填入且仍可编辑，手动修改后自动标记为自定义。占位符 `{diff}` `{summaries}` `{files}` `{count}` `{extra}` 保持兼容。
- **自定义各阶段 prompt 与上下文预算**：同一页可编辑四段 prompt 与额外要求；每段自定义内容优先，空白段独立回退到所选基础预设。输入预算、单文件 diff 上限、每批文件数均可配。
- **大量文件按 Map-Reduce 分层摘要**：文件先按预算分批各自生成摘要，摘要仍超预算时继续归并，收敛到一份后再生成最终 message；单文件超长 diff 保留头尾并标记省略，LCS 精简为变更行 + 上下文，超大输入降级为全删全增避免 O(n²)。生成全程可取消，失败只提示、不阻断提交。
- **内置模板状态改为显式模式**：`AiCommitPromptMode` 明确区分 Preset / Custom，state 只存基础预设 id 与真正改过的段落 override；旧版本物化整段模板的配置在加载时一次性迁移，设置页不再靠文本相等反推是否自定义。未跟踪文件按字符上限读取，超过 40 行或读取上限时明确标记省略。
- **生成链路边界收紧**：provider 的超时配置真正传到传输层；占位符改为单遍替换，diff 里出现 `{summaries}` 等 token 不会再被二次改写；Reduce 的兜底合并与 Final 阶段同样受上下文预算约束；切换 / 删除 provider 后点 OK 不再被静默丢弃。
- **兼容思考模型的流式响应**：请求显式声明 `stream` 开关（设置页可勾选 SSE），响应层同时解析普通 JSON 与 `data:` 事件；`reasoning_content` / `reasoning` / `thinking` 增量不再混入提交信息，只取最终正文，只有思考没有正文或流中途报错时给出明确提示。
- **AI Commit 提供关闭思考的设置入口**：provider 设置新增「思考模式」（默认 / `enable_thinking=false` / `thinking.type=disabled` / `reasoning.effort=low`）与「额外请求参数」JSON 字段，按网关写法关闭或降低推理；错误文案直接指向这两处设置与最大输出 token。
- **AI Commit 通知不再显示为 Git Toolbox**：注册独立 notificationGroup，生成失败、配置缺失等提示统一以「AI Commit」标题弹出。
- **修复 AI Commit 配置无法跨项目持久化**：`AiCommitState` / `AiProvider` 的只读 `val` 让平台 `XmlSerializer` 判定为「No accessors」，状态文件一直是空标签；改为可写 bean 属性后配置真正写入 IDE 配置目录，并加 XML 往返回归测试（旧版本用户需重配一次）。

### 代码生成与模板

- **两套纯模板方案 `mybatis-pure` / `mybatis-plus-pure`**：不继承任何内部基类，可直接用于干净工程。纯 MyBatis 方案以纯 POJO 实体 + 显式 CRUD 接口与 XML 覆盖 12 个方法；纯 MyBatis-Plus 方案 Mapper 只继承 `BaseMapper`、用 `QueryWrapper` 拼条件、无需 XML。两套产物的路径与 Service 方法签名一致，可在「模板方案」下拉里直接切换。
- **生成代码的命名空间统一为 `io.github.xbeeant`**：基类模板、响应包装类 FQN、默认基础包名与文档 / 测试护栏中的旧包名一并替换并保留子路径；类名、方法签名与产物路径规则不变，纯模板的护栏断言改为检查新前缀。
- **「转成 Lombok」改成显式 import**：不再依赖注解类能否解析，直接写短名注解并补 `import lombok.*.`，冲突时逐注解退回全限定名。
- **标签编辑器自动换行**：SQL 保留字等长列表改为按宽度换行并显示滚动条，不再把「代码风格」Tab 撑到翻页。

### Mapper 开发

- **Mapper 辅助去掉首次使用的「先选一次表」前置条件**：直接读取 IDE Database 视图的 DAS 元数据；列候选合并实时数据源、离线快照、实体类与 `resultMap` 四路来源，仍保持零 JDBC、零连接配置、零凭据存储。
- **Mapper 辅助的字段提示、CRUD 预填与导航开关**：SQL 正文与 `column` 属性弹列候选，按方法前缀生成带表名的 CRUD SQL，`resultMap` / `namespace` / 语句 id 输入边界补变体；Mapper 导航图标可独立关闭。
- **Mapper XML 格式化把已排好版的 SQL 正文压平**：改为保留人工排版的相对层次，统一缩进的行仍按 XML 层级规整；选区重复格式化不再叠加基础缩进，保持幂等。
- **Mapper XML 格式化缩进错乱 / 整篇「按了没反应」**：标签结尾改为引号感知、裸 `<` 不再被当标签起点、开标签识别与属性值空白归一同步修正；标签真的不自洽时给出警告而不是静默跳过。
- **Mapper XML 两处误报**：同 namespace 的多个 XML 之间 `resultMap` / `<sql>` 短名可互相解析；分页返回类型按泛型实参比对，不再把 `Page<T>` 本身当成行类型。

### 时序图与调用链

- **时序图基础类 / 工具类名单可在设置页配置**：原先写死在代码里的包前缀、简单类名与例外名单抽成零依赖规则层，持久化到应用级设置。Settings → Tools → BatisKit → 时序图 提供三份名单与「恢复默认名单」，改动即时生效，不写入按工程记忆的选项串。
- **时序图支持 Kotlin 方法（UAST 双分析路径）**：`.java` 继续走原 Java PSI 分析器（行为不变），`.kt` 与其它 UAST 语言走新分析器；Kotlin → Java 混合调用链可一路下钻。编译期不依赖 Kotlin PSI，也不声明 Kotlin 插件依赖；编辑器右键、快捷键与 Spring API 面板三处入口按文件类型分发。
- **时序图多实现全部展开并各自带出 SQL**：接口 / 抽象方法有多个实现时不再只画一根箭头，而是逐个画虚线分支、分别下钻方法体与 SQL，按 `alt [ImplA] … else [ImplB]` 呈现；图形、SVG、PlantUML 与 Mermaid 导出一致。
- **时序图标注 SequencePlugin 的紧凑排版、层次编号与分支片段框**：表头去底色、间距加大、类名不再被截断；按调用树生成 `1` / `1.8.1.5` 层次编号，并在图形与导出文本中画 `alt` / `loop` / `opt` 片段。长标签按像素裁剪，完整原文保留在 SVG 的 `<title>` 里。
- **时序图文字不再压线、消息数默认不限**：标签移到箭头线上方并留固定间距、背景框按实际文字宽度贴合、消息上限默认改为 0（不限）；输入框边输边防抖重绘，回车立即提交，并提供「重新生成」按钮。
- **时序图跳过基础类（String / List / HashMap / CollectionUtils 等）**：命中基础类型与工具类的调用不再产生箭头与生命线；带包名的业务类不按简单名误杀，JDK 接口展开到本工程实现时仍按业务代码保留。
- **时序图文字覆盖线条与分支 / 多 SQL 丢失**：标签按像素裁剪并错层、标题移到框外上方、顶部预留带；Java PSI 与 UAST 两路都改为展开全部实现，并把 `if` / `else` / 循环 / `switch` / `try` 的条件原文带进片段。

### 日志与控制台

- **MyBatis Log 对标补齐**：控制台右键「还原 MyBatis SQL」、SQL 着色预览、文本还原工作台、可配置的日志前缀与输出格式、iBatis 2.x 日志、中英双语包；同时修复超长半行 `buffer.setLength(0)` 吞掉后续日志的缺陷。
- **Grep Console 设置页全量选色与双主题实时预览**：级别色、命中底色与规则表的颜色 / 背景色均可从平台色板选取，表单旁用同一份着色逻辑渲染浅 / 深两栏模拟日志。
- **Grep Console 与表格体验增强**：表达式预设 / 最近使用、命中计数、片段高亮、表格搜索结果计数、模板方案导入导出保留头部注释与字段顺序。
- **表格正则的锚点永远匹配不到**：`/^id$/` 一类表达式改为逐列尝试，AND 关键字可分布在不同列、排除项命中任一列即排除。
- **控制台高亮与筛选显示修正**：右键「添加高亮」写入背景色而非前景色；「DEBUG 及以上」按正确 rank 过滤；Spring API 自动换行 CSS 修正。

### 编辑器与界面

- **编辑器右键操作支持 Alt+Enter 唤出**：右键子菜单里的顶层动作、动态转换项与三个子菜单统一桥接到意图列表，文案、可用条件与模块开关状态与右键同源；总入口带速度搜索，直接弹出同一份菜单。
- **工具窗口紧凑化**：`UiTokens.Density` 成为间距唯一标尺，去掉重复标题、收紧输入框与列表行高、空状态贴顶、窄窗口骨架高度受限，并配套离屏像素回归测试。
- **界面统一改版（Instrument Panel 设计系统）**：新增颜色 / 字阶 / 间距令牌与五段式工具窗口骨架，四个工具窗口及主要设置页整体重排，Advanced 默认折叠、状态栏常驻可见。
- **彩虹括号增强**：当前作用域高亮（重复触发向外扩展）、标签名着色、语言 / 文件黑白名单、金色角颜色生成器与 10 色循环；前 5 个亮暗默认值逐字保留，已手动调过的配色不受影响。
- **Alt+Enter 意图列表与编辑器右键菜单逐项对齐**：意图文案改为取右键动作 `update()` 后的 presentation，补齐「搜索全部转换…」与三个子菜单，删掉右键里不存在的总入口；模块开关关闭时两者一并隐藏。
- **右键入口收拢 + 快捷键按平台拆分**：编辑器 / 项目视图的入口统一收进一个子菜单；平台相关的快捷键分别注册 macOS 与 Windows / Linux 两份，Database 视图与 Run 控制台的入口保持独立。

### Git 工作流

- **新增 Git Flow 风格工作流（不依赖 git-flow）**：入口在 Git 主菜单与状态栏 Git Toolbox 快捷菜单，不再从编辑器右键触发；提供初始化 develop、分别开始 feature / release / hotfix、完成当前分支与中止合并。所有操作只用原生 git 命令（`checkout` / `merge --no-ff` / `tag` / `push` / `branch -d`），经 git4idea 执行以支持 IDE 的认证配置；执行前检查工作区是否干净，弹窗展示完整命令序列，任一步失败即停止并提示 `git merge --abort`。生产 / 集成分支、三类前缀、标签前缀、远程、是否推送与删除均可在 Git Toolbox 设置页配置。无文件上下文且工程含多个仓库时显式选择目标仓库，确认弹窗展示仓库路径；状态栏快捷菜单在打开 Git Flow 前关闭自身，避免弹窗叠加。
- **Git Flow 新建分支一步到位**：feature / release / hotfix 各自是独立动作，直接进入名称输入，不再「先选开始、再选类型」；输入框按类型给出正确短名示例（feature=`login`、release=`1.2`、hotfix=`1.2.1`）并展示将创建的完整分支名和基础分支，误填完整分支名也会自动去掉前缀。命令计划使用类型化 `GitFlowCommand`，执行器不再二次解析字符串；`git status --porcelain` 检查搬进后台任务，不再阻塞 EDT。
- **Git Toolbox 设置页修改后 Apply 不亮**：脏状态改由 DialogPanel 读取输入框实时值判断；此前直接比较绑定副本，导致「生产分支 main → master」等文本修改不被识别，现在修改即可应用、重置也能正确回填。

### 前端辅助

- **按数据库表生成 Ant Design Table columns**：Database 视图右键新增「模板代码预览（Batis Kit）」，支持多选表；读取同一份 DAS 字段元数据，弹窗里逐列勾选并切换 antd Table `ColumnsType` / ProTable `ProColumns`、TypeScript / JavaScript、注释标题、原始列名 `dataIndex`、`sorter`、空值 `render` 与 `Record` 接口，下方实时预览最终代码，点「复制到剪贴板」即可，**不写入任何文件**。类型映射（number / string / boolean、日期与布尔的 valueType）与代码渲染都是纯逻辑，可独立单测。
- **新增 nexus-form-engine Schema 生成并改用弹窗专用模板**：同一弹窗按模板分页输出 Ant Design Columns、`NexusSchema` 纯 JSON 与带类型标注的 TS 常量；字段节点严格按 `NexusSchema` / `DataFieldSchema`（`type` / `widget` / `title` / `format` / `required` / `max` / `pattern`），控件只从引擎已注册的 `input` / `number` / `switch` / `dateString` / `timeString` / `textarea` 里选，card 布局的 key 不进数据路径。选项可切换 NOT NULL→required、每表 card 分组、字符串日期与校验约束；支持「复制当前」与「复制全部」。
- **弹窗产物由 `resources/popup/` 下的模板定义**：与工程文件模板（`templates/<方案>/`）分离，`antd-columns.tpl`、`nexus-properties.tpl`、`nexus-schema.tpl`、`nexus-schema-ts.tpl` 决定复制出来的文本；新增产物只要加模板并登记到 `PopupTemplates.ALL`，弹窗自动多一个标签页。工作台里同 id 的用户模板可覆盖内置模板，与 JSON→Java 的覆盖方式一致。
- **弹窗模板支持工程内定义**：`.batiskit/popup/`（兼容 `.batiskit/templates/popup/`）下的 .tpl 随工程进版本库，同 id 覆盖内置 / 用户模板、新 id 自动成为预览弹窗的新标签页，优先级「工程 > 用户 > 内置」；头部可用 `id` / `tab` / `name` / `hint` / `order` / `enabled`，无头部时 id 取文件名。扫描按文件名 + 大小 + mtime 缓存，坏模板在预览弹窗里给出定位提示，仍然只复制到剪贴板。
- **入口改名为「模板代码预览」**：动作类与 id 从 `GenerateAntdColumnsAction` / `BatisKit.GenerateAntdColumns` 改为 `GeneratePopupPreviewAction` / `BatisKit.GeneratePopupPreview`，弹窗改为 `PopupPreviewDialog`；功能与所属 Database 可选依赖不变，名称不再局限于最初的 Ant Design 场景。

### 平台与构建

- **支持 WebStorm / PyCharm 等 IntelliJ 系 IDE（依赖按需注册）**：主 `plugin.xml` 只留平台通用能力，Java / Database / Git4Idea 改为 optional depends + config-file，Database 配置嵌套在 Java 配置里（两者同时存在才加载）。控制台 FQN 导航与 MyBatis Log 的 XML 语句定位改为可选实现 / 平台实现，缺依赖时安静降级；Plugin Verifier 增加 WebStorm 与 PyCharm 目标，并启用 Missing Dependencies 门禁。
- **按优先级补齐平台能力（三轮）**：Settings 搜索索引、动作图标与平台快捷键拆分、10 个模块开关、PSI 变化后自动重扫 Spring API、SVG / PNG / PlantUML / Mermaid 导出、意图预览、接口请求调试（可另存 `.http`）、SQL 语义别名解析与 Mapper Code Vision。
- **两组设置真正落盘**：Git Toolbox 与 MyBatis Log 的设置类补上 `PersistentStateComponent`，重启 IDE 不再回到默认值，并保持 state 单例语义。
- **设置页 Apply 状态统一修正**：Git Toolbox 改为按组件实时值判断脏状态；MyBatis Log 与 Rainbow Brackets 对越界数值钳制后同步输入框，Mapper 辅助按规范化结果比较前缀规则，消除「改了却不出现 Apply」和「一打开 / 应用后一直显示未保存」。
- **Git 危险操作与误报**：强删分支 / 强推 tag 增加二次确认，失败命令不再弹「已成功」；刷新与预取的静默异常改为日志告警。
- **其它修复**：Mapper XML 选区格式化不再静默失效、时序图选项重算搬回后台、通知里的表名 / 模板名做 HTML 转义、UI 细节（设置页滚动、校验范围、Grep 子 tab 快捷键等）修正。
- **兼容下限降到 2024.1（build 241）**：编译平台、`sinceBuild` 与 JVM 字节码目标一起下调，两处高版本 API 换成低版本等价写法；`untilBuild` 仍不设上限，由 Plugin Verifier 对 2024.1 / 2025.3 / 2026.2 实际把关。测试任务用插件白名单绕开 2024.1 Ultimate 自带 Swagger 插件的测试期 ClassNotFoundException。
- **设置菜单收拢到 BatisKit 一个节点下**：六组设置统一挂到 Settings → Tools → BatisKit 父页，项目级子项仍保留 `projectConfigurable`；扩展点 id 不变，按类跳转设置的入口照常可用。
- **README 按功能整体重写**：从功能罗列改为按场景讲用法，模板系统独立成章，并补齐配置项、方案差异、合并策略与已知边界。

## [早期版本]

> 以下内容按主题归类，保留尚未写入独立版本里程碑的历史记录。

### 代码生成与模板

- 生成改为**模板驱动**：内置模板与用户模板共同构成模板仓库，头部的 `output` / `enabled` / `framework` 决定生成到哪、要不要生成、适用哪个框架；新增产物不再改插件代码。
- 自研**零依赖模板引擎**（Velocity 语法子集）：`#if` / `#foreach` / `#set`、注释、原样块、双引号插值与行级修剪；模型是纯 `Map / List` 树，推导逻辑收在 `util.*`，模板只负责排版。
- 模板按**方案（套）**组织：文件夹名即方案名，选中方案即选中目标框架；用户模板与内置同 `id` 时覆盖内置，删除即回退。
- 模板支持**大括号占位符** `{Model}` / `{tableName}` 等，编译前降级为 `${...}`；模型里没有的 `@DeleteMapping("/{id}")` 等大括号原样保留。
- 模板支持**排版块** `{fields}` / `{accessors}` / `{mapperMethods}` / `{xmlStatements}`，长段落整块复用。
- **项目级模板**：`<工程根>/.batiskit/templates/<方案>/` 与内置、全局模板取并集，随代码进版本库；只能新增方案，重名目录跳过。
- **目录即方案**、包结构由模板的 `output` 路径决定，行为开关全部下线（lombok、swagger、`serialVersionUID`、`@Mapper`、批量方法、日期区间等都写进模板正文）。
- **旧的手写生成器全部删除**，只保留「模板仓库 → 渲染 → `CodeWriter`」一条链路；新增 `TemplateParityTest` 对拍护栏与模板产物 javac 语法解析护栏。
- **生成改为「后台规划 → 变更预览 → 一次可撤销写入」**：按新建 / 合并 / 覆盖 / 无变化分组，可逐文件勾选、按模板整组排除、看行级 diff；落盘在一个写命令里完成。
- **表结构比对**支持双向漂移检测与选择性同步，共用同一份渲染产物清单，不再把已存在的文件误报为「没生成过」。
- **产物来源标记**：新建 Java 文件带 `@Generated` 标记，写入策略可关闭；模板版本与迁移体检对下线模型键给出逐行建议。
- **模板方案导入 / 导出**为自包含的 `*.templateset.xml`，头部注释、字段顺序与正文逐字保留。
- **复制脱敏**：cURL 与还原后的 SQL 在写入剪贴板前遮蔽 password / token / apiKey 等敏感值。
- MyBatis-Plus 实体遇到 `version` 列自动加 `@Version`；`tinyint` 统一映射 Boolean；SQL 保留字按方言加双引号（内置 93 个）。
- 生成 DTO / VO / QueryDTO / 转换器（固定产物），转换器只补缺、按类型安全映射审计字段；分层对象保留全部实际列。
- Rest Controller 可继承抽象基类或生成自包含端点；配置弹窗支持目标框架、模块、包名、命名规则与代码风格。

### Mapper 开发

- **Mapper 重命名与 Find Usages**：语句 id、`namespace`、`resultMap` / `<sql>` 引用与 Java 类型属性接入平台引用体系；接口改名时 XML 文件名跟随，绑定 XML 但缺 `@Mapper` 的接口可 Alt+Enter 补注解。
- **`<sql id>` ↔ `<include refid>`** 双向跳转、补全与重命名联动，短名按当前 namespace 解析、全限定名跨文件解析。
- **静态检查三件套**：参数绑定、语句与接口互查、`${}` 注入风险、返回类型匹配（含分页包装类按泛型实参比对），均带 Alt+Enter 修复；检查口径「宁漏不误」。
- **字段补全与 CRUD 预填**：列候选来自 IDE 数据源、离线快照、实体类与 `resultMap`；首次使用无需先选表，仍不引入 JDBC、不读连接配置。
- **Mapper XML 格式化**：接管 `Ctrl+Alt+L`，支持设置页开关与缩进宽度、保存时格式化、选区格式化；合并后只格式化本次动过的标签。
- **Mapper Code Vision**：接口方法上方显示对应 XML 语句行数，点击跳转。
- 语句互查 quickfix 可在绑定 XML 里生成语句骨架；参数绑定 quickfix 按编辑距离建议改名或补 `@Param`。

### 日志与控制台

- **MyBatis Log 工具窗口**：自动捕获 Run / Debug 日志并把 `?` 还原成可执行 SQL，支持搜索、排序、格式化、复制、EXPLAIN、暂停与文本还原工作台。
- 还原规则覆盖字符串转义、`null`、日期、数值、布尔、枚举与 UUID，并跳过字符串字面量与注释里的 `?`。
- **Grep Console**：按级别着色、关键词片段高亮、规则链过滤（默认关闭）、Grep 子控制台链式过滤、一键只看 ERROR、日志级别统计；表达式预设 / 最近使用、命中计数与片段高亮随后补齐。
- 控制台里的类 / 方法 FQN 与项目相对路径变成可点击跳转的链接。

### 接口与调用链

- **Spring API 工具窗口**：扫描 `@RestController` / `@Controller` / `@Scheduled` 与 Dubbo 服务 / 消费者，复制完整 URL 或 cURL；context path 自动探测（含 Boot 1.x/2.x/3.x、WebFlux 与 Nacos 提示）。
- **接口调试**：列表右键「发送请求…」在 IDE 内编辑方法 / URL / 参数 / 请求头 / 请求体并查看响应，或另存为 `.http` 交给原生 HTTP Client。
- **时序图**：Java PSI + UAST 双路径生成调用链，生命线 / 激活条 / 递归回边，双击箭头跳声明；导出 SVG / PNG / PlantUML / Mermaid，深度、消息上限与噪声过滤可配。
- **SQL 语义解析**：词法级识别表名 / 别名 / 列归属，`别名.` 前缀按对应表给补全候选。

### 编辑器效率

- **String Manipulation**：40 项转换（大小写、命名风格、编解码、排序去重拼接），四个入口共用一份纯逻辑；同一套算法通过 `$str.*` 注入模板模型。
- **GenerateAllSetter**：按类型填可编译的默认值，支持继承、链式 setter 与 Lombok，写回可一次撤销。
- **Rainbow Brackets（初版）**：括号按层级循环着色、XML 尖括号单独处理、语言与文件大小限制、配色在 Color Scheme 中管理。
- **JSON → Java 对象**：多份 JSON 取字段并集与类型收敛，四种注解库可叠加，字段表可编辑 + 实时代码预览，已存在类只补缺。

### 工程协作与平台能力

- **Git Toolbox**：状态 widget、行内 blame、自动 fetch、远程链接、提交信息校验与分支清理；危险操作带二次确认与失败提示。
- **设置整组导入 / 导出 / 恢复默认**：十组偏好打包成 XML，禁用 DOCTYPE 与外部实体；用户模板与项目模板走模板工作台。
- **模块开关**：按 10 个模块整体启停入口与监听，避免与本机同类插件重复。
- Settings 搜索索引、动作图标、平台快捷键、CI 流水线（配置校验 → 测试 → 打包 → 结构校验 → Plugin Verifier → 签名发布）与测试护栏。

### 兼容性与构建

- 表结构改为读取 Database 插件的 PSI 元数据，移除 JDBC 与 `mybatis-generator-core` 依赖；文件合并改用平台 Java / XML PSI，去掉 JavaParser。
- Marketplace 描述以 `plugin.xml` 为唯一来源，change-notes 从本文件抽取；修复旧文案覆盖、description 校验与通知 HTML 转义问题。
- `gradlew` 补执行位并统一 LF，新增 `.gitattributes` 固定行尾；构建由 JDK 21 启动 Gradle，Kotlin 的 JDK 17 toolchain 自动解析。
