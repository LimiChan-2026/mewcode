# MewCode

> 基于 Java 的可配置终端 AI 编程助手。

[English](README.md) · [贡献指南](CONTRIBUTING.md) · [安全策略](SECURITY.md) · [获取帮助](SUPPORT.md)

MewCode 可以在当前工作目录中阅读、搜索、编辑和分析代码。它支持 OpenAI 兼容的 Chat Completions 接口、Anthropic Messages 接口、MCP 工具、项目配置信任、Hook、会话恢复与多 Agent 任务。

## 环境要求

- JDK 21 或更高版本
- 能访问已配置模型服务的网络
- 模型服务的 `base_url`、`api_key` 和 `model`
- Git（推荐；Git Worktree 功能需要它）

可用以下命令确认 Java 版本：

```text
java -version
```

主版本应为 `21` 或更高。

## 快速开始

克隆仓库并进入目录：

```text
git clone https://github.com/LimiChan-2026/mewcode.git
cd mewcode
```

在项目根目录创建 `.mewcode/config.yaml`。该文件已被 Git 忽略，因此你的密钥只会保留在本机。

### OpenAI 或 OpenAI 兼容接口

```yaml
providers:
  - name: MyOpenAI
    protocol: openai
    # 填写 API 根地址；程序会自动追加 /chat/completions。
    base_url: https://api.openai.com/v1
    api_key: REPLACE_WITH_YOUR_API_KEY
    model: REPLACE_WITH_YOUR_MODEL
    thinking: false
```

如使用第三方 OpenAI 兼容服务，只需替换 `base_url`、`api_key` 和 `model`。`protocol` 也可以写为 `openai-compat`。

### Anthropic 接口

```yaml
providers:
  - name: MyAnthropic
    protocol: anthropic
    # 填写 API 根地址；程序会自动追加 /messages。
    base_url: https://api.anthropic.com/v1
    api_key: REPLACE_WITH_YOUR_ANTHROPIC_API_KEY
    model: REPLACE_WITH_YOUR_ANTHROPIC_MODEL
    thinking: false
```

`name` 是界面显示名称，可以自由修改；配置多个 Provider 时建议保持唯一。

> 不要提交真实 API 密钥。请仅将密钥保存在本机的 `.mewcode/config.yaml`，也不要在 Issue、日志、截图或 Pull Request 中公开。

构建并启动：

```text
# Windows
.\gradlew.bat shadowJar
java -jar build/libs/mewcode.jar
```

```text
# macOS / Linux
./gradlew shadowJar
java -jar build/libs/mewcode.jar
```

也可以不打包 JAR，直接运行：

```text
# Windows: .\gradlew.bat run
# macOS / Linux: ./gradlew run
```

## 常用命令

进入交互式终端：

```text
java -jar build/libs/mewcode.jar
```

执行单次任务：

```text
java -jar build/libs/mewcode.jar -p "分析当前项目的代码结构"
```

```text
java -jar build/libs/mewcode.jar --help
java -jar build/libs/mewcode.jar --config path/to/config.yaml
java -jar build/libs/mewcode.jar --trust-project
```

`--trust-project` 会在你审查当前项目配置后，启用项目声明的 MCP、Hook 与权限配置；配置变化后需重新确认信任。

## 配置字段

| 字段 | 是否必填 | 说明 |
| --- | --- | --- |
| `name` | 是 | 非空的 Provider 显示名称。 |
| `protocol` | 是 | `openai`、`openai-compat` 或 `anthropic`。 |
| `base_url` | 否 | 模型服务 API 根地址；不填时使用协议默认地址。 |
| `api_key` | 是 | 本地模型服务凭据。 |
| `model` | 是 | 服务商提供的准确模型名称。 |
| `thinking` | 否 | 支持时请求 Anthropic Thinking 模式。 |
| `context_window` | 否 | 覆盖服务商默认上下文窗口大小。 |

## 开发与贡献

运行测试：

```text
# Windows
.\gradlew.bat clean test --no-daemon

# macOS / Linux
./gradlew clean test --no-daemon
```

测试报告位于 `build/reports/tests/test/index.html`。提交贡献前请阅读 [CONTRIBUTING.md](CONTRIBUTING.md)。发现安全问题时请遵循 [SECURITY.md](SECURITY.md)，不要公开提交 Issue。

## 许可证

本项目采用 [MIT License](LICENSE) 开源。
