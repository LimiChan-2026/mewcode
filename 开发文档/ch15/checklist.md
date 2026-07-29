# Agent Team Checklist

> 每一项通过运行代码或观察行为来验证,聚焦系统行为而非实现细节。

## 实现完整性

- [x] `TeamManager` 可被实例化:`new TeamManager(home, root, wtMgr, taskMgr, nameReg)` 返回非 null(验证:`TeamManagerTest`)
- [x] `TeamManager.create("demo", "")` 在 `~/.mewcode/teams/demo/config.json` 落地(验证:`TeamManagerTest`)
- [x] `TeamManager.create("foo bar/baz", "")` sanitize 后路径为 `~/.mewcode/teams/foo-bar-baz/`(验证:`TeamManagerTest`)
- [x] 同名 Team 第二次 create 自动后缀 `-2`(验证:`TeamManagerTest`)
- [x] `BackendType` 三个值齐全:`TMUX` / `ITERM2` / `IN_PROCESS`(验证:`BackendTypeTest`)
- [x] `BackendDetector.detect()` 在 `$TMUX` 设置时返回 `TMUX`;无后端环境/命令时返回 `IN_PROCESS`(验证:`BackendDetectorTest` 注入环境和命令探测器)
- [x] `Mailbox.write` + `Mailbox.read` 一进一出消息字段一致(验证:`MailboxTest`)
- [x] mailbox 使用 OS 独占锁；进程退出后可重获，活跃租约不可抢占，旧 owner 延迟 close 不会删除替换锁(验证:`FileLockTest`)
- [x] `AgentNameRegistry.register("alice", "agent-123")` 后可双向解析且替换映射不残留(验证:`AgentNameRegistryTest`)
- [x] `Store.create` 返回的 task id 形如 `task_<6位 hex>`(验证:`StoreTest`)
- [x] `Store.update(id, new Patch(..., addBlockedBy=[other], ...))` 同时给 other 任务的 `blocks` 加上 id(验证:`StoreTest`)
- [x] `Store.list(new Filter(Optional.of(PENDING)))` 返回结果带 `isReady` 字段,反映 blockedBy 是否全 completed(验证:`StoreTest`)
- [x] `Coordinator.isEnabled` 在 feature flag 关 + 环境变量开时返回 false(验证:`CoordinatorTest`)
- [x] `Coordinator.allowedTools()` 含 `bash` 不含 `write_file` / `edit_file`(验证:`CoordinatorTest`)
- [x] teammate 过滤结果含 `TeamTaskCreate` / `TeamTaskGet` / `TeamTaskList` / `TeamTaskUpdate` / `TeamSendMessage`(验证:`ToolFilterTest`)
- [x] 非 teammate 过滤结果不含上述 5 个协作工具(验证:`ToolFilterTest`)
- [x] 后台 Agent 的 `TaskGet` / `TaskList` / `SendMessage` / `TaskStop` 与 7 个 `Team*` 工具可同时注册且重复名快速失败(验证:`ToolNamespaceTest`)
- [x] `Team.addMember` 与 `Team.setMemberActive` 修改前重读 disk，跨实例交错写不丢成员状态(验证:`TeamManagerTest`)

## 集成

- [x] `Agent` 工具不带 `teamName` 时走 ch13 原路径,行为不变(验证:`AgentToolTest`、`AgentToolIntegrationTest`)
- [x] `Agent` 工具带 `teamName="demo"` 时通过 `BackendFactory` 调用所选 `Backend.spawn`(验证:`AgentToolTeamIntegrationTest`)
- [x] Team 启动创建 worktree 路径 `.mewcode/worktrees/team-demo+alice`(验证:`AgentToolTeamIntegrationTest`)
- [x] backend spawn 后 `team.members` 含 alice,真实 backend/agentId 持久化到 `config.json`(验证:`AgentToolTeamIntegrationTest`)
- [ ] in-process 后端的队员 ctx 含 TeammateContext,其 backendType=IN_PROCESS;该队员调用 `Agent(teamName=...)` 被拒绝并抛 `InProcessTeammateNoSpawnException`(验证:集成测试)
- [x] 队员自治循环读取 mailbox 未读消息,以 `<incoming-messages>` reminder 注入到 LLM 输入(验证:`TeamMemberRunnerTest`)
- [x] 队员收到 `plan_approval_response(approve=true)` 后 `agent.permissionMode` 切换到 DEFAULT(验证:`TeamMemberRunnerTest`、`SendMessageToolTest`)
- [x] in-process 队员完成后 `onTaskDone` 路径把 Team config 中成员置为 `isActive=false`(验证:`TeamManagerTest`)
- [x] 队员 idle 后 Lead mailbox 收到 `summary="<name> idle"` 消息(验证:`TeamManagerTest`)
- [x] `TeamSendMessage(to="alice", ...)` 在 alice 已 idle 且为 in-process 后端时,通过 `taskManager.sendMessage` 续派；消息同时持久化到 mailbox(验证:`SendMessageToolTest`)
- [ ] 所有 Team 队员一律 `dontAsk=true`(覆盖角色 frontmatter 的 permissionMode),子进程没人能应答 ApprovalRequest 不会卡死(验证:用 `permissionMode: default` 的角色派队员让她调 bash,实跑断言任务正常完成,而不是卡在 Ask)
- [ ] Pane 后端 spawn 时 `initialPrompt` 通过预写入 mailbox(type=text, from=lead)送达,子进程不需要走 CLI 参数(验证:tmux 实跑,在 spawn 完检查 alice mailbox 已有一条 from=lead 的初始任务)
- [x] Pane 后端子进程命令行含 `--agent-id <id>`、worktree/session/agent type 参数且不携带 prompt(验证:`TmuxBackendTest`)
- [x] `TeamMemberRunner` 走非 TUI 自治循环——读 mailbox → `runToCompletion` → Plan 切换/通知 Lead → shutdown ack(验证:`TeamMemberRunnerTest`)
- [ ] Lead mailbox watcher 每秒轮询所有 Team 的 lead.json,把未读消息转 `<team-update>` reminder 推 pendingReminders + 给 `leadMailQueue` 发信号(验证:tmux 实跑后看 alice 发完 idle 通知 1 秒内 mailbox 的 unread 归零、read 累加)
- [ ] Lead 在 `SessionState.IDLE` 时收到 `LeadMailEvent`,TUI 调 `beginAutonomousTurn` 合成 user 消息自动开新轮(验证:tmux 实跑——派完队员等他完成,Lead 不需要用户输入就自动出现 `[team-update]...` 行 + Synthesis 回复)
- [ ] `/team list` 输出含 `~/.mewcode/teams/` 下所有 Team(验证:TUI 实跑)
- [x] `TeamManager.delete("demo", true)` 在 in-process 后端停止任务并清 worktree、Team 目录(验证:`AgentToolTeamIntegrationTest`;pane kill 仍见下方平台实跑)
- [ ] 沙箱开放 `/tmp` 与 `/private/tmp`(macOS 真实路径)作为白名单——write_file/edit_file 可写 `/tmp/foo.txt`,但 `/etc/passwd` 仍拒(验证:单测 `SandboxTest.testContains` 含两组用例)

## 编译与测试

- [x] `.\gradlew.bat shadowJar --no-daemon` 无错误(2026-07-29,exit 0,生成 `build/libs/mewcode.jar`)
- [x] `.\gradlew.bat dependencies --write-locks --no-daemon` 依赖解析与锁定无错误(2026-07-29,exit 0,生成 `gradle.lockfile`)
- [x] `.\gradlew.bat clean test shadowJar --no-daemon` 全部通过(2026-07-29,76 suites / 319 tests / 0 failures)
- [x] `classes` / `testClasses` 均通过(由上述 clean test 执行)——本项目当前未配置 Spotless/SpotBugs 插件,以编译和测试替代

## 端到端场景(tmux 实跑)

> 这是本章的核心验收场景,必须在真实 tmux 会话内手动跑一遍。
>
> 2026-07-29 验证环境为 Windows，未安装/运行 tmux 与 iTerm2；因此下列
> 平台实跑项保持未勾选。对应命令构造、参数转义、in-process spawn、Team
> 成员自治循环与故障路径已有自动化测试，但不能替代 macOS/Linux 真实 pane 验收。

**场景 1:tmux 后端,Team 全生命周期**

环境准备:
- macOS / Linux
- tmux 已安装
- JDK 21 安装
- 当前不在 mewcode 进程内,准备开新 tmux 会话

步骤:
- [ ] `tmux new-session -s ch15-test` 进入新 tmux 会话
- [ ] `cd /path/to/mewcode && ./gradlew shadowJar --no-daemon`(预编译,加快冷启动)
- [ ] `java -jar build/libs/mewcode.jar` 启动 TUI;启动消息显示一切正常,无 ch15 相关 error
- [ ] 在 TUI 输入:「创建一个名为 demo 的团队」
  - 预期:Agent 调 `TeamCreate(teamName="demo")`;返回 `{"teamName":"demo","backend":"tmux","configPath":"..."}`
  - 验证:`ls ~/.mewcode/teams/demo/config.json` 存在;`cat config.json` 中 `backend` 字段为 `tmux`
- [ ] 在 TUI 输入:「派 alice 用 general-purpose 角色,在 worktree 里跑 `echo hello > /tmp/test_alice.txt && pwd > /tmp/test_alice_pwd.txt`」
  - 预期:Agent 调 `Agent(teamName="demo", subagentType="general-purpose", name="alice", prompt="...")`
  - 验证 a:tmux 自动 split 出右侧 pane(`tmux list-panes -F "#{pane_id} #{pane_current_command}"` 看到新 pane)
  - 验证 b:新 pane 内**显示自治循环日志流**(`[team-member] alice · team=demo · agent=... · cwd=...` 起始行 + Agent 工具调用打印,**不是** mewcode TUI 框)
  - 验证 c:`ls /path/to/mewcode/.mewcode/worktrees/team-demo+alice/` 目录存在
  - 验证 d:等待 30 秒,`cat /tmp/test_alice.txt` 内容为 `hello`
  - 验证 e:`cat /tmp/test_alice_pwd.txt` 内容为 worktree 路径(`.../team-demo+alice`)
  - 验证 f:`cat ~/.mewcode/teams/demo/config.json` 中 `members` 数组含 alice,`backendType="tmux"`,`paneId` 非空
  - 验证 g:`~/.mewcode/teams/demo/mailbox/<aliceAgentId>.json` 中应已含一条 from=lead 的 text 消息——Pane 后端的 initialPrompt 预写入证据
- [ ] 在 TUI 输入 `/team info demo`
  - 预期:输出含 alice 行,显示 worktree、paneId、isActive 状态
- [ ] 在 TUI 输入:「给 alice 发消息,让她再写一行 world 到 /tmp/test_alice.txt」
  - 预期:Agent 调 `TeamSendMessage(to="alice", summary="append world", message="...")`
  - 验证 a:alice pane 被唤醒(`tmux send-keys` 触发,pane 显示新内容)
  - 验证 b:30 秒内,`cat /tmp/test_alice.txt` 看到第二行 `world`
- [ ] 等待 alice 任务自然结束(或在 TUI 输入 `/team kill alice` 终止)
  - 验证 a:`cat ~/.mewcode/teams/demo/config.json` 中 alice 的 `isActive` 为 `false`(跨进程 reload 修复——alice 子进程的 `setMemberActive(false)` 必须真的反映到 disk;早期 bug 是静默 no-op)
  - 验证 b:Lead 的 mailbox(`cat ~/.mewcode/teams/demo/mailbox/lead.json`)含一条 `summary` 含 `idle` 的消息,且 1-2 秒后该消息 `read=true`(watcher 已消费)
  - 验证 c:Lead 屏幕**不需要用户输入**自动出现 `● [team-update] 队员发来新消息...` 文本块 + 紧接的 Synthesis 回复(自动唤醒)
- [ ] 在 TUI 输入 `/team delete demo --force`
  - 验证 a:`ls ~/.mewcode/teams/` 无 `demo` 目录
  - 验证 b:`ls /path/to/mewcode/.mewcode/worktrees/` 无 `team-demo+alice`
  - 验证 c:`tmux list-panes` 只剩 Lead pane,alice 的 `%1` 被 `backend.kill` 干掉了

**场景 2:in-process 后端实跑**

环境准备:
- `unset TMUX TERM_PROGRAM`(确保 detect 选 IN_PROCESS)
- 在非 tmux 终端窗口内

步骤:
- [ ] 启动 `java -jar build/libs/mewcode.jar`(同会话已 unset 上述变量)
- [ ] 在 TUI 输入:「创建 inproc 团队」
  - 验证:`cat ~/.mewcode/teams/inproc/config.json` 中 `backend` 为 `in-process`
- [ ] 在 TUI 输入:「派 bob 用 general-purpose,在 worktree 里 `echo step1 > /tmp/bob.txt`」
  - 验证:无新终端窗口/pane 出现(同进程 virtual thread)
  - 验证:`/tmp/bob.txt` 内容 `step1`
- [ ] 等 bob 结束(`/team info inproc` 看 isActive=false)
- [ ] 在 TUI 输入:「给 bob 发消息让他再加一行 step2」
  - 验证:`/tmp/bob.txt` 多一行 `step2`
  - 验证:`/team info inproc` 看 bob 在 active → idle 反复变化
- [ ] `/team delete inproc --force` 清理

**场景 3:Coordinator Mode 实跑**

环境准备:
- `.mewcode/config.yaml` 加 `features:\n  coordinator_mode: true`(snake_case,不是 camelCase)
- 设环境变量 `MEWCODE_COORDINATOR_MODE=1`

步骤:
- [ ] `MEWCODE_COORDINATOR_MODE=1 java -jar build/libs/mewcode.jar`
- [ ] 观察 TUI 状态栏出现 `[COORDINATOR]` 标签
- [ ] 在 TUI 输入:「写一个 hello world 到 /tmp/coord_test.txt」
  - 预期:`write_file` **不在 Lead 工具集**(被 `setAllowedTools` 剥夺),LLM 应该说「我没有 write_file 工具」并尝试用 bash 转写
  - 验证:`cat /tmp/coord_test.txt` 文件不存在(若用户拒掉 bash 的话)
- [ ] 在 TUI 输入:「跑 `git status`」
  - 预期:Agent 调 `bash`,工具正常执行(bash 在 Coordinator 白名单中)
  - 验证:输出含 git 状态信息
- [ ] 在 TUI 输入:「派几个队员探索 mewcode 的 dev/mewcode/agent 和 dev/mewcode/team」
  - 预期:Lead 调 Agent + SendMessage 派出队员后,**不**立刻调 read_file/glob/bash 自己探索(被 Coordinator system prompt 中的纪律段约束)
  - 验证:Lead 派完队员的回复应该是「等待汇报中」类似措辞;在队员发完 idle 消息前 Lead 屏幕没新工具调用

**场景 4:Plan 审批工作流**

环境准备:无特殊

步骤:
- [ ] 准备一个角色定义 `~/.mewcode/agents/planner.md`,frontmatter 含 `permissionMode: plan`,body 简述「先制定计划」
- [ ] 启动 mewcode,创建 team `plan-test`
- [ ] 在 TUI 输入:「派 planner 用 planner 角色,在 worktree 制定 hello world 程序的实现计划」
  - 预期:planner 队员以 plan 模式起步,生成计划后通过 SendMessage 发给 Lead
  - 验证:Lead mailbox 含计划消息
- [ ] 在 TUI 输入:「批准 planner 的计划」
  - 预期:Lead 调 `TeamSendMessage(to="planner", type="plan_approval_response", payload={approve:true})`
  - 验证:planner 收到后切换权限模式,继续执行计划

## 失败回归

- [x] mewcode 启动时 `~/.mewcode/teams/` 不存在,自动创建,不报错(验证:`TeamManagerTest`)
- [x] `~/.mewcode/teams/<somename>/config.json` 内容损坏时,启动只 stderr 警告,跳过该 Team(验证:`TeamManagerTest`)
- [ ] 创建 Team 时若 disk 写失败(可手动 chmod 模拟),抛 IOException,不留半成品目录
- [x] mailbox 活跃 OS 锁在重试耗尽后抛 IOException；释放后可重获且消息文件不被删除(验证:`FileLockTest`、`MailboxTest`)
- [ ] tmux 后端在 `tmux split-window` 失败时(非 tmux 会话),抛错误,Team.members 不留半成品
- [ ] 协作工具被主 Agent 误调用(主 Agent 工具列表本应不含)时,工具自己也返回 error 兜底

## 2026-07-29 验证记录

- 平台:Windows / JDK 21 / Gradle Wrapper 8.14.3。
- `.\gradlew.bat clean test shadowJar --no-daemon`:成功，76 个测试套件、324 个测试、
  0 failure、0 error、0 skipped。
- `.\gradlew.bat shadowJar --no-daemon`:成功；`build/libs/mewcode.jar`
  生成且 `java -jar build/libs/mewcode.jar --help` 退出码为 0。
- 默认启动界面已隐藏正常的 MCP stdio 横幅、MCP 连接成功状态，以及非 Git
  工作目录的 Worktree 可选功能降级提示；真实连接和仓库故障仍会输出。
- 正式 JAR 真实 TUI 连续执行两轮模型请求：两轮均返回指定文本，旧空答复提示
  和连续空响应故障均为 0，退出码为 0；空流单次重试及有界停止已有自动化测试。
- `.\gradlew.bat dependencyInsight --dependency jackson-databind
  --configuration runtimeClasspath --no-daemon`:Jackson 2.x 锁定为 2.22.0，
  Jackson 3.x 锁定为 3.2.0；MCP 请求的 3.0.3 被约束升级到 3.2.0。
- 工作区当前文件密钥形状扫描:0 命中；YAML 明文 `api_key:`:0 命中；
  `ch14-worktree-demo` 全 Git 历史:0 命中。
- 根目录没有 `.git`，无法在本工作区完成根项目历史扫描；必须在找到实际根仓库
  或远端后补做。已泄露旧密钥的服务端吊销/轮换也必须由凭据所有者完成。
- tmux/iTerm2 真实 pane、真实模型调用和四个手工端到端场景未在 Windows 环境伪造
  勾选；需要在 macOS/Linux 与已轮换的测试凭据环境补跑。
