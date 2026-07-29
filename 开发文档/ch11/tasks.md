# Skill 技能包系统 Tasks

## 文件清单

| 操作 | 文件 | 职责 |
|------|------|------|
| 新建 | `src/main/java/com/mewcode/skills/SkillMeta.java` | record SkillMeta |
| 新建 | `src/main/java/com/mewcode/skills/SkillSource.java` | enum BUILTIN / USER / PROJECT |
| 新建 | `src/main/java/com/mewcode/skills/Skill.java` | Skill 类（promptBody 可变） |
| 新建 | `src/main/java/com/mewcode/skills/ToolSpec.java` | record ToolSpec |
| 新建 | `src/main/java/com/mewcode/skills/ActiveEntry.java` | record ActiveEntry |
| 新建 | `src/main/java/com/mewcode/skills/SkillParser.java` | parseSkillDir / parseFrontmatter / parseToolJson |
| 新建 | `src/test/java/dev/mewcode/skills/SkillParserTest.java` | 解析路径单测 |
| 新建 | `src/main/java/com/mewcode/skills/Catalog.java` | load / reload / get / list / names / validateTools |
| 新建 | `src/test/java/dev/mewcode/skills/CatalogTest.java` | 三层覆盖单测 |
| 新建 | `src/main/java/com/mewcode/skills/ActiveSkills.java` | ActiveSkills 列表 |
| 新建 | `src/main/java/com/mewcode/skills/Render.java` | renderBody（$ARGUMENTS + allowed_tools 提示） |
| 新建 | `src/main/java/com/mewcode/skills/Adapter.java` | toPromptItems / toPromptEntries |
| 新建 | `src/main/java/com/mewcode/skills/Install.java` | installFromUrl + zip-slip 防护 |
| 新建 | `src/test/java/dev/mewcode/skills/InstallTest.java` | zip-slip / 正常 zip 解压单测 |
| 新建 | `src/main/java/com/mewcode/skills/Executor.java` | execute（inline / fork 分支） |
| 新建 | `src/main/resources/skills/builtin/commit/SKILL.md` | 内置 commit Skill |
| 新建 | `src/main/resources/skills/builtin/review/SKILL.md` | 内置 review Skill |
| 新建 | `src/main/resources/skills/builtin/test/SKILL.md` | 内置 test Skill |
| 修改 | `src/main/java/com/mewcode/tool/ToolRegistry.java` | isSystem 标记 + definitionsFiltered + registerSkillTool |
| 新建 | `src/main/java/com/mewcode/tool/SkillTool.java` | ToolSpec 适配为 Tool（exec command） |
| 新建 | `src/main/java/com/mewcode/tool/LoadSkillTool.java` | LoadSkill 工具实现 |
| 新建 | `src/main/java/com/mewcode/tool/InstallSkillTool.java` | InstallSkill 工具实现 |
| 修改 | `src/main/java/com/mewcode/prompt/Modules.java` | active-skills → skills-catalog 槽位 |
| 修改 | `src/main/java/com/mewcode/prompt/Prompt.java` | buildSystemPrompt 增 catalog 参数 |
| 新建 | `src/main/java/com/mewcode/prompt/SkillsBlock.java` | renderSkillsCatalog / renderActiveSkillsBlock + 桥接类型 |
| 修改 | `src/test/java/dev/mewcode/prompt/PromptTest.java` | 同步 buildSystemPrompt 签名变更 |
| 修改 | `src/main/java/com/mewcode/command/UI.java` | UI 接口新增 4 方法 + NopUI 实现 |
| 修改 | `src/main/java/com/mewcode/command/Builtins.java` | 删 /review、改 handleClear、加 /skill 注册 |
| 新建 | `src/main/java/com/mewcode/command/BuiltinSkill.java` | handleSkill（KindLocal 列表输出） |
| 新建 | `src/main/java/com/mewcode/command/Skills.java` | registerSkillsAsCommands / removeSkillCommands |
| 修改 | `src/main/java/com/mewcode/command/Registry.java` | 按命令标记筛选移除入口 |
| 修改 | `src/main/java/com/mewcode/agent/SessionRuntime.java` | activeSkills 字段 |
| 修改 | `src/main/java/com/mewcode/agent/Agent.java` | catalog 选项 + run 拼装 sys/env + activateSkill/clearActiveSkills |
| 修改 | `src/main/java/com/mewcode/tui/MewCodeModel.java` | Model 持有 catalog/executor + 4 个 UI 方法实现 |
| 修改 | `src/main/java/com/mewcode/MewCode.java` | 启动期接线 |

## T1: skills 包数据结构

**文件**：`SkillMeta.java` / `SkillSource.java` / `Skill.java` / `ToolSpec.java` / `ActiveEntry.java`
**依赖**：无
**步骤**：
1. 定义 `enum SkillSource { BUILTIN, USER, PROJECT }`，`toString()` 返回 lowercase（`"builtin"`/`"user"`/`"project"`）
2. 定义 `record SkillMeta(String name, String description, List<String> allowedTools, String mode, String forkContext, String model)`，加 `default boolean isFork() { return "fork".equals(mode); }`
3. 定义 `record ToolSpec(String name, String description, String inputSchemaJson, List<String> command, Path baseDir)`
4. 定义 `final class Skill { final SkillMeta meta; volatile String promptBody; final Path sourceDir; final SkillSource source; final List<ToolSpec> toolSpecs; ... 构造 + getter }`（`promptBody` 用 `volatile` 因为执行时被重读覆盖）
5. 定义 `record ActiveEntry(String name, String body)`

**验证**：`./gradlew compileJava` 编译通过。

## T2: SKILL.md 与 tool.json 解析

**文件**：`SkillParser.java`
**依赖**：T1，需要 SnakeYAML Engine（已在 build.gradle.kts）与 Jackson（如未在 pom，需要加 `com.fasterxml.jackson.core:jackson-databind`）
**步骤**：
1. `static Skill parseSkillDir(Path dir, SkillSource source) throws SkillParseException`：
   - 读 `<dir>/SKILL.md`（`Files.readString`），找不到抛 `SkillParseException("no SKILL.md in " + dir)`
   - 调 `parseFrontmatterAndBody(data)` → `record FrontmatterResult(SkillMeta meta, String body)`
   - 校验 meta.name 满足正则 `^[a-z][a-z0-9-]*$` 且长度 1-32
   - 校验 meta.description 非空
   - 校验 meta.mode 为 null/"inline"/"fork"；其它值改 inline 并打 warning（`System.err.println(...)`）
   - 校验 meta.forkContext 为 null/"none"/"recent"/"full"
   - 读 `<dir>/tool.json`（不存在则跳过），调 `parseToolJson` 解析 → `List<ToolSpec>`，`baseDir = dir.toAbsolutePath()`
   - 返回 `new Skill(meta, body, dir.toAbsolutePath(), source, toolSpecs)`
2. `static FrontmatterResult parseFrontmatterAndBody(String data)`：
   - 校验起始是 `---\n`
   - 找下一个 `---\n`，frontmatter = 两者之间，body = 之后
   - SnakeYAML Engine `Load.loadFromString(frontmatter)` → `Map<String,Object>`
   - 手动从 Map 提取字段（注意 `allowed_tools` 是下划线键 → `allowedTools`）→ 构造 `SkillMeta`
3. `static List<ToolSpec> parseToolJson(String data, Path baseDir)`：
   - Jackson `ObjectMapper.readTree(data)` 取 `tools` 字段（`{"tools": [...]}`）
   - 遍历每条，取 `name` / `description` / `input_schema`（保存为原始 JSON 字符串）/ `command`（List<String>）
   - 校验每条 name 满足命名规则、command 非空
   - 返回 `List<ToolSpec>`

**验证**：`./gradlew compileJava` 通过。

## T3: 解析单测

**文件**：`SkillParserTest.java`
**依赖**：T2
**步骤**：
1. `testParseSkillDir_Minimal`：在 `@TempDir Path tmp` 下写一个最简 SKILL.md（name+description），断言解析成功
2. `testParseSkillDir_InvalidName`：name 含大写字母，期望抛 `SkillParseException`
3. `testParseSkillDir_WithToolJson`：含合法 tool.json，断言 toolSpecs 解析到位（name/command/baseDir）
4. `testParseSkillDir_NoSkillMD`：缺 SKILL.md 期望抛 `SkillParseException`

**验证**：`./gradlew -Dtest=SkillParserTest test` 通过。

## T4: Catalog 三层加载与覆盖

**文件**：`Catalog.java`
**依赖**：T1, T2
**步骤**：
1. 定义 `class Catalog { ReadWriteLock lock; Map<String, Skill> byName; List<String> order; }`
2. `Catalog()` 构造空
3. `void register(Skill s)`：写锁覆盖、维护 `order` 不重复（覆盖时 order 不变；新增时按 name 字典序插入或追加后 `Collections.sort`）
4. `Optional<Skill> get(String name)`：读锁
5. `List<Skill> list()`：读锁，按 order 输出
6. `List<String> names()`：读锁
7. `static Catalog load(Path workDir)`：
   - 新 catalog
   - `loadBuiltinInto(catalog)` → 通过 classpath 资源加载（T5 完成 builtin 后接入；本任务先留 TODO 桩跳过 builtin）
   - `loadDirInto(catalog, Paths.get(System.getProperty("user.home"), ".mewcode/skills"), USER)`
   - `loadDirInto(catalog, workDir.resolve(".mewcode/skills"), PROJECT)`
8. `static void loadDirInto(Catalog c, Path baseDir, SkillSource source)`：
   - baseDir 不存在静默跳过（`Files.exists` 检查）
   - 用 `Files.list(baseDir)` 遍历直接子目录，每个调 `SkillParser.parseSkillDir` 后 `c.register`；解析失败打 warning 跳过
9. `void reload(Path workDir)`：构造新 catalog（局部变量），加锁原子替换内部 byName/order
10. `record ValidationIssue(String skillName, String toolName) {}`
11. `List<ValidationIssue> validateTools(ToolToolRegistry registry)`：遍历所有 skill 的 allowedTools，逐项查 `registry.get(name)`；未找到记录并返回。**注意**：把 `load_skill` 与 `install_skill` 视为允许引用（与系统工具豁免逻辑一致）

**验证**：`./gradlew compileJava` 通过；先不要在 load 中接入 builtin。

## T5: 内置三个 Skill 的资源文件与 classpath 加载

**文件**：
- `src/main/resources/skills/builtin/commit/SKILL.md`
- `src/main/resources/skills/builtin/review/SKILL.md`
- `src/main/resources/skills/builtin/test/SKILL.md`
- `src/main/java/com/mewcode/skills/BuiltinLoader.java`

**依赖**：T4
**步骤**：
1. 写三个 SKILL.md，frontmatter 内容：
   - commit: name=commit, description=分析 git diff 并生成规范的 commit, allowed_tools=[bash, read_file, grep], mode=inline
   - review: name=review, description=客观审查代码变更与潜在问题, allowed_tools=[read_file, grep, glob, bash], mode=fork, fork_context=none
   - test: name=test, description=运行项目测试并分析失败原因, allowed_tools=[bash, read_file, grep, glob], mode=inline
   正文按 README 描述的 SOP 写：步骤、注意事项、`$ARGUMENTS` 占位符
2. 新建 `BuiltinLoader.java`：
   ```java
   public static void loadBuiltinInto(Catalog c) throws IOException {
       Path cacheRoot = Path.of(System.getProperty("user.home"), ".cache/mewcode/builtin-skills");
       Files.createDirectories(cacheRoot);
       for (String name : List.of("commit", "review", "test")) {
           Path skillDir = cacheRoot.resolve(name);
           Files.createDirectories(skillDir);
           try (InputStream in = BuiltinLoader.class.getResourceAsStream(
                   "/skills/builtin/" + name + "/SKILL.md")) {
               if (in == null) continue;
               Files.copy(in, skillDir.resolve("SKILL.md"), StandardCopyOption.REPLACE_EXISTING);
           }
           try {
               c.register(SkillParser.parseSkillDir(skillDir, SkillSource.BUILTIN));
           } catch (Exception e) {
               System.err.println("builtin skill " + name + " load failed: " + e.getMessage());
           }
       }
   }
   ```
3. 在 `Catalog.load` 中调 `BuiltinLoader.loadBuiltinInto`

**验证**：
- `./gradlew compileJava` 通过
- 写个临时 `main`：`Catalog c = Catalog.load(Path.of(System.getProperty("java.io.tmpdir"))); System.out.println(c.names());` 输出 `[commit, review, test]` （字典序）

## T6: Catalog 单测

**文件**：`CatalogTest.java`
**依赖**：T4, T5
**步骤**：
1. `testLoadCatalog_BuiltinOnly`：用 `@TempDir Path tmp` 当 workDir 跑 `Catalog.load(tmp)`，期望 `names()` 等于 `[commit, review, test]`
2. `testLoadCatalog_UserOverride`：用 `System.setProperty("user.home", tmpHome.toString())` 在测试中临时覆盖 HOME，放一个 commit 目录，期望该目录的 description 覆盖 builtin（测后恢复 user.home）
3. `testLoadCatalog_ProjectOverride`：在 `tmp/.mewcode/skills` 放一个 commit 目录，期望覆盖 user
4. `testValidateTools_MissingTool`：定义一个 skill 用 `NotExist` 工具，期望返回 1 个 issue

**验证**：`./gradlew -Dtest=CatalogTest test` 通过。

## T7: ActiveSkills 列表

**文件**：`ActiveSkills.java`
**依赖**：T1
**步骤**：
1. 定义 `final class ActiveSkills { Object lock; List<ActiveEntry> entries; Map<String,Integer> index; }`
2. 默认构造空
3. `void activate(String name, String body)`：`synchronized(lock)`；若 name 已在 index 中则更新对应 entry 的 body（保持位置不变）；否则追加并写入 index
4. `void clear()`：`synchronized(lock)` 清空两个字段
5. `List<ActiveEntry> snapshot()`：`synchronized(lock)` 拷贝（`new ArrayList<>(entries)`）
6. `List<String> names()`：`synchronized(lock)` 输出顺序快照

**验证**：写一个简单 JUnit 单测覆盖 activate/clear/snapshot 路径，`./gradlew test` 通过。

## T8: Render 渲染

**文件**：`Render.java`
**依赖**：T1
**步骤**：
1. `static String renderBody(Skill s, String args)`：
   - `String body = s.promptBody();`
   - 若 `s.meta().allowedTools()` 非 null 且非空：在 body 前插入提示行（格式见 plan.md F27），用 `\n\n---\n\n` 分隔
   - 若 `body.contains("$ARGUMENTS")`：`body = body.replace("$ARGUMENTS", args)`
   - 否则若 `args != null && !args.isBlank()`：`body += "\n\n## User Request\n\n" + args`
   - 返回 body
2. 单测 `RenderTest`：覆盖 4 种组合（有/无 placeholder × 有/无 args）

**验证**：`./gradlew -Dtest=RenderTest test` 通过。

## T9: prompt 包适配器

**文件**：`Adapter.java`
**依赖**：T4, T7
**步骤**：
1. 在 skills 包定义 `record PromptItem(String name, String description) {}` 与 `record PromptEntry(String name, String body) {}`（避免反向依赖 prompt 包）
2. 在 `Catalog` 加 `List<PromptItem> toPromptItems()`：按 order 输出
3. 在 `ActiveSkills` 加 `List<PromptEntry> toPromptEntries()`：按 snapshot 顺序输出

**验证**：`./gradlew compileJava` 通过。

## T10: prompt 模块槽位重命名

**文件**：`Modules.java`
**依赖**：无
**步骤**：
1. 把 `PRIO_ACTIVE_SKILLS = 90` 重命名为 `PRIO_SKILLS_CATALOG = 90`
2. `optionalModules(String instructions, String memory)` 改签名为 `optionalModules(String instructions, String memory, String skillsCatalog)`
3. 模块名由 `"active-skills"` 改为 `"skills-catalog"`，content 取 `skillsCatalog` 参数

**验证**：`./gradlew compileJava`——错误应只出现在 `Prompt.java` 上（它还用着旧签名），下一任务修复。

## T11: prompt 新增 Skill 渲染函数

**文件**：`SkillsBlock.java`
**依赖**：T10
**步骤**：
1. 定义 `record SkillCatalogItem(String name, String description) {}` 与 `record ActiveSkillEntry(String name, String body) {}`
2. `static String renderSkillsCatalog(List<SkillCatalogItem> items)`：items 空返回 `""`；否则输出：
   ```
   ## Available Skills

   - <name>: <description>
   ...

   Call the LoadSkill tool with {"name": "<skill_name>"} to activate a skill's full SOP and specialized tools before executing it.
   ```
3. `static String renderActiveSkillsBlock(List<ActiveSkillEntry> entries)`：entries 空返回 `""`；否则输出：
   ```
   ## Active Skills

   ### Skill: <name>

   <body>

   ### Skill: <name>

   <body>
   ```

**验证**：`./gradlew compileJava` 通过 `SkillsBlock.java`；`Prompt.java` 仍待修。

## T12: buildSystemPrompt 签名更新

**文件**：`Prompt.java`
**依赖**：T10, T11
**步骤**：
1. `buildSystemPrompt(String instructions, String memory)` 改为 `buildSystemPrompt(String instructions, String memory, String skillsCatalog)`
2. 内部把第三参数传给 `Modules.optionalModules`

**验证**：`./gradlew compileJava` 全包通过。

## T13: prompt 单测同步

**文件**：`PromptTest.java`
**依赖**：T12
**步骤**：
1. 所有 `buildSystemPrompt(X, Y)` 调用替换为 `buildSystemPrompt(X, Y, "")`（或必要场景传入非空 catalog 文本，新增 1 个用例覆盖）
2. 新增 `testRenderSkillsCatalog_NonEmpty / _Empty` 与 `testRenderActiveSkillsBlock_NonEmpty / _Empty`

**验证**：`./gradlew -Dtest=PromptTest test` 全部通过。

## T14: ToolRegistry 系统工具支持

**文件**：`ToolRegistry.java` + 6 个内置工具 + MCP 适配
**依赖**：无
**步骤**：
1. `Tool` 接口新增 `default boolean isSystem() { return false; }`；6 个内置工具与 MCP 适配器无需改动（沿用默认）
2. `ToolRegistry.definitionsFiltered(List<String> allowed): List<Map<String, Object>/*tool schema*/>`：按 order 遍历，name 在 allowed 集合内 OR `tool.isSystem()` 为 true 时纳入
3. `ToolRegistry.registerSkillTool(Tool t)` —— 重复名静默覆盖（不维护 order 中重名）

**验证**：`./gradlew compileJava`，原 6 个工具与 mcp 适配编译通过。`./gradlew -Dtest=ToolRegistryTest test`（如已有）通过。

## T15: ToolSpec 适配为 Tool

**文件**：`SkillTool.java`
**依赖**：T1, T14
**步骤**：
1. 定义 `final class SkillTool implements Tool`，构造接受 name / description / inputSchemaJson / command / baseDir
2. Name/Description/Parameters/readOnly(false)/isSystem(false)/execute
3. `execute(JsonNode args)`：
   - 把 args 序列化成 JSON 写入子进程 stdin（`process.getOutputStream()`）
   - `ProcessBuilder pb = new ProcessBuilder(command).directory(baseDir.toFile()).redirectErrorStream(true);`
   - `Process p = pb.start();` 写入 stdin → `p.waitFor(30, TimeUnit.SECONDS)`，超时调 `p.destroyForcibly()`
   - 读 stdout 全部字节当作结果文本；exit code 非 0 视为失败（结果文本前缀 `[exit %d]`）
4. 因 tool 包不应反向依赖 skills 包，工厂方法接收原始字段：`public static Tool fromSpec(String name, String desc, String schemaJson, List<String> command, Path baseDir)`

**验证**：写一个最小单测，模拟一个 `echo "ok"` 的 shell 脚本，断言 `execute` 返回 `"ok"`。

## T16: LoadSkill 工具

**文件**：`LoadSkillTool.java`
**依赖**：T4, T7, T14, T15
**步骤**：
1. 定义 `final class LoadSkillTool implements Tool` 持有 `Catalog catalog`、`ActiveSkills active`、`ToolToolRegistry registry`
2. `name() = "load_skill"`；`description()` 写明用途
3. `schema()` 返回 `{"type":"object","properties":{"name":{"type":"string","description":"Skill name to activate"}},"required":["name"]}`（字符串字面量或 Jackson 构造）
4. `readOnly() = true`（只动 Agent 自己状态，无外部副作用）；`isSystem() = true`
5. `execute(JsonNode args)`：
   - 取 `args.get("name").asText()`
   - `Optional<Skill> opt = catalog.get(name);` 空返回结构化错误 `unknown skill: <name>`
   - 从磁盘 `<skill.sourceDir>/SKILL.md` 重读，更新 body；失败回退到 `skill.promptBody()` 并打 warning
   - `active.activate(skill.meta().name(), freshBody)`
   - 注册 `skill.toolSpecs()`：`registry.registerSkillTool(SkillTool.fromSpec(...))`
   - 返回 `new Result("Skill " + name + " activated. SOP pinned to env context. " + n + " specialized tools registered.")`

**验证**：`./gradlew compileJava` 通过。

## T17: InstallSkill 工具

**文件**：`InstallSkillTool.java`
**依赖**：T18（InstallSkillTool 是薄壳，调 Install）
**步骤**：
1. 定义 `final class InstallSkillTool implements Tool` 持有 `Catalog catalog`、`Path workDir`
2. `name() = "install_skill"`；`description()` 写明用途与限制
3. `schema()`：`{"type":"object","properties":{"source":{"type":"string","description":"URL of a Skill zip"}},"required":["source"]}`
4. `readOnly() = false`；`isSystem() = false`（受权限模式约束）
5. `execute(JsonNode args)`：调 `Install.installFromUrl(ctx, source, catalog, workDir)`，返回成功消息 `Skill <name> installed to ~/.mewcode/skills/<name>.`

**验证**：`./gradlew compileJava` 通过。本工具的功能在 T18 跑完后再做集成测试。

## T18: installFromUrl 与 zip-slip 防护

**文件**：`Install.java`
**依赖**：T4
**步骤**：
1. `static String installFromUrl(CancelToken ctx, String source, Catalog catalog, Path workDir) throws IOException`：
   - `HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(60)).build();`
   - `HttpRequest req = HttpRequest.newBuilder(URI.create(source)).GET().build();`
   - `HttpResponse<InputStream> resp = client.send(req, BodyHandlers.ofInputStream());`
   - 读取流到临时文件，限制 50 MB（超出 close stream 报错）
   - `try (ZipFile zip = new ZipFile(tempFile.toFile())) { ... }`
   - 计算顶层目录名 = 所有条目共同前缀的第一段；校验满足 `^[a-z][a-z0-9-]*$`
   - 遍历条目：拒绝 `..`、`/` 开头、绝对路径（`Path.of(entry.getName()).isAbsolute()`）、symlinks（zip ExternalAttributes 中 unix-mode 含 symlink 位则拒绝）
   - 解压到 `~/.mewcode/skills/<topDir>/`
   - 调 `catalog.reload(workDir)`
   - 返回 `topDir`
2. 单测 `testInstallFromUrl_ZipSlip`：构造恶意 zip 含 `../../bad`，期望抛 `IOException` 且 message 含 `"unsafe path"`
3. 单测 `testInstallFromUrl_Happy`：用 `com.sun.net.httpserver.HttpServer`（JDK 自带）起一个返回正常 zip 的 server，断言 `catalog.get(topDir).isPresent()` 在调用后成立

**验证**：`./gradlew -Dtest=InstallTest test` 通过。

## T19: Skill Executor (inline + fork)

**文件**：`Executor.java`
**依赖**：T7, T8, T14
**步骤**：
1. 定义 `final class Executor { Catalog catalog; ActiveSkills active; ToolToolRegistry registry; Provider provider; PermissionEngine engine; String version; SessionRuntime runtime; }`
2. 构造函数注入所有依赖
3. `void execute(CancelToken ctx, UI ui, String name, String args)`：
   - `Optional<Skill> opt = catalog.get(name);` 为空 → `ui.error("skill not found: " + name)`，返回
   - 重读 SKILL.md 更新 body（失败回退）
   - `String rendered = Render.renderBody(skill, args);`
   - if `!skill.meta().isFork()`: `ui.injectAndSend("/" + name, rendered);` 返回
   - else (fork)：
     - 构造子 Conversation：按 forkContext (`"none"` / `"recent"` / `"full"`)
       - none: 仅 user 消息 = rendered
       - recent: 调 `ui.recentMessages(5)`（新增 UI 方法）拷贝再追加 user 消息
       - full: **本期决议**：与 recent 等价处理并 `System.err.println` warning 提示，留待 ch12+ 真正接入 compact 摘要管道
     - 选 provider：默认 `e.provider`；`skill.meta().model()` 非空时 `ProviderFactory.create(...)` 重新构造（Main 已有相同代码可复用）
     - 子 registry：通过 `agent.Agent.builder().filteredAllowedTools(skill.meta().allowedTools())` 选项让子 Agent 在选 defs 时调 `registry.definitionsFiltered`
     - 子 Conversation：`Conversation forkConv = new Conversation();` 填入构造好的初始消息
     - `Agent forkAgent = Agent.builder().provider(provider).registry(e.registry).version(e.version).engine(e.engine).runtime(forkRuntime).filteredAllowedTools(skill.meta().allowedTools()).build();`
     - 起一条 `forkAgent.run(ctx, forkConv, PermissionMode.DEFAULT)`，遍历 `BlockingQueue<RunEvent>`；累积 usage、提取最终 assistant text；最大 25 轮兜底
     - usage 累加到主 runtime
     - `String finalText = ...`；若失败：`String.format("[skill %s failed: %s]", name, reason)`
     - `ui.appendAssistantMessage(finalText)`
4. 新增 `Agent.Builder.filteredAllowedTools(List<String> allowed)` 选项；在 `run` 的 defs 选取处，若 allowed 非空，调 `registry.definitionsFiltered(allowed)` 代替 `registry.getAllSchemas(protocol)`

**验证**：`./gradlew compileJava` 通过；后续端到端 tmux 跑通 /review。

## T20: command UI 接口扩展

**文件**：`UI.java`
**依赖**：无（在 T19 前可独立完成）
**步骤**：
1. UI 接口新增 6 个方法：
   ```java
   List<SkillSummary> listCatalogSkills();
   List<String> listActiveSkills();
   void clearActiveSkills();
   void appendAssistantMessage(String text);
   List<Message> recentMessages(int n);  // fork forkContext=recent 用
   List<Message> allMessages();          // fork forkContext=full 用
   ```
2. 定义 `record SkillSummary(String name, String description, String source, String mode)`（放在 command 包，避免 skills 依赖 command）
3. `NopUI` 提供零值实现：`listCatalogSkills` → `List.of()`；`listActiveSkills` → `List.of()`；`clearActiveSkills` → 空实现；`appendAssistantMessage` → 空实现；`recentMessages` / `allMessages` → `List.of()`

**验证**：`./gradlew compileJava` 通过 command 包。

## T21: command/Builtins.java 改动

**文件**：`Builtins.java`
**依赖**：T20
**步骤**：
1. 删除 `Command.builder().name("review")...` 整段注册块（与对应的 `handleReview` 函数文件——如有，标记 TODO 或一并清理）
2. 修改 `handleClear`：在 `ui.clearAndNewSession()` 之后追加一行 `ui.clearActiveSkills();`
3. 新增 register 块：
   ```java
   Command.builder().name("skill").description("列出已加载的 Skill")
          .kind(Kind.LOCAL).handler(BuiltinSkill::handleSkill).build()
   ```

**验证**：`./gradlew compileJava` 通过；如果有 review 单测，要么更新要么删除。

## T22: handleSkill 实现

**文件**：`BuiltinSkill.java`
**依赖**：T20
**步骤**：
1. `static void handleSkill(CancelToken ctx, UI ui)`：
   - `List<SkillSummary> skills = ui.listCatalogSkills();`
   - 空时 `ui.println("No skills loaded.");`
   - 否则：
     - 先 `ui.println(String.format("Available skills (%d):", skills.size()));`
     - 按 name 字典序逐条 `ui.println(String.format("  /%-20s %s", s.name(), s.description()));`（每条独立 println 避免 noticeBlock 多行渲染产生空白）
     - 末尾 `ui.println("Type /<skill-name> to invoke a skill.");`
   - 不展示 source / mode 元信息——本期保持精简，开发者需要时直接读 SKILL.md

**验证**：`./gradlew test`（如果新增了相应单测）。

## T23: registerSkillsAsCommands

**文件**：`Skills.java`
**依赖**：T20, T22
**步骤**：
1. 命令标记机制：在 `Command` record / 类新增字段 `boolean isSkill`（或单独维护 set，加字段最简）。修改 ch10 `Command.java` 增加该字段（默认 false）
2. 定义 `interface SkillRunner { void execute(CancelToken ctx, UI ui, String name, String args); }`
3. `static void registerSkillsAsCommands(Registry reg, List<SkillSummary> items, SkillRunner executor)`：
   - 遍历 items，每个 register 一条：
     ```java
     final String skillName = item.name();
     reg.register(Command.builder()
         .name(skillName)
         .description(item.description() + " [skill]")
         .kind(Kind.PROMPT)
         .isSkill(true)
         .handler((ctx, ui) -> executor.execute(ctx, ui, skillName, ""))
         .build());
     ```
4. `static void removeSkillCommands(Registry reg)`：遍历 reg 内部 map，删除 `isSkill == true` 的条目

注：Registry 内部存储要支持 range/delete 操作；可能需要扩展 ch10 的 Registry.java（T24）。

**验证**：`./gradlew compileJava` 通过。

## T24: command.Registry 删除 API

**文件**：`Registry.java`
**依赖**：T23
**步骤**：
1. 检查 ch10 现有 Registry 是否暴露足够 API；如未提供按条件删除，新增：
   - `void removeIf(Predicate<Command> pred)`：按谓词删除（同时清 byName + byAlias + list 序）
2. 在 `Skills.removeSkillCommands` 中调 `reg.removeIf(Command::isSkill)`

**验证**：`./gradlew -Dtest=RegistryTest test` 通过。

## T25: SessionRuntime activeSkills 字段

**文件**：`SessionRuntime.java`
**依赖**：T7
**步骤**：
1. SessionRuntime 增加字段 `ActiveSkills activeSkills`
2. 构造函数初始化 `this.activeSkills = new ActiveSkills();`
3. `resetForNewSession` 增加：`if (activeSkills != null) activeSkills.clear();`
4. 由于 agent 包反向引入 skills 包会有依赖循环（`skills.Executor` 依赖 `agent.SessionRuntime`）；解决方法：把 `ActiveSkills` 类型放到 agent 包下；或定义在 skills 包，agent 包 import 它（agent 已可以 import skills 包，没有循环——只要 skills 包不 import agent 包）。为简单起见，`Executor` 需要的 runtime 字段单独通过函数参数传递，不直接 import `agent.SessionRuntime`；让 `skills.Executor` 持有 `ActiveSkills` 而非 `SessionRuntime`

**重新设计**：
- skills 包不 import agent
- `agent.SessionRuntime` 持有 `ActiveSkills` 字段
- `skills.Executor` 通过 `ActiveSkills` 操作激活态（不直接持有 `SessionRuntime`）

**验证**：`./gradlew compileJava` 通过 agent 包。

## T26: Agent 拼装 sys / env 改动

**文件**：`Agent.java`
**依赖**：T9, T12, T25
**步骤**：
1. 新增 `Builder.catalog(Catalog c)`：设置 `agent.catalog`
2. 新增 `Builder.filteredAllowedTools(List<String> allowed)`：设置 `agent.allowedTools`
3. Agent 增加字段：`Catalog catalog`、`List<String> allowedTools`
4. 新增方法 `activateSkill(String name, String body)`，调 `runtime.activeSkills().activate(...)`
5. 新增方法 `clearActiveSkills()`
6. `run` 内每轮重建：
   ```java
   String catalogText = "";
   if (catalog != null) {
       List<SkillCatalogItem> items = catalog.toPromptItems().stream()
           .map(it -> new SkillCatalogItem(it.name(), it.description()))
           .toList();
       catalogText = Prompt.renderSkillsCatalog(items);
   }
   String sys = Prompt.buildSystemPrompt(instructionText, memoryText, catalogText);

   String envBase = Environment.gather(...).render();
   String envSkills = "";
   if (runtime != null && runtime.activeSkills() != null) {
       List<ActiveSkillEntry> entries = runtime.activeSkills().toPromptEntries().stream()
           .map(e -> new ActiveSkillEntry(e.name(), e.body()))
           .toList();
       envSkills = Prompt.renderActiveSkillsBlock(entries);
   }
   String envText = envBase;
   if (!envSkills.isEmpty()) envText += "\n\n" + envSkills;
   ```
7. defs 选择：
   ```java
   List<Map<String, Object>/*tool schema*/> defs = registry.getAllSchemas(protocol);
   if (mode == PermissionMode.PLAN) defs = registry.readOnlyDefinitions();
   if (allowedTools != null && !allowedTools.isEmpty())
       defs = registry.definitionsFiltered(allowedTools);
   ```

**验证**：`./gradlew compileJava` 通过；既有单测通过（`./gradlew -Dtest=AgentRuntimeTest test`）。

## T27: TUI Model 与 UI 实现

**文件**：`MewCodeModel.java` + 相关
**依赖**：T20, T25
**步骤**：
1. Model 持有 `Catalog catalog`、`Executor executor`
2. `new MewCodeModel(` 接受 catalog/executor 参数
3. 实现 UI 接口的 6 个新方法：
   - `listCatalogSkills()`：从 catalog 转换
   - `listActiveSkills()`：从 `runtime.activeSkills().names()`
   - `clearActiveSkills()`：`runtime.activeSkills().clear()`
   - `appendAssistantMessage(text)`：追加到当前 conversation 与会话存档
   - `recentMessages(n)` / `allMessages()`：从当前 conversation 取
4. 注意：`UI.injectAndSend` 已有，不重写

**验证**：`./gradlew compileJava` 通过 tui 包；既有 tui 单测通过。

## T28: MewCode.java 接线

**文件**：`MewCode.java`
**依赖**：T1-T27
**步骤**：
1. import skills 包
2. 构造 `Catalog catalog = Catalog.load(workDir);`
3. 构造 `ActiveSkills activeSkills` 后 attach 到 `SessionRuntime`
4. 注册 `LoadSkillTool` / `InstallSkillTool` 到 `ToolRegistry`
5. 调 `List<ValidationIssue> issues = catalog.validateTools(toolReg);`；遍历 issues 打 stderr 并把不合格 skill 从 catalog 移除
6. 构造 `Executor executor = new Executor(catalog, activeSkills, toolReg, provider, eng, version, ...);`
7. 调 `Commands.registerBuiltins(cmdReg)`（已有，删 /review 后内置 11 条）
8. 调 `Skills.registerSkillsAsCommands(cmdReg, catalog 转换的 summary, executor)`
9. `new MewCodeModel(` 传 catalog/executor
10. Agent builder 附 `.catalog(catalog)`

**验证**：`./gradlew shadowJar` 全包编译通过；`./gradlew compileJava` (代码风格由 IDE 保证) 无新增警告。

## T29: 启动冒烟

**文件**：无
**依赖**：T28
**步骤**：
1. 在 tmux 内：`./gradlew shadowJar && java -jar build/libs/mewcode.jar`，期望启动 banner 正常、状态栏正常
2. 键入 `/help`，期望输出含 `/skill` 行、不含独立 `/review` 行、含 `/commit [skill]` `/review [skill]` `/test [skill]` 三行
3. 键入 `/skill`，期望输出三行（commit/review/test，source=builtin）
4. ctrl+c 退出

**验证**：观察输出符合上述期望；任何 panic / 未捕获异常或缺失都修正后重测。

## T30: 端到端验证场景

按 checklist.md 中端到端场景章节，在 tmux 里实跑全套流程。

## 执行顺序

```
T1 → T2 → T3
  → T4 (依赖 T1,T2) → T5 (依赖 T4) → T6 (依赖 T4,T5)
  → T7 (依赖 T1) → T8 (依赖 T1) → T9 (依赖 T4,T7)

T10 → T11 (依赖 T10) → T12 (依赖 T10,T11) → T13 (依赖 T12)

T14 → T15 (依赖 T1,T14) → T16 (依赖 T4,T7,T14,T15) → T17 (依赖 T18)
T18 (依赖 T4)

T20 → T21 (依赖 T20) → T22 (依赖 T20) → T23 (依赖 T20,T22) → T24 (依赖 T23)

T25 (依赖 T7) → T26 (依赖 T9,T12,T25) → T27 (依赖 T20,T25)

T19 (依赖 T7,T8,T14) → T28 (依赖 T1-T27)

T29 (依赖 T28) → T30
```

可并行：T1-T9 内部链；T10-T13 链；T14-T18 链；T20-T24 链 —— 这四条链彼此独立直到 T25 起开始合流。但本期由单一会话顺序执行，避免合并冲突。