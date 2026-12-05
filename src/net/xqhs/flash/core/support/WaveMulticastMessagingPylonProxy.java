package net.xqhs.flash.core.support;

import net.xqhs.flash.core.agent.AgentWave;

/**
 * Marker interface for {@link WaveMessagingPylonProxy} implementations of pylons that can deliver an
 * {@link AgentWave} with multiple destinations in a single {@link #send(AgentWave)} call.
 */
public interface WaveMulticastMessagingPylonProxy extends WaveMessagingPylonProxy{
	// this is a marker interface.
}
