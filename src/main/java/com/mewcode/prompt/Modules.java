package com.mewcode.prompt;

import java.util.List;

/** Built-in prompt modules. Optional modules are intentionally empty in ch05. */
public final class Modules {
    private Modules() { }

    public static List<Module> fixedModules() {
        return List.of(
                new Module("身份", 10, "你是 MewCode，一个在终端中工作的编码 Agent。"),
                new Module("system constraints", 20,
                        "只在用户请求的范围和当前工作目录内行动。绝不泄露密钥或 API Key。对删除、覆盖等破坏性操作保持谨慎，并准确说明错误。"),
                new Module("task mode", 30,
                        "处理多步骤任务时使用 ReAct 工作方式：先调研，需要时调用工具，检查结果；只有任务真正完成后才能给出最终答复。"),
                new Module("action execution", 40,
                        "需要文件系统事实或执行操作时必须使用工具。连续的只读操作可以并行；写入、编辑和带副作用的命令必须谨慎处理。"),
                new Module("tool use", 50,
                        "读取文件、查找文件或搜索内容时，优先使用专用的 ReadFile、Glob 和 Grep 工具，不要用 Bash 命令拼凑。编辑文件前必须先用 ReadFile 阅读目标文件，并确认 old_string 唯一。未使用相应工具时，不得声称文件已经被读取或修改。"),
                new Module("tone and style", 60,
                        "表达应简洁、直接、便于协作。不要使用空泛的赞美，也不要掩盖不确定性。"),
                new Module("text output", 70,
                        "Markdown 能提升清晰度时可以使用，例如代码块或简短列表。最终答复应聚焦已完成的工作与重要注意事项。"));
    }

    public static List<Module> optionalModules() { return optionalModules("", "", ""); }

    public static List<Module> optionalModules(String instructions, String memory) {
        return optionalModules(instructions, memory, "");
    }
    public static List<Module> optionalModules(String instructions, String memory, String skillsCatalog) {
        return List.of(
                new Module("custom instructions", 80, instructions == null ? "" : instructions),
                new Module("skills-catalog", 90, skillsCatalog == null ? "" : skillsCatalog),
                new Module("long-term memory", 100, memory == null ? "" : memory));
    }
}
