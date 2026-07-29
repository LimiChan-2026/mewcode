package com.mewcode.compact;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SummaryPromptTest {
    @Test void promptIsSingleUserMessageWithNineSectionsAndTwoPhaseTags() {
        List<Message> prompt = SummaryPrompt.buildSummaryPrompt(List.of(Message.user("请修复 bug")));
        assertEquals(1, prompt.size());
        assertEquals(Message.Role.USER, prompt.get(0).role());
        String body = prompt.get(0).content();
        for (String section : List.of("## 1 主要请求和意图", "## 2 关键技术概念", "## 3 文件和代码段",
                "## 4 错误和修复", "## 5 问题解决过程", "## 6 所有用户消息原文", "## 7 待办任务",
                "## 8 当前工作", "## 9 可能的下一步")) {
            assertTrue(body.contains(section), "缺少小节标题: " + section);
        }
        assertTrue(body.contains("<analysis>"));
        assertTrue(body.contains("<summary>"));
        assertTrue(body.contains("不要调用任何工具"));
        assertTrue(body.contains("[conversation]"));
        assertTrue(body.contains("user: 请修复 bug"));
    }

    @Test void serializeConversationIsDeterministicAndCoversAllRoles() {
        List<Message> msgs = List.of(
                Message.user("你好"),
                new Message(Message.Role.ASSISTANT, "我来处理",
                        List.of(new ToolCall("c1", "ReadFile", "{\"path\":\"a.txt\"}")), List.of()),
                new Message(Message.Role.TOOL, "", List.of(),
                        List.of(new ToolResponse("c1", "file body", false))));
        String first = SummaryPrompt.serializeConversation(msgs);
        String second = SummaryPrompt.serializeConversation(msgs);
        assertEquals(first, second, "相同输入两次序列化应逐字节一致");
        assertTrue(first.contains("user: 你好"));
        assertTrue(first.contains("assistant: 我来处理"));
        assertTrue(first.contains("[call ReadFile id=c1"));
        assertTrue(first.contains("[result id=c1 isError=false] file body"));
    }

    @Test void extractSummaryHandlesStandardMissingAndNestedCases() {
        assertEquals("xx", SummaryPrompt.extractSummary("abc<summary>xx</summary>yy"));
        assertEquals("no tags at all", SummaryPrompt.extractSummary("no tags at all"));
        // 多对标签时取最后一对
        assertEquals("real", SummaryPrompt.extractSummary(
                "<summary>draft</summary> thinking <summary>real</summary>"));
        // 分析草稿被丢弃
        String raw = "<analysis>草稿内容</analysis>\n<summary>正式摘要</summary>";
        assertEquals("正式摘要", SummaryPrompt.extractSummary(raw));
    }
}
