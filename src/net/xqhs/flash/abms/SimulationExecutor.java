package net.xqhs.flash.abms;

import net.xqhs.flash.core.Entity;

/**
 * Interface for entities that drive the execution of a {@link Simulation}
 * and optionally support interactive lifecycle control (start/resume, pause, stop).
 */
public interface SimulationExecutor extends Entity<Simulation> {
	/** Starts or resumes simulation execution. */
	default void startExecution() {}

	/** Pauses simulation execution between steps. */
	default void pauseExecution() {}

	/** Stops the current simulation run (allowing a subsequent start to reset and replay in interactive mode). */
	default void stopExecution() {}
}
