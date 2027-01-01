package abms.benchmark;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import net.xqhs.flash.abms.SteppableEntity;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.EntityCore;
import net.xqhs.flash.core.agent.AgentEvent;
import net.xqhs.flash.core.agent.AgentEvent.AgentEventType;
import net.xqhs.flash.core.shard.AgentShard;
import net.xqhs.flash.core.shard.AgentShardDesignation;
import net.xqhs.flash.core.shard.AgentShardDesignation.StandardAgentShard;
import net.xqhs.flash.core.shard.ShardContainer;
import net.xqhs.flash.core.support.MessagingPylonProxy;
import net.xqhs.flash.core.support.MessagingShard;
import net.xqhs.flash.core.support.Pylon;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.core.util.PlatformUtils;
import net.xqhs.flash.remoteOperation.PropertyContainer;
import net.xqhs.flash.remoteOperation.RemoteOperationShard;

/**
 * Lightweight steppable agent for benchmarking multi-plot Web UI visualization at scale.
 */
public class ScaleAgent extends EntityCore<Pylon> implements SteppableEntity, ShardContainer, PropertyContainer {

	private static final long serialVersionUID = 1L;
	private static final String[] GROUPS = { "Alpha", "Beta", "Gamma", "Delta" };
	private static final String[] COLORS = { "#2196F3", "#4CAF50", "#FF9800", "#E91E63" };
	private static final Set<String> PROPERTIES = Collections.unmodifiableSet(
			new HashSet<>(Arrays.asList("x", "y", "group", "value", "color")));

	protected RemoteOperationShard remoteOp = new RemoteOperationShard();
	protected MessagingShard messagingShard = null;

	private int gridSize = 100;
	private int initX;
	private int initY;
	private int x;
	private int y;
	private int groupIdx;
	private double value;

	public ScaleAgent() {
		remoteOp.addContext(this);
		remoteOp.configure(new MultiTreeMap());
	}

	@Override
	public boolean configure(MultiTreeMap configuration) {
		if (!super.configure(configuration))
			return false;
		if (configuration.isSet("gridSize"))
			gridSize = Integer.parseInt(configuration.getFirstValue("gridSize"));

		ThreadLocalRandom rnd = ThreadLocalRandom.current();
		initX = configuration.isSet("x") ? Integer.parseInt(configuration.getFirstValue("x")) : rnd.nextInt(gridSize);
		initY = configuration.isSet("y") ? Integer.parseInt(configuration.getFirstValue("y")) : rnd.nextInt(gridSize);
		groupIdx = configuration.isSet("group")
				? Integer.parseInt(configuration.getFirstValue("group")) % GROUPS.length
				: rnd.nextInt(GROUPS.length);
		resetState();
		return true;
	}

	private void resetState() {
		this.x = this.initX;
		this.y = this.initY;
		this.value = 50.0 + (groupIdx * 10.0);
	}

	@Override
	public boolean start() {
		if (!super.start())
			return false;
		if (messagingShard != null)
			messagingShard.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_START));
		remoteOp.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_START));
		remoteOp.registerOutputProperties(this, PROPERTIES);
		return true;
	}

	@Override
	public boolean stop() {
		remoteOp.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_STOP));
		if (messagingShard != null)
			messagingShard.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_STOP));
		return super.stop();
	}

	@Override
	public boolean addGeneralContext(EntityProxy<? extends Entity<?>> context) {
		if (context instanceof MessagingPylonProxy && messagingShard == null) {
			String rec = ((MessagingPylonProxy) context)
					.getRecommendedShardImplementation(StandardAgentShard.MESSAGING.toAgentShardDesignation());
			if (rec != null) {
				messagingShard = PlatformUtils.quickInstance(rec);
				if (messagingShard != null) {
					messagingShard.addContext(this);
					messagingShard.addGeneralContext(context);
				}
			}
		}
		remoteOp.addGeneralContext(context);
		return super.addGeneralContext(context);
	}

	@Override
	public void step() {
		if (!isRunning())
			return;
		ThreadLocalRandom rnd = ThreadLocalRandom.current();
		x = (x + rnd.nextInt(3) - 1 + gridSize) % gridSize;
		y = (y + rnd.nextInt(3) - 1 + gridSize) % gridSize;
		value = Math.max(0.0, Math.min(100.0, value + (rnd.nextDouble() - 0.5) * 6.0));
		if (rnd.nextInt(50) == 0)
			groupIdx = rnd.nextInt(GROUPS.length);

		remoteOp.step();
	}

	@Override
	public Map<String, String> getProperties(Set<String> properties) {
		Map<String, String> metrics = new HashMap<>(8);
		metrics.put("x", String.valueOf(x));
		metrics.put("y", String.valueOf(y));
		metrics.put("group", GROUPS[groupIdx]);
		metrics.put("value", String.format("%.1f", value));
		metrics.put("color", COLORS[groupIdx]);
		return metrics;
	}

	@Override
	public boolean postAgentEvent(AgentEvent event) {
		if (event.getType() == AgentEventType.AGENT_STOP)
			return stop();
		return true;
	}

	@Override
	public AgentShard getAgentShard(AgentShardDesignation designation) {
		if (StandardAgentShard.REMOTE.toAgentShardDesignation().equals(designation))
			return remoteOp;
		if (StandardAgentShard.MESSAGING.toAgentShardDesignation().equals(designation))
			return messagingShard;
		return null;
	}

	@Override
	public String getEntityName() {
		return getName();
	}

	@Override
	public void reset() {
		resetState();
	}
}
