package com.mewcode.command;

import java.util.List;
import java.util.Objects;

/** Immutable command metadata and its UI-independent action. */
public record Command(String name, List<String> aliases, String description, Kind kind,
                      boolean hidden, boolean skill, Handler handler) {
    public Command {
        aliases = List.copyOf(aliases);
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(handler, "handler");
    }

    public Command(String name, List<String> aliases, String description, Kind kind, boolean hidden, Handler handler) {
        this(name, aliases, description, kind, hidden, false, handler);
    }

    @FunctionalInterface
    public interface Handler {
        void handle(Ui ui) throws Exception;
    }
}
