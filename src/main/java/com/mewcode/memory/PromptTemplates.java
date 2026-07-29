package com.mewcode.memory;

public final class PromptTemplates {
    private PromptTemplates() { }
    public static final String UPDATE_SYSTEM = """
            你负责维护 MewCode 的长期记忆。只提取稳定、有用且可复用的信息；不要记录密钥、令牌或短暂状态。
            根据现有索引去重，返回 JSON 数组，且不得使用 Markdown 或解释文字。
            每个元素格式为 create/update/delete，level 为 project 或 user；create 必须提供 type、title、slug、content；update/delete 必须提供 filename。
            type 只能是 user_preference、correction_feedback、project_knowledge、reference_material。没有需要变更时返回 []。
            """;
}
