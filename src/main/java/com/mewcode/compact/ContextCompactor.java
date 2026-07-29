package com.mewcode.compact;

import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.ToolDefinition;

import java.util.List;
import java.util.logging.Logger;

/**
 * 上下文管理主入口。编排第 1 层和第 2 层的调用顺序。
 * 所有方法均为静态方法，不持有任何状态。
 */
public final class ContextCompactor {

    private static final Logger LOG = Logger.getLogger(ContextCompactor.class.getName());

    private ContextCompactor() {}

    /** 压缩触发类型。 */
    public enum TriggerKind { AUTO, MANUAL, EMERGENCY }

    /**
     * manageContext 的输入参数。
     */
    public record ManageInput(
            ConversationManager conv,
            LlmClient client,
            List<ToolDefinition> toolDefs,
            int contextWindow,
            ContentReplacementState replacement,
            Recovery.RecoveryState recovery,
            AutoCompactTrackingState autoTracking,
            SessionContext session,
            long usageAnchor,
            int anchorMsgLen,
            long estimatedToken,
            TriggerKind trigger
    ) {}

    /**
     * manageContext 的输出。
     */
    public record ManageOutput(long beforeTokens, long afterTokens) {}

    /**
     * manageContext 是 Agent 每轮请求前必调的唯一入口。
     *
     * AUTO 路径：先 layer1 → 重估 token → 未越阈值或熔断则返回 → 否则 autoCompact。
     * MANUAL 路径：跳过 layer1、阈值、熔断，直接 forceCompact。
     * EMERGENCY 路径：先强制 layer1，再 forceCompact。
     */
    public static ManageOutput manage(ManageInput in) throws CompactException {

        if (in.trigger() == TriggerKind.MANUAL) {
            // MANUAL: 跳过 layer1、阈值、熔断，直接 forceCompact
            Layer2.CompactResult result = Layer2.forceCompact(
                    in.conv(), in.client(), in.toolDefs(), in.contextWindow(), in.recovery(),
                    in.estimatedToken());
            in.conv().replaceMessages(result.newMsgs());
            return new ManageOutput(in.estimatedToken(), result.afterTok());
        }

        if (in.trigger() == TriggerKind.EMERGENCY) {
            // EMERGENCY: 先强制 layer1 把大工具结果挪走，再 forceCompact
            List<Message> layer1Out = Layer1.offloadAndSnip(
                    in.conv().getMessages(), in.replacement(), in.session());
            in.conv().replaceMessages(layer1Out);

            Layer2.CompactResult result = Layer2.forceCompact(
                    in.conv(), in.client(), in.toolDefs(), in.contextWindow(), in.recovery(),
                    Token.estimateTokens(0, layer1Out, 0));
            in.conv().replaceMessages(result.newMsgs());
            return new ManageOutput(in.estimatedToken(), result.afterTok());
        }

        // AUTO 路径
        // a. 执行 layer1
        List<Message> layer1Out = Layer1.offloadAndSnip(
                in.conv().getMessages(), in.replacement(), in.session());
        in.conv().replaceMessages(layer1Out);

        // b. 用 layer1 之后的 messages 重新估算 token
        long estTokens = Token.estimateTokens(in.usageAnchor(), layer1Out, in.anchorMsgLen());

        // c. sanity check：contextWindow 太小时跳过自动 layer2
        if (in.contextWindow() <= CompactConstants.SUMMARY_RESERVE
                + CompactConstants.AUTO_SAFETY_MARGIN) {
            LOG.warning("contextWindow (" + in.contextWindow() + ") 过小，跳过自动摘要");
            return new ManageOutput(in.estimatedToken(), estTokens);
        }

        // d. 阈值判断
        long threshold = in.contextWindow() - CompactConstants.SUMMARY_RESERVE
                - CompactConstants.AUTO_SAFETY_MARGIN;

        if (estTokens < threshold || in.autoTracking().tripped()) {
            return new ManageOutput(in.estimatedToken(), estTokens);
        }

        // e. 触发 autoCompact
        Layer2.CompactResult result = Layer2.autoCompact(
                in.conv(), in.client(), in.toolDefs(), in.contextWindow(),
                in.recovery(), in.autoTracking(), estTokens);
        in.conv().replaceMessages(result.newMsgs());
        return new ManageOutput(in.estimatedToken(), result.afterTok());
    }
}
