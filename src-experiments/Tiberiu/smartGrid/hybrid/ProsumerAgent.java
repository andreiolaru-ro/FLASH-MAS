package Tiberiu.smartGrid.hybrid;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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
 * Autonomous FLASH-MAS household prosumer agent with rooftop PV generation,
 * battery energy storage system (BESS), and rolling-horizon Bellman Dynamic Programming
 * economic dispatch.
 * <p>
 * Can be instantiated either declaratively via FLASH-MAS {@code deployment.xml}
 * ({@link #configure(MultiTreeMap)}) or programmatically by {@link HybridBenchmarkRunner}.
 */
public class ProsumerAgent extends BaseAgent {

    public enum PerturbationType {
        NONE,
        EV_SURGE,
        SOLAR_DROPOFF,
        SEVERE_FEEDER_SURGE
    }

    private static final Map<String, AusgridDatasetLoader>	SHARED_DATASETS			= new ConcurrentHashMap<>();
    private static final double								ROUND_TRIP_EFF			= 0.92;
    private static final double								ONE_WAY_EFF				= Math.sqrt(ROUND_TRIP_EFF);
    private static final double								CYCLE_DEGRADATION_COST	= 0.015;

    private MessagingShard									msgShard;
    private PylonProxy										pylonContext;

    private int												customerId				= 1;
    private String											aggregatorName			= "Aggregator_Zone_A";
    private AusgridDatasetLoader							dataset;
    private PerturbationType								perturbationType		= PerturbationType.NONE;
    private int												solverIterations		= 0;

    private double											batterySocKwh			= 2.5;
    private double											lastClearingPrice		= 0.25;
    private volatile double									solverSink				= 0.0;

    /** Zero-argument constructor required by FLASH-MAS XML SimpleLoader. */
    public ProsumerAgent() {
        super();
    }

    public ProsumerAgent(String name, int customerId, String aggregatorName,
                         AusgridDatasetLoader dataset, boolean perturbed) {
        this(name, customerId, aggregatorName, dataset,
                perturbed ? PerturbationType.EV_SURGE : PerturbationType.NONE, 0);
    }

    public ProsumerAgent(String name, int customerId, String aggregatorName,
                         AusgridDatasetLoader dataset, PerturbationType perturbationType,
                         int solverIterations) {
        MultiTreeMap config = new MultiTreeMap();
        config.addOneValue(DeploymentConfiguration.NAME_ATTRIBUTE_NAME, name);
        configure(config);

        this.customerId = customerId;
        this.aggregatorName = aggregatorName;
        this.dataset = dataset;
        this.perturbationType = perturbationType != null ? perturbationType : PerturbationType.NONE;
        this.solverIterations = Math.max(0, solverIterations);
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
        if (configuration.containsKey("perturbation")) {
            this.perturbationType = PerturbationType.valueOf(
                    configuration.getSingleValue("perturbation").trim().toUpperCase(Locale.ROOT));
        }
        if (configuration.containsKey("solverIterations")) {
            this.solverIterations = Integer.parseInt(configuration.getSingleValue("solverIterations"));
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
        double nominalNetEnergy = dataset.getNetEnergy(customerId, tick);
        double netEnergy = nominalNetEnergy;
        long slot = tick % 48;

        double effectiveBatteryMax = Math.max(5.0, dataset.getGeneratorCapacity(customerId) * 3.0);
        double minSoc = effectiveBatteryMax * 0.10;
        double maxHalfHourRateKwh = effectiveBatteryMax * 0.25;

        // Solve 24-hour (48-slot) rolling-horizon Bellman DP over causal nominal forecast
        int horizon = solverIterations > 0 ? 48 : 16;
        int socLevels = solverIterations >= 2500 ? 31 : 15;
        double batteryGridDelta = solveRollingHorizonBellmanDp(
                tick, nominalNetEnergy, effectiveBatteryMax, minSoc, maxHalfHourRateKwh, horizon, socLevels);

        // Apply unscheduled real-time disturbances when they actually occur at the current tick
        boolean activeDemandSurge = false;
        if (perturbationType == PerturbationType.SOLAR_DROPOFF && (slot >= 20 && slot <= 28)) {
            double meteredSolar = dataset.getSolarGeneration(customerId, tick);
            double cloudLoss = Math.max(1.2, meteredSolar * 0.85);
            netEnergy -= cloudLoss;
        } else if (perturbationType == PerturbationType.EV_SURGE && (slot >= 34 && slot <= 40)) {
            batteryGridDelta = -3.5;
            activeDemandSurge = true;
        } else if (perturbationType == PerturbationType.SEVERE_FEEDER_SURGE && (slot >= 32 && slot <= 42)) {
            batteryGridDelta = -4.5;
            activeDemandSurge = true;
        }

        if (batteryGridDelta < 0) {
            batterySocKwh = Math.min(effectiveBatteryMax, batterySocKwh + (-batteryGridDelta) * ONE_WAY_EFF);
        } else if (batteryGridDelta > 0) {
            batterySocKwh = Math.max(minSoc, batterySocKwh - (batteryGridDelta / ONE_WAY_EFF));
        }

        double marketTradeKwh = netEnergy + batteryGridDelta;
        if (Math.abs(marketTradeKwh) < 0.05)
            return;

        String orderType = marketTradeKwh > 0 ? "ASK" : "BID";
        double quantity = Math.abs(marketTradeKwh);
        double socRatio = batterySocKwh / effectiveBatteryMax;

        double price;
        if ("BID".equals(orderType)) {
            double urgencyPremium = activeDemandSurge ? 1.45 : (1.02 + 0.08 * (1.0 - socRatio));
            price = lastClearingPrice * urgencyPremium;
        } else {
            price = lastClearingPrice * (0.90 + 0.08 * (1.0 - socRatio));
        }

        String payload = String.format(Locale.US, "%s|%.3f|%.3f", orderType, quantity, price);
        AgentWave wave = new AgentWave(payload, aggregatorName);
        if (msgShard != null) {
            msgShard.sendMessage(wave);
        }
    }

    /**
     * Solves a finite-horizon dynamic programming (Bellman backward induction) problem
     * over the next {@code horizon} half-hour intervals to minimize expected electricity
     * cost minus export revenue plus battery cycle degradation.
     */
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

        // Evaluate h = 0 directly at the exact continuous batterySocKwh (no grid snapping)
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

        solverSink = bestCostNow;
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