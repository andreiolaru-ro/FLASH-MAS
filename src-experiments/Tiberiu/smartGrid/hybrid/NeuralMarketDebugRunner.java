package Tiberiu.smartGrid.hybrid;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import Tiberiu.smartGrid.hybrid.NeuralBiddingAdvisor.NeuralPolicyMode;
import net.xqhs.flash.core.recorder.RecorderService;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.hybrid.BubbleContext;
import net.xqhs.flash.hybrid.HybridPylon;
import net.xqhs.flash.hybrid.HybridSimulationExecutor;
import net.xqhs.flash.hybrid.TickTraceStore;

/**
 * Track 2 Benchmark: Counterfactual Policy-Weight Debugging on 300 Real Ausgrid
 * Households driven by a Domain-Trained Neural Policy ({@code ausgrid_neural_policy.json}).
 * Evaluates on a held-out test date ("15/05/2013") from the 12/03/2013 -> 30/06/2013 split.
 */
public class NeuralMarketDebugRunner {

    private static String getZoneName(int index) {
        return index < 26 ? "Zone_" + (char) ('A' + index) : "Zone_" + index;
    }

    public static void main(String[] args) throws Exception {
        int numZones = 12;             // 12 zones x 25 neural prosumers = all 300 Ausgrid households + 12 aggregators
        int prosumersPerZone = 25;
        int totalAgents = numZones * (prosumersPerZone + 1); // 312 agents
        long maxTicks = 48;            // Full 24h cycle (30-min resolution)
        String heldOutTestDate = "15/05/2013"; // Inside chronological test split (12/03/2013 -> 30/06/2013)

        NeuralBiddingAdvisor gtAdvisor = new NeuralBiddingAdvisor("ausgrid_neural_policy.json");
        NeuralBiddingAdvisor hybAdvisor = new NeuralBiddingAdvisor("ausgrid_neural_policy.json");

        AusgridDatasetLoader dataset = new AusgridDatasetLoader();
        File csv = new File("Solar home 2012-2013.csv");
        if (!csv.exists())
            csv = new File("data/Solar home 2012-2013.csv");
        if (csv.exists()) {
            dataset.loadFromCsv(csv.getPath(), heldOutTestDate, 1);
            System.out.printf("[DATA] Loaded %d real Ausgrid households for held-out test date %s from %s%n",
                    dataset.getCustomerCount(), heldOutTestDate, csv.getPath());
        } else {
            dataset.generateSyntheticAusgridProfiles(300, (int) maxTicks, 42L);
        }

        // Scenario A (Unregulated Trace): 6 prosumers in Zone A run STRATEGIC_ARBITRAGE weights
        Map<String, NeuralPolicyMode> arbitragePolicies = new LinkedHashMap<>();
        for (int i = 0; i < 6; i++) {
            arbitragePolicies.put("Prosumer_Zone_A_" + i, NeuralPolicyMode.STRATEGIC_ARBITRAGE);
        }

        // Scenario B (Counterfactual Policy Patch): Switch Zone A prosumers to NASH_BALANCED weights
        Map<String, NeuralPolicyMode> patchedPolicies = Collections.emptyMap();

        // 0. JVM Warm-up
        System.setProperty("flash.recorder.enabled", "false");
        RecorderService.reinitialize();
        runPass(dataset, numZones, prosumersPerZone, maxTicks, null, false,
                patchedPolicies, Collections.emptySet(), gtAdvisor, null, null, null);

        // 1. Record Unregulated Baseline Trace
        System.setProperty("flash.recorder.enabled", "true");
        System.setProperty("flash.recorder.file_mode", "true");
        RecorderService.reinitialize();
        Map<String, List<Double>> buggyPrices = new HashMap<>();
        runPass(dataset, numZones, prosumersPerZone, maxTicks, null, false,
                arbitragePolicies, Collections.emptySet(), gtAdvisor, buggyPrices, null, null);
        RecorderService.shutdown();

        File latestLog = null;
        for (File f : new File(".").listFiles((d, n) -> n.startsWith("simulation_log_") && n.endsWith(".json"))) {
            if (latestLog == null || f.lastModified() > latestLog.lastModified()) {
                latestLog = f;
            }
        }

        // Warm up hybrid path
        System.setProperty("flash.recorder.enabled", "false");
        RecorderService.reinitialize();
        runPass(dataset, numZones, prosumersPerZone, maxTicks, latestLog.getPath(), true,
                patchedPolicies, arbitragePolicies.keySet(), hybAdvisor, null, buggyPrices, null);

        // Reset forward-pass counters before timed runs
        NeuralBiddingAdvisor timedGtAdvisor = new NeuralBiddingAdvisor("ausgrid_neural_policy.json");
        NeuralBiddingAdvisor timedHybAdvisor = new NeuralBiddingAdvisor("ausgrid_neural_policy.json");

        // 2. 100% LIVE Counterfactual Rollout
        Map<String, List<Double>> gtPrices = new HashMap<>();
        long tGt0 = System.nanoTime();
        long gtSteps = runPass(dataset, numZones, prosumersPerZone, maxTicks, null, false,
                patchedPolicies, Collections.emptySet(), timedGtAdvisor, gtPrices, null, null);
        double gtMs = (System.nanoTime() - tGt0) / 1_000_000.0;

        // 3. Hybrid Dynamic Execution Bubble Replay
        Map<String, List<Double>> hybPrices = new HashMap<>();
        List<Integer> bubbleTimeline = new ArrayList<>();
        long tHyb0 = System.nanoTime();
        long hybSteps = runPass(dataset, numZones, prosumersPerZone, maxTicks, latestLog.getPath(), true,
                patchedPolicies, arbitragePolicies.keySet(), timedHybAdvisor, hybPrices, buggyPrices, bubbleTimeline);
        double hybMs = (System.nanoTime() - tHyb0) / 1_000_000.0;

        double sqErr = 0.0;
        int samples = 0;
        for (String zone : gtPrices.keySet()) {
            List<Double> g = gtPrices.get(zone);
            List<Double> h = hybPrices.get(zone);
            for (int t = 0; t < maxTicks; t++) {
                double d = g.get(t) - h.get(t);
                sqErr += d * d;
                samples++;
            }
        }
        double rmse = Math.sqrt(sqErr / samples);

        long gtPasses = timedGtAdvisor.getTotalForwardPasses();
        long hybPasses = timedHybAdvisor.getTotalForwardPasses();

        List<Double> buggyA = buggyPrices.get("Zone_A");
        List<Double> gtA = gtPrices.get("Zone_A");
        List<Double> hybA = hybPrices.get("Zone_A");

        System.out.println("\n============= TRACK 2: TRAINED AUSGRID NEURAL POLICY DEBUGGING =============");
        System.out.printf(Locale.US, "Held-Out Test Date : %s (unseen during training)%n", heldOutTestDate);
        System.out.printf(Locale.US, "Swarm Topology     : %d Agents (%d Zones x %d Neural Prosumers + %d Aggregators)%n",
                totalAgents, numZones, prosumersPerZone, numZones);
        System.out.printf(Locale.US, "Intervention       : Patch 6 Zone_A STRATEGIC_ARBITRAGE -> NASH_BALANCED%n");
        System.out.printf(Locale.US, "100%% LIVE Rollout  : %7.2f ms | %5d steps | %6d neural forward passes%n",
                gtMs, gtSteps, gtPasses);
        System.out.printf(Locale.US, "Hybrid Bubble Replay: %7.2f ms | %5d steps | %6d neural forward passes%n",
                hybMs, hybSteps, hybPasses);
        System.out.printf(Locale.US, "Efficiency Gains   : %.2fx Speedup | %.1f%% Agent Steps Saved | %.1f%% NN Passes Saved%n",
                gtMs / Math.max(0.1, hybMs),
                100.0 * (1.0 - (double) hybSteps / gtSteps),
                100.0 * (1.0 - (double) hybPasses / Math.max(1, gtPasses)));
        System.out.printf(Locale.US, "Counterfactual RMSE: %.6f $/kWh across all %d zones%n", rmse, numZones);
        System.out.println("----------------------------------------------------------------------------");
        System.out.println("Time  | Live Bubble | Zone A Arb -> Patched (GT / Hyb)   | Bubble Activation");
        for (int t = 0; t < maxTicks; t += 2) {
            int live = bubbleTimeline.get(t);
            int bars = Math.max(1, (int) Math.round((live / (double) totalAgents) * 35));
            String bar = String.join("", Collections.nCopies(bars, "#"));
            System.out.printf(Locale.US, "%02d:%02d | %3d / %3d   | $%.3f -> $%.3f / $%.3f         | %s%n",
                    t / 2, (t % 2) * 30, live, totalAgents,
                    buggyA.get(t), gtA.get(t), hybA.get(t), bar);
        }
        System.out.println("============================================================================");
    }

    private static long runPass(AusgridDatasetLoader dataset, int numZones, int prosumersPerZone,
                                long maxTicks, String tracePath, boolean hybridMode,
                                Map<String, NeuralPolicyMode> customPolicies,
                                java.util.Set<String> intervenedAgents,
                                NeuralBiddingAdvisor advisor,
                                Map<String, List<Double>> zonePricesOut,
                                Map<String, List<Double>> baselineFallback,
                                List<Integer> bubbleTimelineOut) throws Exception {
        BubbleContext bubbleContext = new BubbleContext("NeuralDebugBubble");
        HybridPylon pylon = new HybridPylon();
        pylon.configure(new MultiTreeMap());
        pylon.addGeneralContext(bubbleContext.asContext());
        pylon.start();

        TickTraceStore traceStore = new TickTraceStore();
        if (hybridMode && tracePath != null) {
            traceStore.loadFromJson(tracePath);
        }

        HybridSimulationExecutor executor = new HybridSimulationExecutor(pylon, traceStore, hybridMode);
        executor.setBubbleContext(bubbleContext);

        List<String> zones = new ArrayList<>(numZones);
        for (int z = 0; z < numZones; z++) {
            zones.add(getZoneName(z));
        }

        Map<String, AggregatorAgent> aggs = new HashMap<>();
        int cid = 1;

        for (int z = 0; z < numZones; z++) {
            String zoneName = zones.get(z);
            String aggName = "Aggregator_" + zoneName;
            List<String> locals = new ArrayList<>();
            for (int p = 0; p < prosumersPerZone; p++) {
                String pName = "Prosumer_" + zoneName + "_" + p;
                locals.add(pName);
                NeuralPolicyMode mode = customPolicies.getOrDefault(pName, NeuralPolicyMode.NASH_BALANCED);
                ProsumerAgentNeural agent = new ProsumerAgentNeural(
                        pName, cid++, aggName, dataset, advisor, mode);
                agent.addGeneralContext(pylon.getPylonProxy());
                executor.registerAgent(agent);
            }
            List<String> neighbors = new ArrayList<>();
            if (z > 0)
                neighbors.add("Aggregator_" + zones.get(z - 1));
            if (z < numZones - 1)
                neighbors.add("Aggregator_" + zones.get(z + 1));
            AggregatorAgent agg = new AggregatorAgent(aggName, locals, neighbors);
            agg.addGeneralContext(pylon.getPylonProxy());
            executor.registerAgent(agg);
            aggs.put(zoneName, agg);
        }

        executor.runSimulation(maxTicks, new HashSet<>(intervenedAgents));
        pylon.stop();

        if (bubbleTimelineOut != null) {
            bubbleTimelineOut.addAll(executor.getLiveCountHistory());
        }
        if (zonePricesOut != null) {
            for (String zoneName : zones) {
                Map<Long, Double> liveMap = aggs.get(zoneName).getLivePricesByTick();
                List<Double> fallbackSeries = baselineFallback != null ? baselineFallback.get(zoneName) : null;
                List<Double> series = new ArrayList<>((int) maxTicks);
                for (long t = 0; t < maxTicks; t++) {
                    double fallback = (fallbackSeries != null && t < fallbackSeries.size())
                            ? fallbackSeries.get((int) t)
                            : 0.25;
                    series.add(liveMap.getOrDefault(t, fallback));
                }
                zonePricesOut.put(zoneName, series);
            }
        }
        return executor.getTotalStepsExecuted();
    }
}
