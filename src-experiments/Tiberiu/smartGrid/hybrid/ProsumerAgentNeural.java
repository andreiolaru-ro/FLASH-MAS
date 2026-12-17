package Tiberiu.smartGrid.hybrid;

import java.util.Locale;

import Tiberiu.smartGrid.hybrid.NeuralBiddingAdvisor.NeuralDecision;
import Tiberiu.smartGrid.hybrid.NeuralBiddingAdvisor.NeuralPolicyMode;
import net.xqhs.flash.core.DeploymentConfiguration;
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
 * Domain-trained neural prosumer agent using {@link NeuralBiddingAdvisor} trained
 * on the Ausgrid Solar Home Electricity dataset.
 */
public class ProsumerAgentNeural extends BaseAgent {

    private static final double			ROUND_TRIP_EFF		= 0.92;
    private static final double			ONE_WAY_EFF			= Math.sqrt(ROUND_TRIP_EFF);

    private MessagingShard				msgShard;
    private PylonProxy					pylonContext;

    private final int					customerId;
    private final String				aggregatorName;
    private final AusgridDatasetLoader	dataset;
    private final NeuralBiddingAdvisor	advisor;
    private NeuralPolicyMode			policyMode;

    private double						batterySocKwh;
    private double						lastClearingPrice	= 0.25;

    public ProsumerAgentNeural(String name, int customerId, String aggregatorName,
                               AusgridDatasetLoader dataset, NeuralBiddingAdvisor advisor,
                               NeuralPolicyMode policyMode) {
        MultiTreeMap config = new MultiTreeMap();
        config.addOneValue(DeploymentConfiguration.NAME_ATTRIBUTE_NAME, name);
        configure(config);

        this.customerId = customerId;
        this.aggregatorName = aggregatorName;
        this.dataset = dataset;
        this.advisor = advisor;
        this.policyMode = policyMode != null ? policyMode : NeuralPolicyMode.NASH_BALANCED;

        double maxSoc = Math.max(5.0, dataset.getGeneratorCapacity(customerId) * 3.0);
        this.batterySocKwh = 0.50 * maxSoc;
    }

    public void setPolicyMode(NeuralPolicyMode policyMode) {
        this.policyMode = policyMode;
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
                            return processEvent(event);
                        }
                    });
            if (msgShard != null) {
                msgShard.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_START));
            }
        }
        return true;
    }

    @Override
    public boolean stop() {
        if (msgShard != null) {
            msgShard.signalAgentEvent(new AgentEvent(AgentEventType.AGENT_STOP));
        }
        return super.stop();
    }

    protected boolean processEvent(AgentEvent e) {
        if (!AgentEventType.AGENT_WAVE.equals(e.getType()))
            return false;

        String content = ((AgentWave) e).getContent();
        if (content == null)
            return false;

        if (content.startsWith(HybridMessagingShard.TICK_WAVE_CONTENT)) {
            long tick = Long.parseLong(content.split(":")[1]);
            executeStepLogic(tick);
            return true;
        }

        if (content.startsWith("CLEAR|")) {
            String[] parts = content.split("\\|");
            if (parts.length >= 2) {
                lastClearingPrice = Double.parseDouble(parts[1]);
            }
        }
        return true;
    }

    private void executeStepLogic(long tick) {
        double netNow = dataset.getNetEnergy(customerId, tick);
        double net1h = 0.5 * (dataset.getNetEnergy(customerId, tick + 1) + dataset.getNetEnergy(customerId, tick + 2));
        double net3h = 0.0;
        for (int h = 1; h <= 6; h++) {
            net3h += dataset.getNetEnergy(customerId, tick + h);
        }
        net3h /= 6.0;

        double maxSoc = Math.max(5.0, dataset.getGeneratorCapacity(customerId) * 3.0);
        double minSoc = 0.10 * maxSoc;
        double maxRate = 0.25 * maxSoc;
        double socRatio = (batterySocKwh - minSoc) / Math.max(1e-6, (maxSoc - minSoc));

        NeuralDecision decision = advisor.predict(
                tick % 48, netNow, net1h, net3h, socRatio, maxSoc, lastClearingPrice, policyMode);

        // Enforce physical battery power and SoC bounds
        double batDelta = Math.max(-maxRate, Math.min(maxRate, decision.batteryDeltaKwh));
        if (batDelta < 0) {
            double maxChargeGrid = (maxSoc - batterySocKwh) / ONE_WAY_EFF;
            batDelta = -Math.min(-batDelta, maxChargeGrid);
            batterySocKwh = Math.min(maxSoc, batterySocKwh + (-batDelta) * ONE_WAY_EFF);
        } else if (batDelta > 0) {
            double maxDischargeGrid = (batterySocKwh - minSoc) * ONE_WAY_EFF;
            batDelta = Math.min(batDelta, maxDischargeGrid);
            batterySocKwh = Math.max(minSoc, batterySocKwh - (batDelta / ONE_WAY_EFF));
        }

        if ("HOLD".equals(decision.orderType) || decision.quantityKwh < 0.05) {
            return;
        }

        String jsonPayload = String.format(Locale.US,
                "{\"action\":\"%s\",\"kwh\":%.3f,\"price\":%.3f}",
                decision.orderType, decision.quantityKwh, decision.limitPrice);

        if (msgShard != null) {
            msgShard.sendMessage(new AgentWave(jsonPayload, aggregatorName));
        }
    }
}
