package com.mewcode.compact;

import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Layer1Test {
    @TempDir Path workspace;

    private SessionContext session() throws Exception {
        return SessionContext.create(workspace);
    }

    private static Message toolMessage(ToolResponse... results) {
        return new Message(Message.Role.TOOL, "", List.of(), List.of(results));
    }

    @Test void singleResultOverLimitIsSpilledAndReplacedWithPreview() throws Exception {
        SessionContext session = session();
        ContentReplacementState state = new ContentReplacementState();
        String content = "line\n".repeat(12000); // 60000 字节
        List<Message> out = Layer1.offloadAndSnip(
                List.of(Message.user("go"), toolMessage(new ToolResponse("tu-1", content, false))),
                state, session);

        String replaced = out.get(1).toolResults().get(0).content();
        assertTrue(replaced.contains("original size: 60000 bytes"), "应包含原始字节数");
        assertTrue(replaced.contains("[saved to] "), "应包含落盘路径");
        assertTrue(replaced.contains(Layer1.spillPath(session, "tu-1").toString()));
        assertTrue(replaced.contains("[head preview]"), "应包含头部预览标记");
        assertTrue(replaced.contains("文件读取工具"), "应包含重读提示");
        assertTrue(replaced.contains("不要凭头部预览猜测"), "应包含重读提示");

        // 头部预览同时不超过 20 行且不超过 2048 字节
        int headStart = replaced.indexOf("[head preview]\n") + "[head preview]\n".length();
        int headEnd = replaced.lastIndexOf("\n完整内容已保存到");
        String head = replaced.substring(headStart, headEnd);
        assertTrue(head.split("\n", -1).length <= 20, "预览头部不超过 20 行");
        assertTrue(head.getBytes(StandardCharsets.UTF_8).length <= 2048, "预览头部不超过 2048 字节");

        Path spilled = Layer1.spillPath(session, "tu-1");
        assertTrue(Files.isRegularFile(spilled));
        assertEquals(60000, Files.size(spilled), "落盘文件应保存完整原文");
    }

    @Test void resultAtOrBelowLimitIsKeptVerbatim() throws Exception {
        SessionContext session = session();
        ContentReplacementState state = new ContentReplacementState();
        String content = "k".repeat(50000); // 恰好在阈值上，不超过
        List<Message> out = Layer1.offloadAndSnip(
                List.of(toolMessage(new ToolResponse("tu-keep", content, false))), state, session);
        assertEquals(content, out.get(0).toolResults().get(0).content());
        assertFalse(Files.exists(Layer1.spillPath(session, "tu-keep")));
    }

    @Test void aggregateOverLimitSpillsLargestUntilBudgetFits() throws Exception {
        SessionContext session = session();
        ContentReplacementState state = new ContentReplacementState();
        // 每条 45000 <= 单条阈值，5 条合计 225000 > 200000：应只落盘 1 条（最大的先落）
        ToolResponse[] results = new ToolResponse[5];
        for (int i = 0; i < 5; i++) {
            results[i] = new ToolResponse("agg-" + i, "b".repeat(45000), false);
        }
        List<Message> out = Layer1.offloadAndSnip(List.of(toolMessage(results)), state, session);

        long replacedCount = out.get(0).toolResults().stream()
                .filter(r -> r.content().contains("[content offloaded]")).count();
        assertEquals(1, replacedCount, "落盘数量应为让聚合达标的最小数量");
        long remainingBytes = out.get(0).toolResults().stream()
                .filter(r -> !r.content().contains("[content offloaded]"))
                .mapToLong(r -> r.content().getBytes(StandardCharsets.UTF_8).length).sum();
        assertTrue(remainingBytes <= 200000, "剩余聚合应回落到阈值以内: " + remainingBytes);
    }

    @Test void everyResultOverSingleLimitIsSpilledRegardlessOfAggregate() throws Exception {
        SessionContext session = session();
        ContentReplacementState state = new ContentReplacementState();
        ToolResponse[] results = new ToolResponse[3];
        for (int i = 0; i < 3; i++) {
            results[i] = new ToolResponse("big-" + i, "c".repeat(80000), false);
        }
        List<Message> out = Layer1.offloadAndSnip(List.of(toolMessage(results)), state, session);
        long replaced = out.get(0).toolResults().stream()
                .filter(r -> r.content().contains("[content offloaded]")).count();
        assertEquals(3, replaced, "单条超阈值的每一条都必须落盘");
        for (int i = 0; i < 3; i++) {
            assertEquals(80000, Files.size(Layer1.spillPath(session, "big-" + i)));
        }
    }

    @Test void spillSingleIsIdempotentAndKeepsMtime() throws Exception {
        SessionContext session = session();
        Layer1.spillSingle(session, "idem-1", "first");
        Path file = Layer1.spillPath(session, "idem-1");
        FileTime before = Files.getLastModifiedTime(file);
        Thread.sleep(30);
        Layer1.spillSingle(session, "idem-1", "second attempt content");
        assertEquals(before, Files.getLastModifiedTime(file), "重复落盘不应改写文件");
        assertEquals("first", Files.readString(file));
    }

    @Test void decisionsAreFrozenAcrossRounds() throws Exception {
        SessionContext session = session();
        ContentReplacementState state = new ContentReplacementState();
        List<Message> input = List.of(toolMessage(
                new ToolResponse("frozen-big", "d".repeat(60000), false),
                new ToolResponse("frozen-small", "small result", false)));

        List<Message> first = Layer1.offloadAndSnip(input, state, session);
        List<Message> second = Layer1.offloadAndSnip(first, state, session);
        List<Message> third = Layer1.offloadAndSnip(input, state, session);

        String firstPreview = first.get(0).toolResults().get(0).content();
        assertEquals(firstPreview, second.get(0).toolResults().get(0).content());
        assertEquals(firstPreview, third.get(0).toolResults().get(0).content(),
                "同一 id 的替换体在后续任意轮次必须逐字节一致");
        assertEquals("small result", third.get(0).toolResults().get(1).content(),
                "被决策为保留的项后续轮次保持原文");
    }

    @Test void spillFailureKeepsOriginalAndAllowsRetryNextRound() throws Exception {
        // spillDir 指向一个普通文件下的子路径，写入必然失败
        Path blocked = workspace.resolve("block-file");
        Files.writeString(blocked, "occupied");
        SessionContext badSession = new SessionContext("bad", blocked.resolve("sub"));
        ContentReplacementState state = new ContentReplacementState();
        String content = "e".repeat(60000);
        List<Message> input = List.of(toolMessage(new ToolResponse("retry-1", content, false)));

        List<Message> failed = Layer1.offloadAndSnip(input, state, badSession);
        assertEquals(content, failed.get(0).toolResults().get(0).content(),
                "落盘失败应降级为保留原文");

        // 账本未写入：换一个可写的 session 重新评估即可落盘成功
        SessionContext goodSession = session();
        List<Message> retried = Layer1.offloadAndSnip(input, state, goodSession);
        assertTrue(retried.get(0).toolResults().get(0).content().contains("[content offloaded]"),
                "落盘失败的 id 下一轮应可重新评估并落盘");
        assertTrue(Files.isRegularFile(Layer1.spillPath(goodSession, "retry-1")));
    }

    @Test void previewIsByteStableForSameInputs() {
        String head = Layer1.headPreview("alpha\nbeta\ngamma");
        String one = Layer1.buildPreview(12345, head, Path.of("some", "dir", "id-1"));
        String two = Layer1.buildPreview(12345, head, Path.of("some", "dir", "id-1"));
        assertEquals(one, two);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "../outside", "..\\outside", "/tmp/outside", "C:\\Windows\\outside",
            "％２ｅ％２ｅ／outside", "\u2024\u2024/outside"
    })
    void hostileToolUseIdsAlwaysMapToHashedFileInsideSpillDir(String toolUseId)
            throws Exception {
        SessionContext session = session();
        Layer1.spillSingle(session, toolUseId, "safe");
        Path output = Layer1.spillPath(session, toolUseId);
        Path spill = session.spillDir().toAbsolutePath().normalize();

        assertEquals(spill, output.getParent());
        assertTrue(output.getFileName().toString().matches("[0-9a-f]{64}\\.txt"));
        assertEquals("safe", Files.readString(output));
    }

    @Test
    void spillRedactsSecretsBeforeWriting() throws Exception {
        SessionContext session = session();
        String credential = "sk-" + "live-example1234567890";
        Layer1.spillSingle(session, "secret", "token " + credential);
        String persisted = Files.readString(Layer1.spillPath(session, "secret"));
        assertFalse(persisted.contains(credential));
        assertTrue(persisted.contains("[REDACTED]"));
    }
}
