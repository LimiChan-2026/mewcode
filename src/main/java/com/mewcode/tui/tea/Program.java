package com.mewcode.tui.tea;

import org.jline.terminal.Attributes;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.Display;
import org.jline.utils.NonBlockingReader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * A compact Bubble-Tea-like runtime. It keeps the bottom, live portion of the terminal
 * inline; committed output stays in the user's normal terminal scrollback.
 */
public final class Program {
    private final Model model;
    private final BlockingQueue<Message> inbox = new LinkedBlockingQueue<>();
    private Terminal terminal;
    private Writer out;
    private Display display;
    private String renderedView;

    public Program(Model model) {
        this.model = model;
    }

    public void run() {
        try (Terminal opened = TerminalBuilder.builder().system(true).jna(false).build()) {
            terminal = opened;
            out = terminal.writer();
            display = new Display(terminal, false);
            Attributes original = terminal.getAttributes();
            terminal.enterRawMode();
            try {
                // The TUI renders its own text cursor. Keeping the terminal cursor hidden
                // prevents it from blinking one line below the status bar on Windows.
                out.write("\u001B[?25l");
                launchInputReader(terminal.reader());
                execute(model.init());
                render();
                while (!model.shouldQuit()) {
                    Message message = inbox.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (message != null) execute(model.update(message).command());
                    execute(model.update(new WindowSizeMessage(terminal.getWidth(), terminal.getHeight())).command());
                    render();
                }
            } finally {
                clearLiveView();
                out.write("\u001B[?25h");
                out.write(model.dumpHistory());
                out.flush();
                terminal.setAttributes(original);
            }
        } catch (IOException e) {
            System.err.println("无法初始化终端界面：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void launchInputReader(Reader reader) {
        Thread.ofVirtual().name("terminal-input").start(() -> {
            try {
                while (true) {
                    int first = reader.read();
                    if (first < 0) { inbox.offer(new QuitMessage()); return; }
                    if (first == 3) { inbox.offer(KeyPressMessage.named("ctrl+c")); continue; }
                    if (first == 127 || first == 8) { inbox.offer(KeyPressMessage.named("backspace")); continue; }
                    if (first == '\r') { inbox.offer(KeyPressMessage.named("enter")); continue; }
                    if (first == 27) {
                        int second = readEscapePart(reader);
                        if (second >= 0) {
                            if (second == '[' || second == 'O') {
                                int third = readEscapePart(reader);
                                inbox.offer(KeyPressMessage.named(escapeKey(reader, third)));
                            } else if (second == '\r') {
                                inbox.offer(KeyPressMessage.named("alt+enter"));
                            } else {
                                inbox.offer(KeyPressMessage.named("escape"));
                            }
                        } else inbox.offer(KeyPressMessage.named("escape"));
                        continue;
                    }
                    if (first == '\n') { inbox.offer(KeyPressMessage.named("enter")); continue; }
                    inbox.offer(KeyPressMessage.character((char) first));
                }
            } catch (IOException ignored) {
                inbox.offer(new QuitMessage());
            }
        });
    }

    private static int readEscapePart(Reader reader) throws IOException {
        // Windows terminals often deliver ESC, '[' and 'A'/'B' as separate reads. Reader.ready()
        // is unreliable for JLine's terminal reader, so use its timed non-blocking API when
        // available. This keeps an Esc press responsive while reliably collecting arrow keys.
        if (reader instanceof NonBlockingReader nonBlocking) {
            int value = nonBlocking.read(500L);
            return value == NonBlockingReader.READ_EXPIRED ? -1 : value;
        }
        for (int attempt = 0; attempt < 250; attempt++) {
            if (reader.ready()) return reader.read();
            try { Thread.sleep(2); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return -1; }
        }
        return -1;
    }

    private static String escapeKey(Reader reader, int code) throws IOException {
        int finalCode = code;
        // CSI modifiers use forms such as ESC [ 1 ; 5 A. Consume them until the final key byte.
        for (int parts = 0; parts < 12 && finalCode >= '0' && finalCode <= '?'; parts++) {
            int next = readEscapePart(reader);
            if (next < 0) return "escape";
            finalCode = next;
        }
        return switch (finalCode) {
            case 'A' -> "up";
            case 'B' -> "down";
            case 'C' -> "right";
            case 'D' -> "left";
            case 'Z' -> "shift+tab";
            default -> "escape";
        };
    }

    private void execute(Command command) throws IOException {
        if (command instanceof Command.PrintLine print) {
            clearLiveView();
            out.write(print.text());
            if (!print.text().endsWith("\n")) out.write("\n");
            out.flush();
        } else if (command instanceof Command.Tick tick) {
            Thread.ofVirtual().start(() -> {
                try { Thread.sleep(tick.after()); inbox.offer(new WindowSizeMessage(terminal.getWidth(), terminal.getHeight())); }
                catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            });
        }
    }

    private void render() throws IOException {
        String view = model.view();
        if (view.equals(renderedView)) return;
        display.resize(terminal.getHeight(), terminal.getWidth());
        display.updateAnsi(List.of(view.split("\\n", -1)), 0);
        out.flush();
        renderedView = view;
    }

    private void clearLiveView() throws IOException {
        if (display != null) display.updateAnsi(List.of(), 0);
        renderedView = null;
    }
}
