package io.github.dengmeiluan.infra.core;

/**
 * Result of an O(1) Redis key probe (EXISTS/TYPE/TTL).
 *
 * <p>Only read-only single-key commands are ever issued; enumeration
 * commands (KEYS/SCAN) are forbidden by the security guard test.</p>
 */
public enum RedisKeyProbeOutcome {
    /** Key exists on the target Redis database. */
    FOUND,
    /** Key does not exist (EXISTS returned 0). */
    NOT_FOUND,
    /** Authentication failed before any command could run. */
    AUTH_FAILED,
    /** Connected but the credential lacks permission for the probe. */
    PERMISSION_LIMITED,
    /** Network boundary failure (unreachable/timeout). */
    UNREACHABLE,
    /** Blocked by policy (e.g. production environment). */
    POLICY_BLOCKED,
    /** The connection id could not be resolved to a locator. */
    CONNECTION_NOT_FOUND
}
