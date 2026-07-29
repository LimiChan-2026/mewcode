package com.mewcode.tui;

import com.mewcode.agent.CompactEvent;
import com.mewcode.agent.CompactPhase;

/** Rendering helpers retained for compact-event compatibility. Command dispatch lives in command/. */
public final class Commands {

    private Commands() {}

    /**
     * 格式化压缩状态提示，供 TUI 渲染用。
     * 自动 / 紧急 / 手动三条路径的文案风格统一。
     */
    public static String formatCompactNotice(CompactEvent ev) {
        return switch (ev.phase()) {
            case BEFORE_AUTO -> "正在压缩上下文...";
            case BEFORE_EMERGENCY -> "上下文撞墙，自动压缩中...";
            case AFTER_AUTO, AFTER_EMERGENCY -> {
                if (ev.error() != null) {
                    yield "压缩失败:" + ev.error().getMessage();
                }
                yield String.format("已压缩,token 从 %d 降至 %d", ev.before(), ev.after());
            }
        };
    }
}
