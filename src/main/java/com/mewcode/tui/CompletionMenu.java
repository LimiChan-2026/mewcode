package com.mewcode.tui;

import com.mewcode.command.Command;
import com.mewcode.command.CommandRegistry;
import java.util.List;

/** Small inline state machine for command discovery in the JLine transcript view. */
final class CompletionMenu {
    static final int MAX_ROWS = 8;
    private List<Command> items = List.of();
    private int cursor;
    private int offset;
    private boolean active;

    void update(String input, CommandRegistry registry) {
        if (input == null || !input.startsWith("/") || input.indexOf('\n') >= 0) { hide(); return; }
        items = registry.prefixMatch(input);
        active = true;
        cursor = Math.min(cursor, Math.max(0, items.size() - 1));
        keepCursorVisible();
    }

    boolean active() { return active; }
    Command selected() { return items.isEmpty() ? null : items.get(cursor); }
    void hide() { active = false; items = List.of(); cursor = 0; offset = 0; }
    void moveUp() { if (!items.isEmpty()) { cursor = Math.floorMod(cursor - 1, items.size()); keepCursorVisible(); } }
    void moveDown() { if (!items.isEmpty()) { cursor = Math.floorMod(cursor + 1, items.size()); keepCursorVisible(); } }

    String render(int width) {
        if (!active) return "";
        if (items.isEmpty()) return Styles.MUTED.render("  无匹配");
        int maxName = items.stream().mapToInt(command -> command.name().length()).max().orElse(0);
        int end = Math.min(items.size(), offset + MAX_ROWS);
        StringBuilder view = new StringBuilder();
        if (offset > 0) view.append(Styles.MUTED.render("  ↑ " + offset + " more")).append('\n');
        for (int index = offset; index < end; index++) {
            Command command = items.get(index);
            String line = ("/%-" + maxName + "s  %s").formatted(command.name(), command.description());
            view.append(index == cursor ? Styles.USER.render("❯ " + line) : "  " + line).append('\n');
        }
        if (end < items.size()) view.append(Styles.MUTED.render("  ↓ " + (items.size() - end) + " more")).append('\n');
        return view.toString().stripTrailing();
    }

    private void keepCursorVisible() {
        if (cursor < offset) offset = cursor;
        if (cursor >= offset + MAX_ROWS) offset = cursor - MAX_ROWS + 1;
    }
}
