package com.mewcode.agent;

import com.mewcode.permission.Outcome;

import java.util.Optional;

/**
 * Escalates a child Agent approval request to a host such as the main TUI.
 * Returning empty leaves the request on the child Agent's normal event stream.
 */
@FunctionalInterface
public interface ApprovalUpgrader {
    ApprovalUpgrader DEFAULT = (cancel, request) -> Optional.empty();

    Optional<Outcome> upgrade(CancelToken cancel, ApprovalRequest request);
}
