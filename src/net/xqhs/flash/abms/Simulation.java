/**
 * Starts only non-steppable, non-executor entities first so contexts and central monitoring
 * are registered and ready before the {@link SimulationExecutor} starts.
 */
package net.xqhs.flash.abms;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.Entity.EntityProxy;
import net.xqhs.flash.core.node.Node;
import net.xqhs.flash.core.support.PylonProxy;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.remoteOperation.CentralMonitoringAndControlEntity;

public class Simulation extends Node implements EntityProxy<Simulation> {
	// protected Topology<P> topology;

	protected Set<SimulationContext>	simulationContexts	= new HashSet<>();
	protected Set<Entity<?>>			simulationObjects	= new HashSet<>();
	/** Simulation objects deregistered since the last {@link #clearDeregistered()}, usually none or a few. */
	protected Set<Entity<?>>			deregistered		= new HashSet<>();
	protected SimulationExecutor		executor;

	// Multi-run support: each run constructs a fresh Simulation, which registers itself
	// as the lastInstance on start() and uses the latch to signal completion.
	private static volatile Simulation lastInstance;
	private final CountDownLatch		completionLatch		= new CountDownLatch(1);
	protected Map<String, Entity<?>> simulationObjectsByName = new ConcurrentHashMap<>();

	@Override
	public void registerEntity(String entityType, Entity<?> entity, String entityName) {
		super.registerEntity(entityType, entity, entityName);
		if(entity instanceof SimulationContext)
			simulationContexts.add((SimulationContext) entity);
		else {
			simulationObjects.add(entity);
			String key = entityName != null ? entityName : entity.getName();
			if(key != null)
				simulationObjectsByName.put(key, entity);
			if(!deregistered.isEmpty())
				deregistered.remove(entity);
		}
	}

	public Entity<?> getSimulationObject(String entityName) {
		return entityName != null ? simulationObjectsByName.get(entityName) : null;
	}

	public void deregisterEntity(Entity<?> entity) {
		if(simulationObjects.remove(entity)) {
			if(entity.getName() != null)
				simulationObjectsByName.remove(entity.getName(), entity);
			deregistered.add(entity);
		}
	}

	public void deregisterEntity(EntityProxy<?> proxy) {
		simulationObjects.removeIf(entity -> {
			boolean match = entity == proxy || entity.asContext() == proxy;
			if(match) {
				if(entity.getName() != null)
					simulationObjectsByName.remove(entity.getName(), entity);
				deregistered.add(entity);
			}
			return match;
		});
	}

	public void registerExecutor(SimulationExecutor _executor) {
		this.executor = _executor;
		lf("Executor registered");
	}
	
	public Set<SimulationContext> getSimulationContexts() {
		return simulationContexts;
	}
	
	public Set<Entity<?>> getSimulationObjects() {
		return simulationObjects;
	}

	public PylonProxy getSimulationPylonProxy() {
		return nodePylonProxy;
	}
	
	@Override
	public boolean configure(MultiTreeMap configuration) {
		if(!super.configure(configuration))
			return false;
		lastInstance = this;
		return true;
	}

	/**
	 * Tells whether an entity was deregistered since the last {@link #clearDeregistered()}.
	 */
	public boolean isDeregistered(Entity<?> entity) {
		return !deregistered.isEmpty() && deregistered.contains(entity);
	}

	/**
	 * Forgets the entities deregistered so far, see {@link #isDeregistered(Entity)}.
	 */
	public void clearDeregistered() {
		deregistered.clear();
	}
	
	/**
	 * Override in simulation to ONLY start non-steppable entities as the executor will handle the steppable ones.
	 */
	@Override
	protected void startAndRegister(List<Entity<?>> entities, boolean isNodeStart) {
		super.startAndRegister(entities.stream()
				.filter(entity -> !(entity instanceof SteppableEntity) && !(entity instanceof SimulationExecutor))
				.collect(Collectors.toList()), isNodeStart);
	}

	@Override
	public boolean start() {
		if(!super.start())
			return false;
		if(executor != null)
			return executor.start();
		return true;
	}

	public static Simulation getLastInstance() {
		return lastInstance;
	}

	public void awaitCompletion() {
		try {
			completionLatch.await();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
	
	@Override
	public String getEntityName() {
		return "Simulation";
	}
	
	@SuppressWarnings("unchecked")
	@Override
	public EntityProxy<Simulation> asContext() {
		return this;
	}

	public void executionCompleted() {
		// TODO change this when making simulation the node
		completionLatch.countDown();
		stop();
	}
	
	public void stepCompleted() {
        // Deleted visualisation usage
	}

	/**
	 * @return {@code true} if a {@link CentralMonitoringAndControlEntity} is registered on this simulation node.
	 */
	public boolean hasCentralMonitoring() {
		return entityOrder.stream().anyMatch(e -> e instanceof CentralMonitoringAndControlEntity);
	}

	/**
	 * Resets all registered {@link SimulationContext}s and {@link SteppableEntity} instances
	 * to their initial state before starting a new interactive run.
	 */
	public void resetSimulation() {
		clearDeregistered();
		for(SimulationContext context : simulationContexts) {
			context.reset();
		}
		for(Entity<?> entity : simulationObjects) {
			if(entity instanceof SteppableEntity) {
				((SteppableEntity) entity).reset();
			}
		}
		lf("Simulation reset completed.");
	}

	/**
	 * Routes global/node control operations targeting a {@link SimulationExecutor}
	 * to its execution lifecycle methods (start/resume, pause, stop).
	 */
	@Override
	protected boolean handleEntityOperation(Entity<?> targetEntity, String operation) {
		if(targetEntity instanceof SimulationExecutor) {
			SimulationExecutor exec = (SimulationExecutor) targetEntity;
			switch(operation) {
				case "START_APPLICATION":
				case "standard-start":
					exec.startExecution();
					return true;
				case "PAUSE_APPLICATION":
					exec.pauseExecution();
					return true;
				case "STOP_APPLICATION":
				case "standard-stop":
					exec.stopExecution();
					return true;
				default:
					break;
			}
		}
		return super.handleEntityOperation(targetEntity, operation);
	}
}
