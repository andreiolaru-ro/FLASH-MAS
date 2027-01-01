package net.xqhs.flash.abms;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;


import abms.smartMeeting.ScenarioTrace;
import aggregate_logging.ALogging;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.Entity.EntityProxy;
import net.xqhs.flash.core.EntityCore;
import net.xqhs.flash.core.util.MultiTreeMap;

/**
 * Step-synchronized {@link SimulationExecutor} that advances all simulation entities one tick at a time.
 * <p>
 * In headless runs (without central monitoring), execution starts automatically and completes after {@code nSteps}.
 * In interactive runs (with central monitoring attached), execution waits for {@link #startExecution()} and supports
 * lock-free pause, resume, stop, and reset via {@code volatile} flags and {@link LockSupport}.
 */
public class StepWiseExecutor extends EntityCore<Simulation>
		implements SimulationExecutor, EntityProxy<StepWiseExecutor> {

	protected static final String STEPS_PARAM = "steps";
	/** Optional real-time pacing: minimum duration of a step, in milliseconds (0 = run as fast as possible). */
	protected static final String STEP_PERIOD_PARAM = "stepPeriod";
	/** Optional override to wait (or not) for an external Start command before step 0. */
	protected static final String WAIT_FOR_START_PARAM = "waitForStart";

	int nSteps;
	long stepPeriodMs;
	Boolean waitForStartConfig = null;
	volatile Thread executor;
	Simulation simulation;

	private volatile boolean paused = false;
	private volatile boolean stopped = false;
	private volatile boolean needsReset = false;
	private volatile boolean shutdown = false;

	private long totalStepNanos = 0;
	private long measuredSteps = 0;

	@Override
	public String getEntityName() {
		return getName();
	}

	@Override
	public boolean configure(MultiTreeMap configuration) {
		if (!super.configure(configuration))
			return false;
		nSteps = configuration.containsKey(STEPS_PARAM) ? Integer.parseInt(configuration.getAValue(STEPS_PARAM)) : 100;
		stepPeriodMs = configuration.containsKey(STEP_PERIOD_PARAM)
				? Long.parseLong(configuration.getAValue(STEP_PERIOD_PARAM)) : 0;
		if (configuration.containsKey(WAIT_FOR_START_PARAM))
			waitForStartConfig = Boolean.valueOf(Boolean.parseBoolean(configuration.getAValue(WAIT_FOR_START_PARAM)));
		return true;
	}

	@Override
	public boolean addContext(EntityProxy<Simulation> context) {
		simulation = (Simulation) context;
		simulation.registerExecutor(this);
		return true;
	}

	@Override
	public boolean addGeneralContext(EntityProxy<? extends Entity<?>> context) {
		super.addGeneralContext(context);
		if (!(context instanceof Simulation))
			return true;
		simulation = (Simulation) context;
		simulation.registerExecutor(this);
		return true;
	}

	@Override
	public boolean start() {
		super.start();
		li("Starting executor with [] contexts and [] agents.", simulation.getSimulationContexts().size(),
				simulation.getSimulationObjects().size());

		final boolean interactive = simulation.hasCentralMonitoring();
		boolean waitForStart = waitForStartConfig != null ? waitForStartConfig.booleanValue() : interactive;

		shutdown = false;
		stopped = false;
		needsReset = false;
		paused = waitForStart;

		for (Entity<?> entity : new ArrayList<>(simulation.getSimulationObjects()))
			if (entity instanceof SteppableEntity && !entity.isRunning())
				((SteppableEntity) entity).startSuspended();

		if (paused)
			li("Executor initialized in PAUSED state, waiting for Start command from central.");

		executor = new Thread(() -> {
			while (!shutdown) {
				// Wait until started (initial READY state or after a Stop)
				while ((paused || stopped) && !shutdown)
					LockSupport.park();
				if (shutdown)
					break;

				if (needsReset) {
					needsReset = false;
					totalStepNanos = 0;
					measuredSteps = 0;
					li("Resetting simulation before starting new run...");
					simulation.resetSimulation();
				}

				for (long step = 0; step < nSteps && !shutdown && !stopped && !needsReset; step++) {
					while (paused && !stopped && !needsReset && !shutdown)
						LockSupport.park();
					if (shutdown || stopped || needsReset)
						break;

					runStep(step);

					if (stepPeriodMs > 0) {
						long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(stepPeriodMs);
						while (!shutdown && !stopped && !needsReset && !paused) {
							long remaining = deadline - System.nanoTime();
							if (remaining <= 0)
								break;
							LockSupport.parkNanos(remaining);
						}
					}
				}

				ALogging.getInstance().printAllAgr();
				ScenarioTrace.exportRun();

				// In headless mode, complete the simulation and exit; in interactive mode, stay alive for replay.
				if (!interactive) {
					simulation.executionCompleted();
					break;
				}

				// If the run finished all nSteps naturally, mark it stopped so the next Start resets from step 0.
				if (!stopped && !needsReset) {
					needsReset = true;
					stopped = true;
				}
				li("Simulation run stopped/completed. Press Start to reset and run again.");
			}
		}, "StepWiseExecutor");
		executor.start();
		return true;
	}

	@Override
	public void startExecution() {
		stopped = false;
		paused = false;
		li("Simulation started/resumed.");
		LockSupport.unpark(executor);
	}

	@Override
	public void pauseExecution() {
		if (stopped || paused)
			return;
		paused = true;
		li("Simulation paused.");
		LockSupport.unpark(executor);
	}

	@Override
	public void stopExecution() {
		if (stopped)
			return;
		needsReset = true;
		stopped = true;
		paused = false;
		li("Simulation stopped.");
		LockSupport.unpark(executor);
	}

	protected void runStep(long step) {
		long t0 = System.nanoTime();
		li("Step []", Long.valueOf(step));
		// Iterate over a copy to avoid ConcurrentModificationException when entities deregister during the step.
		ScenarioTrace.setStep(step);
		List<Entity<?>> snapshot = new ArrayList<>(simulation.getSimulationObjects());
		simulation.clearDeregistered();
		for (Entity<?> entity : snapshot) {
			// Check if entity is still registered before sending events
			if (simulation.isDeregistered(entity))
				continue;
			// Push pending events to the entity from all contexts
			for (SimulationContext context : simulation.getSimulationContexts()) {
				context.sendEvents(entity);
				// If the entity deregistered during event processing, stop
				if (simulation.isDeregistered(entity))
					break;
			}
			// Check again after all events have been delivered
			if (simulation.isDeregistered(entity))
				continue;
			if (entity instanceof SteppableEntity)
				((SteppableEntity) entity).step();
			else if (entity instanceof Patch)
				((Patch) entity).step();
		}
		for (SimulationContext context : simulation.getSimulationContexts())
			context.validateAndExecutePendingActions();
		simulation.stepCompleted();
		totalStepNanos += (System.nanoTime() - t0);
		measuredSteps++;
		// --- BENCHMARK LOG  ---
		if (measuredSteps % 25 == 0) {
			double avgMs = (totalStepNanos / (double) measuredSteps) / 1_000_000.0;
			Runtime rt = Runtime.getRuntime();
			long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
			String line = String.format("[Benchmark] step=%d | agents=%d | avgStep=%.2f ms | heapUsed=%d MB%n",
					step, simulation.getSimulationObjects().size(), avgMs, usedMb);
			System.out.print(line);
			try {
				Files.writeString(Path.of("benchmark_results.log"), line,
						StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			} catch (IOException e) {
				System.err.println("Failed to write benchmark step log: " + e.getMessage());
			}
		}
		// --- END BENCHMARK LOG ---
	}

	@Override
	public boolean stop() {
		shutdown = true;
		stopped = true;
		paused = false;
		Thread execThread = executor;
		if (execThread != null && execThread != Thread.currentThread()) {
			LockSupport.unpark(execThread);
			try {
				execThread.join();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		return super.stop();
	}

	@SuppressWarnings("unchecked")
	@Override
	public EntityProxy<StepWiseExecutor> asContext() {
		return this;
	}
}
