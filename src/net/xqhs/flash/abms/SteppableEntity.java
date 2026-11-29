package net.xqhs.flash.abms;

import net.xqhs.flash.core.agent.Agent;

public interface SteppableEntity extends Agent {
	// void preStep();

	void step();

	default boolean startSuspended() {
		return start();
	}

	/**
	 * Resets the entity to its initial state when a simulation run is restarted.
	 */
	default void reset() {
	}
}
