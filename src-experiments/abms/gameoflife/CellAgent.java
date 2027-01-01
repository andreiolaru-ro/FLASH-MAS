/**
 * Steppable agent representing a single cell in Conway's Game of Life.
 * Exchanges neighbor states over two step phases (broadcast, then rule evaluation)
 * and exposes cell metrics to central monitoring via {@link RemoteOperationShard}.
 */
package abms.gameoflife;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.xqhs.flash.abms.EnvironmentLinkShard;
import net.xqhs.flash.abms.SteppableEntity;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.Entity.EntityProxy;
import net.xqhs.flash.core.agent.AgentEvent;
import net.xqhs.flash.core.agent.AgentEvent.AgentEventType;
import net.xqhs.flash.core.agent.AgentWave;
import net.xqhs.flash.core.shard.AgentShard;
import net.xqhs.flash.core.shard.AgentShardDesignation;
import net.xqhs.flash.core.shard.AgentShardDesignation.StandardAgentShard;
import net.xqhs.flash.core.shard.ShardContainer;
import net.xqhs.flash.core.support.MessagingPylonProxy;
import net.xqhs.flash.core.support.MessagingShard;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.core.util.PlatformUtils;
import net.xqhs.flash.remoteOperation.PropertyContainer;
import net.xqhs.flash.remoteOperation.RemoteOperationShard;
import testing.AgentPingPongPlain;
import net.xqhs.flash.gui.GUILoad;
import net.xqhs.flash.gui.structure.Element;

public class CellAgent extends AgentPingPongPlain implements SteppableEntity, ShardContainer, PropertyContainer {

	private static final long serialVersionUID = 1L;

	protected EnvironmentLinkShard envLink = new EnvironmentLinkShard();
	protected RemoteOperationShard remoteOp = new RemoteOperationShard();
	protected MessagingShard messagingShard = null;
	private boolean initialState = false;

	private int row = 0;
	private int col = 0;
	private boolean isAlive = false;
	private boolean nextState = false;

	private Set<String> neighbors = new HashSet<>();
	private int aliveNeighborsCount = 0;
	private int stepPhase = 0;

	private static final String CELL_GUI_FILE = "src-experiments/abms/gameoflife/cell-gui.yml";
	private static Element cellGuiTemplate = null;

	public CellAgent(MultiTreeMap configuration) {
		super();
		super.configure(configuration);
		envLink.addContext(this);
		remoteOp.addContext(this);
		remoteOp.configure(new MultiTreeMap());

		if (getName() != null) {
			String[] parts = getName().split("_");
			if (parts.length >= 3) {
				this.row = Integer.parseInt(parts[1]);
				this.col = Integer.parseInt(parts[2]);
			}
		}

		if (configuration.isSet("initialState")) {
			this.initialState = Boolean.parseBoolean(configuration.getFirstValue("initialState"));
			this.isAlive = this.initialState;
			this.nextState = this.initialState;
		}
		if (configuration.isSet("neighbor")) {
			this.neighbors.addAll(configuration.getValues("neighbor"));
		}
	}

	@Override
	public boolean start() {
		if (!super.start())
			return false;

		if (messagingShard != null)
			messagingShard.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_START));

		remoteOp.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_START));
		Set<String> properties = new HashSet<>(Arrays.asList("x", "y", "isAlive", "statusVal", "state", "color"));
		remoteOp.registerOutputProperties(this, properties);
		synchronized (CellAgent.class) {
			if (cellGuiTemplate == null) {
				cellGuiTemplate = GUILoad.load(
						new MultiTreeMap().addOneValue(GUILoad.FILE_SOURCE_PARAMETER, CELL_GUI_FILE),
						getLogger());
			}
		}
		if (cellGuiTemplate != null) {
			Element cellGui = (Element) cellGuiTemplate.clone();
			Element stateLabel = cellGui.getChild("cell-state", "content");
			if (stateLabel != null)
				stateLabel.setValue(String.valueOf(isAlive));
			remoteOp.addGuiElement(cellGui);
		}
		return true;
	}

	@Override
	public boolean stop() {
		remoteOp.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_STOP));
		if (messagingShard != null)
			messagingShard.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_STOP));
		return super.stop();
	}

	// Instantiate the recommended messaging shard directly so RemoteOperationShard can reach M&C
	// through GeneralCommunicationContext (EnvironmentLinkShard captures CommunicationContext before PylonProxy).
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
		envLink.addGeneralContext(context);
		remoteOp.addGeneralContext(context);
		return super.addGeneralContext(context);
	}

	@Override
	public synchronized void step() {
		if (!isRunning()) return;

		boolean previousState = isAlive;

		if (stepPhase % 2 == 0) {
			for (String neighborName : neighbors) {
				JsonObject msg = new JsonObject();
				msg.addProperty("sender", getName());
				msg.addProperty("isAlive", isAlive);

				AgentWave wave = new AgentWave(msg.toString(), neighborName, "gol-endpoint")
						.addSourceElementFirst(getName());

				if (!send(wave)) {
					le("Failed to send state message to neighbor: " + neighborName);
				}
			}
		} else {
			if (isAlive) {
				nextState = (aliveNeighborsCount == 2 || aliveNeighborsCount == 3);
			} else {
				nextState = (aliveNeighborsCount == 3);
			}

			isAlive = nextState;
			aliveNeighborsCount = 0;
		}

		stepPhase++;
		if (isAlive != previousState) {
			remoteOp.sendOutput(new AgentWave(String.valueOf(isAlive), "cell-state"));
		} else {
			remoteOp.step();
		}
	}

	@Override
	protected boolean processEvent(AgentWave wave) {
		if (getName() != null && getName().equals(wave.getFirstDestinationElement())) {
			wave.removeFirstDestinationElement();
		}

		String endpoint = wave.getFirstDestinationElement();
		if (StandardAgentShard.REMOTE.shardName().equals(endpoint)) {
			remoteOp.signalAgentEvent(wave);
			return true;
		}
		if ("TOGGLE_STATE".equals(endpoint)) {
			toggleState();
			return true;
		}
		// Ignore auxiliary/control waves (e.g., VisualizationTest/START_REPORTING_METRIC)
		// because metrics are pushed deterministically on every step via RemoteOperationShard.step().
		if (!"gol-endpoint".equals(endpoint) || wave.getContent() == null) {
			return true;
		}

		try {
			JsonObject msg = JsonParser.parseString(wave.getContent()).getAsJsonObject();
			if (msg.has("isAlive") && msg.get("isAlive").getAsBoolean()) {
				aliveNeighborsCount++;
			}
		} catch (Exception e) {
			lw("Ignored non-JSON wave on gol-endpoint: []", wave);
		}
		return true;
	}

	@Override
	public Map<String, String> getProperties(Set<String> properties) {
		Map<String, String> metrics = new HashMap<>();
		metrics.put("x", String.valueOf(col));
		metrics.put("y", String.valueOf(row));
		metrics.put("isAlive", String.valueOf(isAlive));
		metrics.put("statusVal", isAlive ? "1" : "0");
		metrics.put("state", isAlive ? "alive" : "dead");
		metrics.put("color", isAlive ? "#4CAF50" : "#E0E0E0");
		return metrics;
	}

	@Override
	public boolean postAgentEvent(AgentEvent event) {
		if (event instanceof AgentWave) {
			return processEvent((AgentWave) event);
		}
		if (event.getType() == AgentEventType.AGENT_STOP) {
			return stop();
		}
		remoteOp.signalAgentEvent(event);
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

	/**
	 * Restores the cell to its configured initial state for a fresh simulation run.
	 */
	protected synchronized void toggleState() {
		this.isAlive = !this.isAlive;
		this.nextState = this.isAlive;
		remoteOp.sendOutput(new AgentWave(String.valueOf(isAlive), "cell-state"));
	}

	@Override
	public synchronized void reset() {
		this.isAlive = this.initialState;
		this.nextState = this.initialState;
		this.aliveNeighborsCount = 0;
		this.stepPhase = 0;
		remoteOp.sendOutput(new AgentWave(String.valueOf(isAlive), "cell-state"));
	}
}