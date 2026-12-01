package dev.payvouch.core.recovery;

import java.time.Duration;

/** Recovery blueprint rules. */
public record RecoveryRules(
        Duration backupInterval,
        Duration restoreTestInterval,
        boolean automaticFailover) { }
