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

import Tiberiu.smartGrid.hybrid.ProsumerAgent.PerturbationType;
import net.xqhs.flash.core.recorder.RecorderService;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.hybrid.BubbleContext;
import net.xqhs.flash.hybrid.HybridPylon;
import net.xqhs.flash.hybrid.HybridSimulationExecutor;
import net.xqhs.flash.hybrid.TickTraceStore;

/**
 * Live demonstration entry point showcasing FLASH-MAS Dynamic Execution Bubbles
 * on all 300 real Ausgrid Solar Home Electricity households with Rolling-Horizon
 * Bellman DP prosumer agents and merit-order double-auction aggregators.
 */
public class LiveDemoRunner {

    private static String getZoneName(int index) {
        if (index < 26) {
            return "Zone_" + (char) ('A' + index);
        }
        return "Zone_" + index;
    }

    public static void main(String[] args) throws Exception {
        int numZones = 12; // 12 zones x 25 prosumers = all 300 real Ausgrid households + 12 aggregators
        int prosumersPerZone = 25;
        int totalAgents = numZones * (prosumersPerZone + 1); // 312 agents
        long maxTicks = 48; // 24 hours (30-min resolution)
        int dpHorizonMode = 2500; // Full 48-slot x 31-state Bellman DP

        AusgridDatasetLoader dataset = new AusgridDatasetLoader();
        File csv = new File("Solar home 2012-2013.csv");
        if (!csv.exists())
            csv = new File("data/Solar home 2012-2013.csv");
        if (csv.exists()) {
            dataset.loadFromCsv(csv.getPath(), "1/07/2012", 1);
            System.out.printf("[DATA] Loaded %d real Ausgrid households from %s%n",
                    dataset.getCustomerCount(), csv.getPath());
        } else {
            dataset.generateSyntheticAusgridProfiles(300, (int) maxTicks, 42L);
        }

        // Perturbation: EV Fast-Charger Surge in Zone A (17:00-20:00) + Cloud Drop in Zone C (10:00-14:00)
        Map<String, PerturbationType> perturbations = new LinkedHashMap<>();
        perturbations.put("Prosumer_Zone_A_0", PerturbationType.EV_SURGE);
        perturbations.put("Prosumer_Zone_C_0", PerturbationType.SOLAR_DROPOFF);
        perturbations.put("Prosumer_Zone_C_1", PerturbationType.SOLAR_DROPOFF);

        // 0. JVM Warm-up pass
        System.setProperty("flash.recorder.enabled", "false");
        RecorderService.reinitialize();
        runPass(dataset, numZones, prosumersPerZone, maxTicks, null, false,
                perturbations, dpHorizonMode, null, null, null);

        // 1. Record Nominal Baseline
        System.setProperty("flash.recorder.enabled", "true");
        System.setProperty("flash.recorder.file_mode", "true");
        RecorderService.reinitialize();
        Map<String, List<Double>> baselineZonePrices = new HashMap<>();
        runPass(dataset, numZones, prosumersPerZone, maxTicks, null, false,
                Collections.emptyMap(), dpHorizonMode, baselineZonePrices, null, null);
        RecorderService.shutdown();

        File traceFile = new File(".");
        File latestLog = null;
        for (File f : traceFile.listFiles((d, n) -> n.startsWith("simulation_log_") && n.endsWith(".json"))) {
            if (latestLog == null || f.lastModified() > latestLog.lastModified()) {
                latestLog = f;
            }
        }

        // Warm up hybrid replay/catch-up JIT path before timing
        System.setProperty("flash.recorder.enabled", "false");
        RecorderService.reinitialize();
        runPass(dataset, numZones, prosumersPerZone, maxTicks, latestLog.getPath(), true,
                perturbations, dpHorizonMode, null, baselineZonePrices, null);

        // 2. Ground Truth (100% LIVE)
        Map<String, List<Double>> gtZonePrices = new HashMap<>();
        long tGt0 = System.nanoTime();
        long gtSteps = runPass(dataset, numZones, prosumersPerZone, maxTicks, null, false,
                perturbations, dpHorizonMode, gtZonePrices, null, null);
        double gtMs = (System.nanoTime() - tGt0) / 1_000_000.0;

        // 3. Hybrid Dynamic Execution Bubble
        Map<String, List<Double>> hybZonePrices = new HashMap<>();
        List<Integer> bubbleTimeline = new ArrayList<>();
        long tHyb0 = System.nanoTime();
        long hybSteps = runPass(dataset, numZones, prosumersPerZone, maxTicks, latestLog.getPath(), true,
                perturbations, dpHorizonMode, hybZonePrices, baselineZonePrices, bubbleTimeline);
        double hybMs = (System.nanoTime() - tHyb0) / 1_000_000.0;

        // Compute RMSE across all zones
        double sqErr = 0.0;
        int totalSamples = 0;
        for (String zone : gtZonePrices.keySet()) {
            List<Double> gtList = gtZonePrices.get(zone);
            List<Double> hybList = hybZonePrices.get(zone);
            for (int t = 0; t < maxTicks; t++) {
                double d = gtList.get(t) - hybList.get(t);
                sqErr += d * d;
                totalSamples++;
            }
        }
        double rmse = Math.sqrt(sqErr / totalSamples);

        List<Double> gtZoneA = gtZonePrices.get("Zone_A");
        List<Double> hybZoneA = hybZonePrices.get("Zone_A");
        List<Double> gtZoneC = gtZonePrices.get("Zone_C");
        List<Double> hybZoneC = hybZonePrices.get("Zone_C");

        System.out.println("\n==================== FLASH-MAS HYBRID EXECUTION DEMO ====================");
        System.out.printf(Locale.US, "Agents: %d (%d Zones x %d Bellman-DP Prosumers + %d Double-Auction Aggregators)%n",
                totalAgents, numZones, prosumersPerZone, numZones);
        System.out.printf(Locale.US, "100%% LIVE Ground Truth : %6.2f ms (%d agent steps)%n", gtMs, gtSteps);
        System.out.printf(Locale.US, "Hybrid Bubble Runtime  : %6.2f ms (%d agent steps) -> %.2fx Speedup (%.1f%% fewer steps)%n",
                hybMs, hybSteps, gtMs / hybMs, 100.0 * (1.0 - (double) hybSteps / gtSteps));
        System.out.printf(Locale.US, "All-Zones Price RMSE   : %.6f $/kWh%n", rmse);
        System.out.println("---------------------------------------------------------------------------------------");
        System.out.println("Time  | Live Bubble | Zone A GT vs Hyb | Zone C GT vs Hyb | Visual Bubble Activation");
        for (int t = 0; t < maxTicks; t += 2) {
            int live = bubbleTimeline.get(t);
            int bars = Math.max(1, (int) Math.round((live / (double) totalAgents) * 35));
            String bar = String.join("", Collections.nCopies(bars, "#"));
            System.out.printf(Locale.US, "%02d:%02d | %3d / %3d   | $%.3f / $%.3f   | $%.3f / $%.3f   | %s%n",
                    t / 2, (t % 2) * 30, live, totalAgents,
                    gtZoneA.get(t), hybZoneA.get(t),
                    gtZoneC.get(t), hybZoneC.get(t), bar);
        }
        System.out.println("=======================================================================================");
    }

    private static long runPass(AusgridDatasetLoader dataset, int numZones, int prosumersPerZone,
                                long maxTicks, String tracePath, boolean hybridMode,
                                Map<String, PerturbationType> perturbations, int dpMode,
                                Map<String, List<Double>> zonePricesOut,
                                Map<String, List<Double>> baselineFallback,
                                List<Integer> bubbleTimelineOut) throws Exception {
        BubbleContext bubbleContext = new BubbleContext("DemoBubble");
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
                ProsumerAgent agent = new ProsumerAgent(pName, cid++, aggName, dataset,
                        perturbations.getOrDefault(pName, PerturbationType.NONE), dpMode);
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

        executor.runSimulation(maxTicks, new HashSet<>(perturbations.keySet()));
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