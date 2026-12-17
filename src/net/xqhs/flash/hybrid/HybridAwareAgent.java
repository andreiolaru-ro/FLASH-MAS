package net.xqhs.flash.hybrid;

/**
 * Optional lifecycle hook for FLASH-MAS agents that maintain live-only telemetry
 * buffers and wish to distinguish historical catch-up replay from real-time LIVE execution.
 * <p>
 * Standard FLASH-MAS agents do NOT need to implement this interface.
 */
public interface HybridAwareAgent {
    default void setCatchUpReplayMode(boolean catchUp) {
    }
}