package io.github.dengmeiluan.infra.mcp.key;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.BucketState;
import io.github.bucket4j.MathType;
import io.github.bucket4j.TokensInheritanceStrategy;
import io.github.bucket4j.distributed.serialization.DataOutputSerializationAdapter;
import io.github.bucket4j.distributed.serialization.Scope;
import io.github.bucket4j.distributed.versioning.Versions;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;

/** Shared Bucket4j state operations for memory and JDBC key stores. */
final class McpKeyRateBucket {

    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private McpKeyRateBucket() {
    }

    static Decision tryConsume(byte[] serializedState, int requestsPerMinute, long nowMillis,
                               long windowStartMillis, long windowCount) {
        long nowNanos = Math.multiplyExact(nowMillis, NANOS_PER_MILLI);
        BucketConfiguration configuration = configuration(requestsPerMinute);
        DecodedState decoded = serializedState == null ? null : deserialize(serializedState);
        BucketState state = decoded == null
                ? initialState(configuration, requestsPerMinute, nowNanos, windowStartMillis, windowCount)
                : decoded.state;
        if (decoded != null) {
            state.setConfiguration(configuration(decoded.requestsPerMinute));
        }

        boolean configurationChanged = decoded != null && decoded.requestsPerMinute != requestsPerMinute;
        if (configurationChanged) {
            state.refillAllBandwidth(nowNanos);
            state.replaceConfiguration(configuration, TokensInheritanceStrategy.PROPORTIONALLY, nowNanos);
        }
        state.refillAllBandwidth(nowNanos);

        long waitNanos = state.calculateDelayNanosAfterWillBePossibleToConsume(1L, nowNanos, false);
        if (waitNanos > 0L) {
            return new Decision(false, (int) Math.max(1L,
                    Math.min(Integer.MAX_VALUE, (waitNanos + NANOS_PER_SECOND - 1L) / NANOS_PER_SECOND)),
                    configurationChanged ? serialize(state, requestsPerMinute) : null);
        }
        state.consume(1L);
        return new Decision(true, 0, serialize(state, requestsPerMinute));
    }

    static byte[] refreshConfiguration(byte[] serializedState, int requestsPerMinute, long nowMillis) {
        if (serializedState == null || requestsPerMinute <= 0) {
            return serializedState;
        }
        DecodedState decoded = deserialize(serializedState);
        if (decoded.requestsPerMinute == requestsPerMinute) {
            return serializedState;
        }
        long nowNanos = Math.multiplyExact(nowMillis, NANOS_PER_MILLI);
        decoded.state.setConfiguration(configuration(decoded.requestsPerMinute));
        decoded.state.refillAllBandwidth(nowNanos);
        decoded.state.replaceConfiguration(configuration(requestsPerMinute),
                TokensInheritanceStrategy.PROPORTIONALLY, nowNanos);
        return serialize(decoded.state, requestsPerMinute);
    }

    private static BucketState initialState(BucketConfiguration configuration, int requestsPerMinute,
                                            long nowNanos, long windowStartMillis, long windowCount) {
        long startNanos = nowNanos;
        long usedInCurrentWindow = 0L;
        if (windowStartMillis > 0L && windowStartMillis <= nowNanos / NANOS_PER_MILLI
                && nowNanos / NANOS_PER_MILLI - windowStartMillis < 60_000L) {
            startNanos = Math.multiplyExact(windowStartMillis, NANOS_PER_MILLI);
            usedInCurrentWindow = Math.min(requestsPerMinute, Math.max(0L, windowCount));
        }
        BucketState state = BucketState.createInitialState(configuration, MathType.INTEGER_64_BITS, startNanos);
        if (usedInCurrentWindow > 0L) {
            state.consume(usedInCurrentWindow);
        }
        state.refillAllBandwidth(nowNanos);
        return state;
    }

    private static BucketConfiguration configuration(int requestsPerMinute) {
        Bandwidth bandwidth = Bandwidth.builder().capacity(requestsPerMinute)
                .refillGreedy(requestsPerMinute, Duration.ofMinutes(1L))
                .build();
        return BucketConfiguration.builder().addLimit(bandwidth).build();
    }

    private static DecodedState deserialize(byte[] bytes) {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int requestsPerMinute = input.readInt();
            BucketState state = BucketState.deserialize(DataOutputSerializationAdapter.INSTANCE, input);
            return new DecodedState(requestsPerMinute, state);
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to read persisted MCP rate-limit state", ex);
        }
    }

    private static byte[] serialize(BucketState state, int requestsPerMinute) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
             DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeInt(requestsPerMinute);
            BucketState.serialize(DataOutputSerializationAdapter.INSTANCE, output, state,
                    Versions.v_8_10_0, Scope.PERSISTED_STATE);
            output.flush();
            return bytes.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to persist MCP rate-limit state", ex);
        }
    }

    private static final class DecodedState {
        private final int requestsPerMinute;
        private final BucketState state;

        private DecodedState(int requestsPerMinute, BucketState state) {
            this.requestsPerMinute = requestsPerMinute;
            this.state = state;
        }
    }

    static final class Decision {
        private final boolean allowed;
        private final int retryAfterSeconds;
        private final byte[] state;

        private Decision(boolean allowed, int retryAfterSeconds, byte[] state) {
            this.allowed = allowed;
            this.retryAfterSeconds = retryAfterSeconds;
            this.state = state;
        }

        boolean isAllowed() {
            return allowed;
        }

        int getRetryAfterSeconds() {
            return retryAfterSeconds;
        }

        byte[] getState() {
            return state == null ? null : Arrays.copyOf(state, state.length);
        }
    }
}
