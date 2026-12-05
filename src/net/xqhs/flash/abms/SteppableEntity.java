package net.xqhs.flash.abms;

import net.xqhs.flash.core.agent.Agent;

public interface SteppableEntity extends Agent {
	// void preStep();

	void step();

	default long nextStep(long step) {
		return step + 1;
	}

	default boolean startSuspended() {
		return start();
	}
}
