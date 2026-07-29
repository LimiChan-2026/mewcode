package com.mewcode.hook;

import java.util.List;

public record Condition(CombineMode mode, List<AtomCondition> atoms) {
    public Condition { atoms = atoms == null ? List.of() : List.copyOf(atoms); }
}
