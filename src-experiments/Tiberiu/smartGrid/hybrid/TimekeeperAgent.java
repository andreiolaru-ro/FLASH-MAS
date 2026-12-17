package Tiberiu.smartGrid.hybrid;

import java.util.ArrayList;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;

import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.agent.AgentEvent;
import net.xqhs.flash.core.agent.AgentEvent.AgentEventType;
import net.xqhs.flash.core.agent.AgentWave;
import net.xqhs.flash.core.agent.BaseAgent;
import net.xqhs.flash.core.shard.AgentShardCore;
import net.xqhs.flash.core.shard.AgentShardDesignation.StandardAgentShard;
import net.xqhs.flash.core.support.MessagingShard;
import net.xqhs.flash.core.support.PylonProxy;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.hybrid.HybridMessagingShard;

/**
 * Autonomous FLASH-MAS simulation clock agent for XML-deployed microgrid runs.
 * Broadcasts discrete half-hourly {@code TICK} waves to all registered grid agents
 * and stops cleanly after {@code maxTicks}.
 */
public class TimekeeperAgent extends BaseAgent {

    private MessagingShard		msgShard;
    private PylonProxy			pylonContext;
    private final List<String>	participants	= new ArrayList<>();
    private long				maxTicks		= 48;
    private long				tickIntervalMs	= 25;
    private long				currentTick		= 0;
    private Timer				clockTimer;

    public TimekeeperAgent() {
        super();
    }

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration))
            return false;
        if (configuration.containsKey("maxTicks")) {
            this.maxTicks = Long.parseLong(configuration.getSingleValue("maxTicks"));
        }
        if (configuration.containsKey("tickIntervalMs")) {
            this.tickIntervalMs = Long.parseLong(configuration.getSingleValue("tickIntervalMs"));
        }
        if (configuration.containsKey("participants")) {
            participants.clear();
            for (String item : configuration.getSingleValue("participants").split(",")) {
                String trimmed = item.trim();
                if (!trimmed.isEmpty()) {
                    participants.add(trimmed);
                }
            }
        }
        return true;
    }

    @Override
    public boolean addGeneralContext(EntityProxy<? extends Entity<?>> context) {
        if (context instanceof PylonProxy) {
            this.pylonContext = (PylonProxy) context;
        }
        return super.addGeneralContext(context);
    }

    @Override
    public boolean start() {
        if (!super.start())
            return false;

        PylonProxy activeProxy = this.pylonContext != null ? this.pylonContext : (PylonProxy) getContext();
        if (activeProxy != null) {
            msgShard = (MessagingShard) AgentShardCore.instantiateRecommendedShard(
                    StandardAgentShard.MESSAGING,
                    activeProxy,
                    null,
                    new BaseAgentProxy() {
                        @Override
                        public boolean postAgentEvent(AgentEvent event) {
                            return true;
                        }
                    });
            if (msgShard != null) {
                msgShard.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_START));
            }
        }

        clockTimer = new Timer("SmartGridTimekeeper", true);
        clockTimer.scheduleAtFixedRate(new TimerTask() {
            @Override
            public void run() {
                if (currentTick >= maxTicks) {
                    clockTimer.cancel();
                    li("Completed " + maxTicks + " half-hourly microgrid ticks.");
                    stop();
                    return;
                }
                String wavePayload = HybridMessagingShard.TICK_WAVE_CONTENT + ":" + currentTick;
                for (String target : participants) {
                    if (msgShard != null) {
                        msgShard.sendMessage(new AgentWave(wavePayload, target));
                    }
                }
                currentTick++;
            }
        }, 150, tickIntervalMs);

        return true;
    }

    @Override
    public boolean stop() {
        if (clockTimer != null) {
            clockTimer.cancel();
        }
        if (msgShard != null) {
            msgShard.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_STOP));
        }
        return super.stop();
    }
}