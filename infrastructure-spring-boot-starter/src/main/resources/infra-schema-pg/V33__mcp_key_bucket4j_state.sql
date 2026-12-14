-- Persist Bucket4j state so rate limits are shared across service instances and restarts.
CREATE TABLE IF NOT EXISTS infra_mcp_key_rate_bucket (
    key_id VARCHAR(64) NOT NULL PRIMARY KEY,
    state_data BYTEA NOT NULL
);

COMMENT ON TABLE infra_mcp_key_rate_bucket IS 'Shared Bucket4j token-bucket state for MCP API key smooth rate limiting';
