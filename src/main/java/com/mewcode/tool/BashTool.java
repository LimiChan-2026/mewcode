package com.mewcode.tool;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class BashTool implements Tool {
    static final int MAX_OUTPUT_BYTES = 256 * 1024;
    private final Duration timeout;

    public BashTool() { this(ToolRegistry.DEFAULT_TIMEOUT); }
    public BashTool(Duration timeout) { this.timeout = timeout; }

    @Override public String name() { return "Bash"; }
    @Override public String description() {
        return "在当前工作目录执行 shell 命令并返回输出与退出码；Windows 使用 PowerShell，其他系统使用 sh。"
                + "读文件、找文件、搜内容请优先用 ReadFile/Glob/Grep，不要用 Bash 拼凑。";
    }
    @Override public boolean readOnly() { return false; }

    @Override
    public Map<String, Object> schema() {
        return ToolSupport.schema(Map.of("command", ToolSupport.stringProperty("要执行的 shell 命令")), "command");
    }

    @Override
    public ToolResult execute(Map<String, Object> arguments) {
        Process process = null;
        try {
            String command = ToolSupport.requiredString(arguments, "command");
            boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
            ProcessBuilder builder;
            if (windows) {
                String utf8Command = "[Console]::InputEncoding = [System.Text.UTF8Encoding]::new($false); "
                        + "[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false); "
                        + "$OutputEncoding = [Console]::OutputEncoding; " + command;
                builder = new ProcessBuilder("powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive",
                        "-ExecutionPolicy", "Bypass", "-Command", utf8Command);
            } else {
                builder = new ProcessBuilder("sh", "-c", command);
            }
            builder.directory(ToolContext.current().resolvePath("").toFile());
            builder.environment().put("PYTHONIOENCODING", "utf-8");
            builder.redirectErrorStream(true);
            process = builder.start();
            Process running = process;
            ByteArrayOutputStream captured = new ByteArrayOutputStream();
            AtomicBoolean outputLimited = new AtomicBoolean();
            Thread reader = Thread.ofVirtual().start(() -> {
                try (var input = running.getInputStream()) {
                    byte[] buffer = new byte[8192];
                    int total = 0;
                    int read;
                    while ((read = input.read(buffer)) >= 0) {
                        int accepted = Math.min(read, MAX_OUTPUT_BYTES - total);
                        if (accepted > 0) captured.write(buffer, 0, accepted);
                        total += accepted;
                        if (accepted < read || total >= MAX_OUTPUT_BYTES) {
                            outputLimited.set(true);
                            running.destroyForcibly();
                            break;
                        }
                    }
                }
                catch (Exception ignored) { }
            });
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                reader.join(1000);
                return ToolResult.error("命令超时（超过 " + timeout.toSeconds() + " 秒）");
            }
            reader.join(2000);
            String output = captured.toString(StandardCharsets.UTF_8);
            if (outputLimited.get()) {
                output += "\n[truncated: process terminated after output exceeded "
                        + MAX_OUTPUT_BYTES + " bytes]";
            }
            String result = "stdout:\n" + (output.isBlank() ? "<empty>" : output.stripTrailing())
                    + "\nexit_code: " + process.exitValue();
            return process.exitValue() == 0 && !outputLimited.get()
                    ? ToolResult.ok(result) : ToolResult.error(result);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) process.destroyForcibly();
            return ToolResult.error("命令执行被中断");
        } catch (Exception e) {
            if (process != null) process.destroyForcibly();
            return ToolResult.error("命令执行失败: " + e.getMessage());
        }
    }
}
