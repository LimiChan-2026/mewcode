package com.mewcode.compact;

import com.mewcode.llm.ToolDefinition;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecoveryTest {

    private static Recovery.FileReadRecord record(String path, String content, long epochSecond) {
        return new Recovery.FileReadRecord(path, content, Instant.ofEpochSecond(epochSecond));
    }

    @Test void fileBlockKeepsHeadAndMarksTruncatedTail() {
        int charLimit = (int) (5000 * 3.5);
        String content = "H".repeat(charLimit) + "TAIL-SHOULD-DISAPPEAR";
        String rendered = Recovery.renderFileBlock(record("/tmp/big.txt", content, 100));
        assertTrue(rendered.contains("(content truncated)"), "超限文件尾部应有截断标注");
        assertTrue(rendered.contains("H".repeat(100)), "应保留头部内容");
        assertFalse(rendered.contains("TAIL-SHOULD-DISAPPEAR"), "尾部多余内容应被截掉");
        assertTrue(rendered.contains("[read at] "));
        assertTrue(rendered.contains("/tmp/big.txt"));
    }

    @Test void attachmentShowsAtMostFiveNewestFilesInOrder() {
        List<Recovery.FileReadRecord> snapshot = new ArrayList<>();
        // 快照按时间戳倒序传入（模拟 RecoveryState.snapshot 的输出）：f7 最新
        for (int i = 7; i >= 1; i--) {
            snapshot.add(record("/ws/file-" + i + ".txt", "content-" + i, i * 100));
        }
        String attachment = Recovery.buildRecoveryAttachment(snapshot, List.of());

        assertFalse(attachment.contains("/ws/file-1.txt"), "最旧的第 6、7 条不应出现");
        assertFalse(attachment.contains("/ws/file-2.txt"), "最旧的第 6、7 条不应出现");
        int previous = -1;
        for (int i = 7; i >= 3; i--) {
            int position = attachment.indexOf("/ws/file-" + i + ".txt");
            assertTrue(position >= 0, "最近 5 条应出现: file-" + i);
            assertTrue(position > previous, "出现顺序应与时间戳倒序一致");
            previous = position;
        }
    }

    @Test void attachmentContainsThreeSectionsAndExactToolSet() {
        List<ToolDefinition> defs = List.of(
                new ToolDefinition("ReadFile", "读取文件", Map.of("type", "object")),
                new ToolDefinition("Bash", "执行命令", Map.of("type", "object",
                        "properties", Map.of("command", Map.of("type", "string")))));
        String attachment = Recovery.buildRecoveryAttachment(List.of(), defs);

        assertTrue(attachment.contains("## 最近读过的文件"));
        assertTrue(attachment.contains("## 当前可用工具"));
        assertTrue(attachment.contains("## 边界提示"));
        assertTrue(attachment.contains("(无)"), "空快照应有占位");
        assertTrue(attachment.contains("**ReadFile**"));
        assertTrue(attachment.contains("**Bash**"));
        assertTrue(attachment.contains(Recovery.BOUNDARY_NOTICE));
    }

    @Test void attachmentIsByteStableAcrossCallsWithSameInputs() {
        List<Recovery.FileReadRecord> snapshot = List.of(record("/ws/a.txt", "aaa", 500));
        List<ToolDefinition> defs = List.of(new ToolDefinition("Glob", "找文件", Map.of("type", "object")));
        assertEquals(Recovery.buildRecoveryAttachment(snapshot, defs),
                Recovery.buildRecoveryAttachment(snapshot, defs),
                "相同入参两次构造应逐字节一致");
    }
}
