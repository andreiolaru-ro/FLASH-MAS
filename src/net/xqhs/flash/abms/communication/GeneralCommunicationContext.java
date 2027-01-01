package net.xqhs.flash.abms.communication;

import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.xqhs.flash.abms.Patch;
import net.xqhs.flash.abms.Simulation;
import net.xqhs.flash.abms.SteppableEntity;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.agent.AgentWave;
import net.xqhs.flash.core.shard.AgentShardDesignation;
import net.xqhs.flash.core.shard.AgentShardDesignation.StandardAgentShard;
import net.xqhs.flash.core.support.NameBasedMessagingShard;
import net.xqhs.flash.core.support.WaveMessagingPylonProxy;
import net.xqhs.flash.core.support.WaveReceiver;

public class GeneralCommunicationContext extends CommunicationContext
		implements WaveMessagingPylonProxy {

	/** Step-synchronized outgoing waves between simulated entities (thread-safe for concurrent UI/M&C traffic). */
	protected Queue<AgentWave>			pendingWaves	= new ConcurrentLinkedQueue<>();
	/** Registered WaveReceivers for direct delivery to non-steppable infrastructure entities (e.g., M&C, Node/Simulation). */
	protected Map<String, WaveReceiver>	receivers		= new ConcurrentHashMap<>();
	protected Simulation				simulation;

	@Override
	public boolean addGeneralContext(EntityProxy<? extends Entity<?>> context) {
		if(context instanceof Simulation)
			simulation = (Simulation) context;
		return super.addGeneralContext(context);
	}

	@Override
	public boolean broadcast(EntityProxy<?> sender, AgentWave wave) {
		return false;
	}

	@Override
	public boolean sendWaveTo(EntityProxy<?> target, AgentWave wave) {
		String to = wave.getFirstDestinationElement();
		if(to == null)
			return ler(false, "Target empty in wave", wave);

		Optional<Entity<?>> targetEntity = simulation != null
				? simulation.getSimulationObjects().stream().filter(e -> to.equals(e.getName())).findFirst()
				: Optional.empty();
		boolean isSimulatedAgent = targetEntity.isPresent()
				&& (targetEntity.get() instanceof SteppableEntity || targetEntity.get() instanceof Patch);
		// Deliver immediately to non-steppable infrastructure entities (M&C, Simulation/Node) so control
		// commands and monitoring updates work even while the simulation executor is paused or stopped.
		// Messages targeting simulated agents remain queued in pendingWaves for step-synchronized delivery.
		if(!isSimulatedAgent && receivers.containsKey(to)) {
			receivers.get(to).receive(wave);
			return true;
		}
		if(!targetEntity.isPresent())
			return ler(false, "Target empty or not found in wave", wave);

		String[] dests = wave.getDestinationElements();
		boolean isRemoteControl = dests.length > 1 && "remote".equals(dests[1]);

		if((!isSimulatedAgent || isRemoteControl) && receivers.containsKey(to)) {
			receivers.get(to).receive(wave);
			return true;
		}

		pendingWaves.add(wave);
		return true;
	}

	@Override
	public void validateAndExecutePendingActions() {
		AgentWave wave;
		while((wave = pendingWaves.poll()) != null) {
			String to = wave.getFirstDestinationElement();
			if(to == null) {
				lw("Empty target in wave", wave);
				continue;
			}
			Optional<Entity<?>> target = simulation.getSimulationObjects().stream()
					.filter(e -> to.equals(e.getName())).findFirst();
			if(target.isPresent())
				deliverToEntity(to, wave);
			else
				lw("Message target disappeared", to);
		}
	}

	@Override
	public String getRecommendedShardImplementation(AgentShardDesignation shardType) {
		if(shardType.equals(AgentShardDesignation.standardShard(StandardAgentShard.MESSAGING)))
			return NameBasedMessagingShard.class.getName();
		return null;
	}

	@Override
	public String getEntityName() {
		return name != null ? name : "GeneralCommunication";
	}

	@Override
	public boolean register(String entityName, WaveReceiver receiver) {
		if(entityName == null || receiver == null)
			return false;
		receivers.put(entityName, receiver);
		return true;
	}

	@Override
	public boolean unregister(String entityName, WaveReceiver registeredReceiver) {
		if(entityName == null)
			return false;
		return receivers.remove(entityName, registeredReceiver);
	}

	@Override
	public boolean send(AgentWave wave) {
		return sendWaveTo(null, wave);
	}

	/**
	 * Clears queued waves from a previous run while keeping registered receivers intact.
	 */
	@Override
	public void reset() {
		super.reset();
		pendingWaves.clear();
	}
}