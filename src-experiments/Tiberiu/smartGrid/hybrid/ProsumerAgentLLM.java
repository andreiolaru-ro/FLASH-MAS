package Tiberiu.smartGrid.hybrid;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import Tiberiu.smartGrid.hybrid.LlmBiddingAdvisor.BiddingDecision;
import Tiberiu.smartGrid.hybrid.LlmBiddingAdvisor.PromptPolicy;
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
 * LLM-powered strategic P2P energy prosumer agent combining physical behind-the-meter
 * Bellman DP battery scheduling with {@link LlmBiddingAdvisor} strategic double-auction
 * bidding (grounded in arXiv:2609.05462).
 * <p>
 * Emits structured JSON orders ({@code {"action":..., "kwh":..., "price":..., "reason":...}})
 * so {@link net.xqhs.flash.hybrid.BehavioralEquivalenceStrategy} can evaluate numeric/action
 * equivalence while ignoring stochastic LLM natural-language rationale drift.
 */
public class ProsumerAgentLLM extends BaseAgent {

    private static final Map<String, AusgridDatasetLoader>	SHARED_DATASETS			= new ConcurrentHashMap<>();
    private static final double								ROUND_TRIP_EFF			= 0.92;
    private static final double								ONE_WAY_EFF				= Math.sqrt(ROUND_TRIP_EFF);
    private static final double								CYCLE_DEGRADATION_COST	= 0.015;

    private MessagingShard									msgShard;
    private PylonProxy										pylonContext;

    private int												customerId				= 1;
    private String											aggregatorName			= "Aggregator_Zone_A";
    private AusgridDatasetLoader							dataset;
    private LlmBiddingAdvisor								advisor;
    private PromptPolicy									promptPolicy			= PromptPolicy.NASH_EQUILIBRIUM_GUARDRAIL;
    private boolean											evDemandSurge			= false;

    private double											batterySocKwh			= 2.5;
    private double											lastClearingPrice		= 0.25;
    private long											slotOffset				= 0L;

    /** Zero-argument constructor required by FLASH-MAS XML SimpleLoader. */
    public ProsumerAgentLLM() {
        super();
    }

    public ProsumerAgentLLM(String name, int customerId, String aggregatorName,
                            AusgridDatasetLoader dataset, LlmBiddingAdvisor advisor,
                            PromptPolicy promptPolicy, boolean evDemandSurge) {
        MultiTreeMap config = new MultiTreeMap();
        config.addOneValue(DeploymentConfiguration.NAME_ATTRIBUTE_NAME, name);
        configure(config);

        this.customerId = customerId;
        this.aggregatorName = aggregatorName;
        this.dataset = dataset;
        this.advisor = advisor != null ? advisor : new LlmBiddingAdvisor();
        this.promptPolicy = promptPolicy != null ? promptPolicy : PromptPolicy.NASH_EQUILIBRIUM_GUARDRAIL;
        this.evDemandSurge = evDemandSurge;
    }

    public ProsumerAgentLLM(String name, int customerId, String aggregatorName,
                            AusgridDatasetLoader dataset, LlmBiddingAdvisor advisor,
                            PromptPolicy promptPolicy, boolean evDemandSurge, long slotOffset) {
        this(name, customerId, aggregatorName, dataset, advisor, promptPolicy, evDemandSurge);
        this.slotOffset = slotOffset;
    }

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration))
            return false;

        if (configuration.containsKey("customerId")) {
            this.customerId = Integer.parseInt(configuration.getSingleValue("customerId"));
        }
        if (configuration.containsKey("aggregator")) {
            this.aggregatorName = configuration.getSingleValue("aggregator");
        }
        if (configuration.containsKey("promptPolicy")) {
            this.promptPolicy = PromptPolicy.valueOf(
                    configuration.getSingleValue("promptPolicy").trim().toUpperCase(Locale.ROOT));
        }
        if (this.advisor == null) {
            this.advisor = new LlmBiddingAdvisor();
        }
        if (this.dataset == null) {
            String csvPath = configuration.containsKey("csvPath")
                    ? configuration.getSingleValue("csvPath")
                    : "Solar home 2012-2013.csv";
            String startDate = configuration.containsKey("startDate")
                    ? configuration.getSingleValue("startDate")
                    : "1/07/2012";
            int numDays = configuration.containsKey("numDays")
                    ? Integer.parseInt(configuration.getSingleValue("numDays"))
                    : 1;
            this.dataset = getOrLoadSharedDataset(csvPath, startDate, numDays);
        }
        return true;
    }

    private static AusgridDatasetLoader getOrLoadSharedDataset(String csvPath, String startDate, int numDays) {
        String key = csvPath + "|" + startDate + "|" + numDays;
        return SHARED_DATASETS.computeIfAbsent(key, k -> {
            AusgridDatasetLoader loader = new AusgridDatasetLoader();
            File f = new File(csvPath);
            if (!f.exists()) {
                f = new File("data/" + csvPath);
            }
            try {
                if (f.exists()) {
                    loader.loadFromCsv(f.getPath(), startDate, numDays);
                } else {
                    loader.generateSyntheticAusgridProfiles(300, numDays * 48, 42L);
                }
            } catch (IOException e) {
                loader.generateSyntheticAusgridProfiles(300, numDays * 48, 42L);
            }
            return loader;
        });
    }

    public void setPromptPolicy(PromptPolicy promptPolicy) {
        this.promptPolicy = promptPolicy;
    }

    public PromptPolicy getPromptPolicy() {
        return promptPolicy;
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
        long effectiveTick = tick + slotOffset;
        double nominalNetEnergy = dataset.getNetEnergy(customerId, effectiveTick);
        long slot = effectiveTick % 48;

        double effectiveBatteryMax = Math.max(5.0, dataset.getGeneratorCapacity(customerId) * 3.0);
        double minSoc = effectiveBatteryMax * 0.10;
        double maxHalfHourRateKwh = effectiveBatteryMax * 0.25;

        // Behind-the-meter Bellman DP battery schedule
        double batteryGridDelta = solveRollingHorizonBellmanDp(
                tick, nominalNetEnergy, effectiveBatteryMax, minSoc, maxHalfHourRateKwh, 24, 15);

        boolean activeSurge = false;
        if (evDemandSurge && (slot >= 34 && slot <= 40)) {
            batteryGridDelta = -3.5;
            activeSurge = true;
        }

        if (batteryGridDelta < 0) {
            batterySocKwh = Math.min(effectiveBatteryMax, batterySocKwh + (-batteryGridDelta) * ONE_WAY_EFF);
        } else if (batteryGridDelta > 0) {
            batterySocKwh = Math.max(minSoc, batterySocKwh - (batteryGridDelta / ONE_WAY_EFF));
        }

        // Query strategic LLM bidding advisor
        BiddingDecision decision = advisor.decideOrder(
                getName(), customerId, tick, nominalNetEnergy, batteryGridDelta,
                batterySocKwh, effectiveBatteryMax, lastClearingPrice, promptPolicy, activeSurge);

        if ("HOLD".equalsIgnoreCase(decision.orderType) || decision.quantityKwh < 0.05) {
            return;
        }

        String jsonPayload = String.format(Locale.US,
                "{\"action\":\"%s\",\"kwh\":%.3f,\"price\":%.3f,\"reason\":\"%s\"}",
                decision.orderType, decision.quantityKwh, decision.limitPrice,
                decision.rationale.replace("\"", "'"));

        AgentWave wave = new AgentWave(jsonPayload, aggregatorName);
        if (msgShard != null) {
            msgShard.sendMessage(wave);
        }
    }

    private double solveRollingHorizonBellmanDp(long currentTick, double currentNetEnergy,
                                                double maxSoc, double minSoc, double maxRate,
                                                int horizon, int numStates) {
        double stepKwh = (maxSoc - minSoc) / (numStates - 1);
        double[] nextValue = new double[numStates];
        double[] currValue = new double[numStates];

        for (int s = 0; s < numStates; s++) {
            double soc = minSoc + s * stepKwh;
            nextValue[s] = -0.18 * soc;
        }

        for (int h = horizon - 1; h >= 1; h--) {
            long futureTick = currentTick + h;
            long futureSlot = futureTick % 48;
            double forecastedNet = dataset.getNetEnergy(customerId, futureTick);

            double expectedBuyPrice = (futureSlot >= 34 && futureSlot <= 43)
                    ? Math.max(lastClearingPrice, 0.34)
                    : (futureSlot >= 2 && futureSlot <= 10 ? 0.17 : lastClearingPrice);
            double expectedSellPrice = 0.14;

            for (int s = 0; s < numStates; s++) {
                double soc = minSoc + s * stepKwh;
                double bestCost = Double.MAX_VALUE;

                for (int a = -2; a <= 2; a++) {
                    double gridDelta = a * (maxRate * 0.5);
                    double nextSoc = soc + (gridDelta < 0
                            ? (-gridDelta) * ONE_WAY_EFF
                            : -(gridDelta / ONE_WAY_EFF));

                    if (nextSoc < minSoc - 1e-6 || nextSoc > maxSoc + 1e-6)
                        continue;

                    double netExchange = forecastedNet + gridDelta;
                    double energyCost = netExchange < 0
                            ? (-netExchange) * expectedBuyPrice
                            : (-netExchange) * expectedSellPrice;
                    double wearCost = Math.abs(gridDelta) * CYCLE_DEGRADATION_COST;

                    double totalCost = energyCost + wearCost + interpolateValue(nextValue, nextSoc, minSoc, stepKwh);
                    if (totalCost < bestCost) {
                        bestCost = totalCost;
                    }
                }
                currValue[s] = bestCost;
            }
            double[] tmp = nextValue;
            nextValue = currValue;
            currValue = tmp;
        }

        long currentSlot = currentTick % 48;
        double buyPriceNow = (currentSlot >= 34 && currentSlot <= 43)
                ? Math.max(lastClearingPrice, 0.34)
                : (currentSlot >= 2 && currentSlot <= 10 ? 0.17 : lastClearingPrice);
        double sellPriceNow = 0.14;

        double bestCostNow = Double.MAX_VALUE;
        double optimalFirstGridDelta = 0.0;

        for (int a = -2; a <= 2; a++) {
            double gridDelta = a * (maxRate * 0.5);
            double nextSoc = batterySocKwh + (gridDelta < 0
                    ? (-gridDelta) * ONE_WAY_EFF
                    : -(gridDelta / ONE_WAY_EFF));

            if (nextSoc < minSoc - 1e-6 || nextSoc > maxSoc + 1e-6)
                continue;

            double netExchange = currentNetEnergy + gridDelta;
            double energyCost = netExchange < 0
                    ? (-netExchange) * buyPriceNow
                    : (-netExchange) * sellPriceNow;
            double wearCost = Math.abs(gridDelta) * CYCLE_DEGRADATION_COST;

            double totalCost = energyCost + wearCost + interpolateValue(nextValue, nextSoc, minSoc, stepKwh);
            if (totalCost < bestCostNow) {
                bestCostNow = totalCost;
                optimalFirstGridDelta = gridDelta;
            }
        }

        return optimalFirstGridDelta;
    }

    private static double interpolateValue(double[] table, double soc, double minSoc, double stepKwh) {
        double pos = (soc - minSoc) / stepKwh;
        if (pos <= 0.0)
            return table[0];
        int last = table.length - 1;
        if (pos >= last)
            return table[last];
        int idx = (int) pos;
        double frac = pos - idx;
        return table[idx] * (1.0 - frac) + table[idx + 1] * frac;
    }
}