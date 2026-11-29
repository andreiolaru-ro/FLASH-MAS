package net.xqhs.flash.abms;

import java.util.ArrayList;
import java.util.List;

import abms.smartMeeting.ScenarioTrace;
import aggregate_logging.ALogging;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.Entity.EntityProxy;
import net.xqhs.flash.core.EntityCore;
import net.xqhs.flash.core.util.MultiTreeMap;

public class StepWiseExecutor extends EntityCore<Simulation>
		implements SimulationExecutor, EntityProxy<StepWiseExecutor> {

	protected static final String STEPS_PARAM = "steps";
	protected static final String STEP_PERIOD_PARAM = "stepPeriod";
	protected static final String WAIT_FOR_START_PARAM = "waitForStart";

	/** Interactive execution states for the step loop. */
	private enum ExecState {
		READY,
		RUNNING,
		PAUSED,
		STOPPED
	}

	int nSteps;
	long stepPeriodMs;
	Boolean waitForStartConfig = null;
	Thread executor;
	Simulation simulation;

	private final Object stateLock = new Object();
	private volatile ExecState state = ExecState.READY;
	private volatile boolean shutdown = false;
	private boolean needsReset = false;
	private long runGeneration = 0;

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
		// TODO why this does not work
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

		// TODO send suspend signal to non-step agents

		final boolean interactive = simulation.hasCentralMonitoring();
		boolean waitForStart = waitForStartConfig != null ? waitForStartConfig.booleanValue() : interactive;

		shutdown = false;
		needsReset = false;
		runGeneration = 0;
		state = waitForStart ? ExecState.READY : ExecState.RUNNING;

		for (Entity<?> entity : new ArrayList<>(simulation.getSimulationObjects()))
			if (entity instanceof SteppableEntity && !entity.isRunning())
				((SteppableEntity) entity).startSuspended();

		if (state == ExecState.READY)
			li("Executor initialized in READY state, waiting for Start command from central.");

		executor = new Thread(() -> {
			while (!shutdown) {
				boolean doReset;
				long myGen;

				synchronized (stateLock) {
					while (state != ExecState.RUNNING && !shutdown) {
						try {
							stateLock.wait();
						} catch (InterruptedException e) {
							// Re-check state after interrupt
						}
					}
					if (shutdown)
						break;
					doReset = needsReset;
					needsReset = false;
					myGen = runGeneration;
				}

				// Clear any stale interrupt flag left by a previous stopExecution() call
				Thread.interrupted();

				if (doReset) {
					li("Resetting simulation before starting new run...");
					simulation.resetSimulation();
				}

				for (long step = 0; step < nSteps && !shutdown; step++) {
					synchronized (stateLock) {
						while (state == ExecState.PAUSED && !shutdown) {
							try {
								stateLock.wait();
							} catch (InterruptedException e) {
								// Re-check state after interrupt
							}
						}
						if (shutdown || state == ExecState.STOPPED || runGeneration != myGen)
							break;
					}

					runStep(step);

					if (stepPeriodMs > 0 && state == ExecState.RUNNING && !shutdown) {
						try {
							Thread.sleep(stepPeriodMs);
						} catch (InterruptedException e) {
							// Woken up by stopExecution() or stop()
						}
					}

					synchronized (stateLock) {
						if (shutdown || state == ExecState.STOPPED || runGeneration != myGen)
							break;
					}
				}

				ALogging.getInstance().printAllAgr();
				ScenarioTrace.exportRun();

				// In headless mode, complete the simulation and exit; in interactive mode, stay alive for replay.
				if (!interactive) {
					simulation.executionCompleted();
					break;
				}

				synchronized (stateLock) {
					if (runGeneration == myGen) {
						state = ExecState.STOPPED;
						needsReset = true;
					}
				}
				li("Simulation run stopped/completed. Press Start to reset and run again.");
			}
		});
		executor.start();
		return true;
	}

	@Override
	public void startExecution() {
		synchronized (stateLock) {
			if (state == ExecState.RUNNING)
				return;
			if (state == ExecState.STOPPED) {
				runGeneration++;
				needsReset = true;
			}
			state = ExecState.RUNNING;
			li("Simulation started/resumed.");
			stateLock.notifyAll();
		}
	}

	@Override
	public void pauseExecution() {
		synchronized (stateLock) {
			if (state != ExecState.RUNNING)
				return;
			state = ExecState.PAUSED;
			li("Simulation paused.");
		}
	}

	@Override
	public void stopExecution() {
		synchronized (stateLock) {
			if (state == ExecState.READY || state == ExecState.STOPPED)
				return;
			state = ExecState.STOPPED;
			needsReset = true;
			li("Simulation stopped.");
			stateLock.notifyAll();
		}
		if (executor != null && executor != Thread.currentThread()) {
			executor.interrupt();
		}
	}

	protected void runStep(long step) {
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
		// All entities have been stepped, now update the simulation contexts
		for (SimulationContext context : simulation.getSimulationContexts())
			context.validateAndExecutePendingActions();
		simulation.stepCompleted();
	}

	@Override
	public boolean stop() {
		synchronized (stateLock) {
			shutdown = true;
			state = ExecState.STOPPED;
			stateLock.notifyAll();
		}
		if (executor != null && executor != Thread.currentThread()) {
			executor.interrupt();
			try {
				executor.join();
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