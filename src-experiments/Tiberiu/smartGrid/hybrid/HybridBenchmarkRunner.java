package Tiberiu.smartGrid.hybrid;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import Tiberiu.smartGrid.hybrid.ProsumerAgent.PerturbationType;
import net.xqhs.flash.core.recorder.RecorderService;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.hybrid.BubbleContext;
import net.xqhs.flash.hybrid.HybridPylon;
import net.xqhs.flash.hybrid.HybridSimulationExecutor;
import net.xqhs.flash.hybrid.TickTraceStore;

/**
 * Automated experimental harness evaluating the FLASH-MAS dynamic execution bubble on real
 * Ausgrid Solar Home Electricity metering data across:
 * 1. Multi-scenario disturbances (EV surge, multi-zone cascade, solar drop-off, 7-day multi-day run).
 * 2. Population & compute-complexity scaling (wall-clock speedup crossover).
 * 3. Hyperparameter sensitivity (numerical deadband epsilon & realignment window W).
 */
public class HybridBenchmarkRunner {

    public static class RunResult {
        public final double						elapsedMs;
        public final double						catchUpMs;
        public final long						totalAgentStepsExecuted;
        public final List<Integer>				liveAgentsPerTick		= new ArrayList<>();
        public final Map<String, List<Double>>	clearingPricesByZone	= new HashMap<>();

        public RunResult(double elapsedMs, double catchUpMs, long totalAgentStepsExecuted) {
            this.elapsedMs = elapsedMs;
            this.catchUpMs = catchUpMs;
            this.totalAgentStepsExecuted = totalAgentStepsExecuted;
        }
    }

    public static class ScenarioConfig {
        public final String							name;
        public final int							numZones;
        public final int							prosumersPerZone;
        public final long							maxTicks;
        public final int							solverIterations;
        public final double							numericTolerance;
        public final int							realignmentWindow;
        public final double							realignmentThreshold;
        public final Map<String, PerturbationType>	perturbations;
        public final String							perTickCsvPath;

        public ScenarioConfig(String name, int numZones, int prosumersPerZone, long maxTicks,
                              int solverIterations, double numericTolerance, int realignmentWindow,
                              double realignmentThreshold, Map<String, PerturbationType> perturbations,
                              String perTickCsvPath) {
            this.name = name;
            this.numZones = numZones;
            this.prosumersPerZone = prosumersPerZone;
            this.maxTicks = maxTicks;
            this.solverIterations = solverIterations;
            this.numericTolerance = numericTolerance;
            this.realignmentWindow = realignmentWindow;
            this.realignmentThreshold = realignmentThreshold;
            this.perturbations = perturbations;
            this.perTickCsvPath = perTickCsvPath;
        }

        public int getTotalAgents() {
            return numZones * (prosumersPerZone + 1);
        }
    }

    public static class ExperimentSummary {
        public final ScenarioConfig	config;
        public final double			gtTimeMs;
        public final double			hybridTimeMs;
        public final double			catchUpMs;
        public final double			speedupRatio;
        public final long			gtSteps;
        public final long			hybridSteps;
        public final double			stepReductionPct;
        public final double			meanBubbleRatioPct;
        public final double			peakBubbleRatioPct;
        public final double			rmse;
        public final double			mae;

        public ExperimentSummary(ScenarioConfig config, double gtTimeMs, double hybridTimeMs,
                                 double catchUpMs, long gtSteps, long hybridSteps,
                                 double stepReductionPct, double meanBubbleRatioPct,
                                 double peakBubbleRatioPct, double rmse, double mae) {
            this.config = config;
            this.gtTimeMs = gtTimeMs;
            this.hybridTimeMs = hybridTimeMs;
            this.catchUpMs = catchUpMs;
            this.speedupRatio = hybridTimeMs > 0 ? (gtTimeMs / hybridTimeMs) : 1.0;
            this.gtSteps = gtSteps;
            this.hybridSteps = hybridSteps;
            this.stepReductionPct = stepReductionPct;
            this.meanBubbleRatioPct = meanBubbleRatioPct;
            this.peakBubbleRatioPct = peakBubbleRatioPct;
            this.rmse = rmse;
            this.mae = mae;
        }
    }

    public static void main(String[] args) throws Exception {
        // JVM warm-up pass so JIT compilation does not skew early wall-clock timings
        System.out.println("=== [0/3] Warming up JVM JIT compiler ===");
        AusgridDatasetLoader warmupDataset = createDataset(100, 1);
        System.setProperty("flash.recorder.enabled", "false");
        RecorderService.reinitialize();
        executeExperiment(warmupDataset, 4, 25, 48, null, false,
                Collections.singletonMap("Prosumer_Zone_A_0", PerturbationType.EV_SURGE),
                null, 0, 0.002, 6, 0.995);

        // Cache datasets by day-count and baselines by (numZones + "_" + prosumersPerZone + "_" + maxTicks + "_" + solverIterations)
        Map<Integer, AusgridDatasetLoader> datasetsByDays = new HashMap<>();
        Map<String, RunResult> baselinesByConfig = new HashMap<>();
        Map<String, String> traceFilesByConfig = new HashMap<>();

        List<ScenarioConfig> experiments = buildExperimentSuite();
        List<ExperimentSummary> summaries = new ArrayList<>();

        for (ScenarioConfig cfg : experiments) {
            int numDays = Math.max(1, (int) (cfg.maxTicks / 48));
            AusgridDatasetLoader dataset = datasetsByDays.get(numDays);
            if (dataset == null) {
                dataset = createDataset(cfg.numZones * cfg.prosumersPerZone, numDays);
                datasetsByDays.put(numDays, dataset);
            }

            String baselineKey = cfg.numZones + "_" + cfg.prosumersPerZone + "_" + cfg.maxTicks + "_" + cfg.solverIterations;
            if (!baselinesByConfig.containsKey(baselineKey)) {
                System.out.printf("%n=== Recording Nominal Baseline [%d zones x %d prosumers, ticks=%d, solver=%d] ===%n",
                        cfg.numZones, cfg.prosumersPerZone, cfg.maxTicks, cfg.solverIterations);
                System.setProperty("flash.recorder.enabled", "true");
                System.setProperty("flash.recorder.file_mode", "true");
                RecorderService.reinitialize();

                RunResult baseline = executeExperiment(dataset, cfg.numZones, cfg.prosumersPerZone, cfg.maxTicks,
                        null, false, Collections.emptyMap(), null,
                        cfg.solverIterations, cfg.numericTolerance, cfg.realignmentWindow, cfg.realignmentThreshold);
                RecorderService.shutdown();

                baselinesByConfig.put(baselineKey, baseline);
                traceFilesByConfig.put(baselineKey, findLatestSimulationLog().getPath());
            }

            RunResult nominalBaseline = baselinesByConfig.get(baselineKey);
            String tracePath = traceFilesByConfig.get(baselineKey);

            System.out.printf("%n--- Running Experiment: %s (Agents=%d, Ticks=%d, Solver=%d, eps=%.4f, W=%d) ---%n",
                    cfg.name, cfg.getTotalAgents(), cfg.maxTicks, cfg.solverIterations,
                    cfg.numericTolerance, cfg.realignmentWindow);

            System.setProperty("flash.recorder.enabled", "false");
            RecorderService.reinitialize();

            RunResult groundTruth = executeExperiment(dataset, cfg.numZones, cfg.prosumersPerZone, cfg.maxTicks,
                    null, false, cfg.perturbations, null,
                    cfg.solverIterations, cfg.numericTolerance, cfg.realignmentWindow, cfg.realignmentThreshold);

            RunResult hybrid = executeExperiment(dataset, cfg.numZones, cfg.prosumersPerZone, cfg.maxTicks,
                    tracePath, true, cfg.perturbations, nominalBaseline,
                    cfg.solverIterations, cfg.numericTolerance, cfg.realignmentWindow, cfg.realignmentThreshold);

            ExperimentSummary summary = evaluateAndPrint(cfg, groundTruth, hybrid);
            summaries.add(summary);
        }

        exportMasterSummaryCsv(summaries, "benchmark_experiments_summary.csv");
    }

    private static AusgridDatasetLoader createDataset(int minCustomers, int numDays) throws Exception {
        AusgridDatasetLoader ds = new AusgridDatasetLoader();
        File rootCsv = new File("Solar home 2012-2013.csv");
        File dataCsv = new File("data/Solar home 2012-2013.csv");
        File targetCsv = rootCsv.exists() ? rootCsv : (dataCsv.exists() ? dataCsv : null);

        if (targetCsv != null) {
            ds.loadFromCsv(targetCsv.getPath(), "1/07/2012", numDays);
            System.out.printf("[DATASET] Loaded %d real Ausgrid households (%d days = %d ticks) from %s%n",
                    ds.getCustomerCount(), numDays, numDays * 48, targetCsv.getPath());
        } else {
            ds.generateSyntheticAusgridProfiles(minCustomers, numDays * 48, 42L);
            System.out.println("[DATASET] Real Ausgrid CSV not found; using synthetic fallback.");
        }
        return ds;
    }

    private static List<ScenarioConfig> buildExperimentSuite() {
        List<ScenarioConfig> list = new ArrayList<>();

        // --- Group A: Multi-Scenario Perturbations on Real Ausgrid Metering (104 agents) ---
        Map<String, PerturbationType> s1 = new LinkedHashMap<>();
        s1.put("Prosumer_Zone_A_0", PerturbationType.EV_SURGE);
        list.add(new ScenarioConfig("S1_Single_EV_Surge", 4, 25, 48,
                0, 0.002, 6, 0.995, s1, "hybrid_benchmark_metrics.csv"));

        Map<String, PerturbationType> s2 = new LinkedHashMap<>();
        for (int i = 0; i < 6; i++) {
            s2.put("Prosumer_Zone_A_" + i, PerturbationType.SEVERE_FEEDER_SURGE);
            s2.put("Prosumer_Zone_B_" + i, PerturbationType.SEVERE_FEEDER_SURGE);
        }
        list.add(new ScenarioConfig("S2_MultiZone_Cascade", 4, 25, 48,
                0, 0.002, 6, 0.995, s2, "metrics_s2_multizone.csv"));

        Map<String, PerturbationType> s3 = new LinkedHashMap<>();
        for (int i = 0; i < 5; i++) {
            s3.put("Prosumer_Zone_C_" + i, PerturbationType.SOLAR_DROPOFF);
        }
        list.add(new ScenarioConfig("S3_Solar_Dropoff", 4, 25, 48,
                0, 0.002, 6, 0.995, s3, "metrics_s3_solar.csv"));

        // 7-day continuous Ausgrid run (336 half-hourly intervals)
        list.add(new ScenarioConfig("S4_RealAusgrid_7Days", 4, 25, 336,
                2500, 0.002, 6, 0.995, s1, "metrics_s4_7days.csv"));

        // --- Group B: Compute Complexity & Population Scaling (Wall-Clock Speedup Crossover) ---
        list.add(new ScenarioConfig("Scale_104_Solver2500", 4, 25, 48,
                2500, 0.002, 6, 0.995, s1, null));
        list.add(new ScenarioConfig("Scale_104_Solver10000", 4, 25, 48,
                10000, 0.002, 6, 0.995, s1, null));
        list.add(new ScenarioConfig("Scale_260_Solver2500", 10, 25, 48,
                2500, 0.002, 6, 0.995, s1, null));
        list.add(new ScenarioConfig("Scale_520_Solver2500", 20, 25, 48,
                2500, 0.002, 6, 0.995, s1, null));

        // --- Group C: Hyperparameter Sensitivity (Deadband eps & Realignment Window W) ---
        list.add(new ScenarioConfig("Sens_Eps_0.0005", 4, 25, 48,
                0, 0.0005, 6, 0.995, s1, null));
        list.add(new ScenarioConfig("Sens_Eps_0.0100", 4, 25, 48,
                0, 0.0100, 6, 0.995, s1, null));
        list.add(new ScenarioConfig("Sens_Eps_0.0250", 4, 25, 48,
                0, 0.0250, 6, 0.995, s1, null));
        list.add(new ScenarioConfig("Sens_Window_W2", 4, 25, 48,
                0, 0.002, 2, 0.995, s1, null));
        list.add(new ScenarioConfig("Sens_Window_W10", 4, 25, 48,
                0, 0.002, 10, 0.995, s1, null));

        return list;
    }

    private static String getZoneName(int zoneIndex) {
        if (zoneIndex < 26) {
            return "Zone_" + (char) ('A' + zoneIndex);
        }
        return "Zone_" + zoneIndex;
    }

    private static RunResult executeExperiment(AusgridDatasetLoader dataset, int numZones,
                                               int prosumersPerZone, long maxTicks, String tracePath,
                                               boolean hybridMode, Map<String, PerturbationType> perturbations,
                                               RunResult nominalBaseline, int solverIterations,
                                               double numericTolerance, int realignmentWindow,
                                               double realignmentThreshold) throws Exception {

        BubbleContext bubbleContext = new BubbleContext("SmartGridBubbleContext");
        HybridPylon pylon = new HybridPylon();
        pylon.setNumericTolerance(numericTolerance);
        pylon.configure(new MultiTreeMap());
        pylon.addGeneralContext(bubbleContext.asContext());
        pylon.start();

        TickTraceStore traceStore = new TickTraceStore();
        if (hybridMode && tracePath != null) {
            traceStore.loadFromJson(tracePath);
        }

        HybridSimulationExecutor executor = new HybridSimulationExecutor(
                pylon, traceStore, hybridMode, realignmentWindow, realignmentThreshold);
        executor.setBubbleContext(bubbleContext);

        List<String> zoneNames = new ArrayList<>(numZones);
        for (int z = 0; z < numZones; z++) {
            zoneNames.add(getZoneName(z));
        }

        Map<String, AggregatorAgent> aggregatorsByZone = new HashMap<>();
        int customerCounter = 1;

        for (int z = 0; z < numZones; z++) {
            String zoneName = zoneNames.get(z);
            String aggName = "Aggregator_" + zoneName;
            List<String> localProsumers = new ArrayList<>();

            for (int p = 0; p < prosumersPerZone; p++) {
                String pName = "Prosumer_" + zoneName + "_" + p;
                localProsumers.add(pName);
                PerturbationType pType = perturbations.getOrDefault(pName, PerturbationType.NONE);
                ProsumerAgent prosumer = new ProsumerAgent(
                        pName, customerCounter++, aggName, dataset, pType, solverIterations);
                prosumer.addGeneralContext(pylon.getPylonProxy());
                executor.registerAgent(prosumer);
            }

            List<String> neighbors = new ArrayList<>();
            if (z > 0)
                neighbors.add("Aggregator_" + zoneNames.get(z - 1));
            if (z < numZones - 1)
                neighbors.add("Aggregator_" + zoneNames.get(z + 1));

            AggregatorAgent aggregator = new AggregatorAgent(aggName, localProsumers, neighbors);
            aggregator.addGeneralContext(pylon.getPylonProxy());
            executor.registerAgent(aggregator);
            aggregatorsByZone.put(zoneName, aggregator);
        }

        Set<String> initialLive = new HashSet<>(perturbations.keySet());

        long tStart = System.nanoTime();
        executor.runSimulation(maxTicks, initialLive);
        double elapsedMs = (System.nanoTime() - tStart) / 1_000_000.0;

        pylon.stop();

        RunResult result = new RunResult(elapsedMs, executor.getCatchUpTimeMs(), executor.getTotalStepsExecuted());
        result.liveAgentsPerTick.addAll(executor.getLiveCountHistory());

        for (String zone : zoneNames) {
            AggregatorAgent agg = aggregatorsByZone.get(zone);
            Map<Long, Double> livePricesByTick = agg.getLivePricesByTick();
            List<Double> baselinePrices = nominalBaseline != null
                    ? nominalBaseline.clearingPricesByZone.getOrDefault(zone, Collections.emptyList())
                    : Collections.emptyList();

            List<Double> fullSeries = new ArrayList<>((int) maxTicks);
            for (long t = 0; t < maxTicks; t++) {
                if (livePricesByTick.containsKey(t)) {
                    fullSeries.add(livePricesByTick.get(t));
                } else if (t < baselinePrices.size()) {
                    fullSeries.add(baselinePrices.get((int) t));
                } else {
                    fullSeries.add(0.25);
                }
            }
            result.clearingPricesByZone.put(zone, fullSeries);
        }

        return result;
    }

    private static ExperimentSummary evaluateAndPrint(ScenarioConfig cfg, RunResult groundTruth,
                                                      RunResult hybrid) throws Exception {
        int totalAgents = cfg.getTotalAgents();
        double sumSqErr = 0.0;
        double sumAbsErr = 0.0;
        int priceSamples = 0;

        for (String zone : groundTruth.clearingPricesByZone.keySet()) {
            List<Double> gtPrices = groundTruth.clearingPricesByZone.get(zone);
            List<Double> hybPrices = hybrid.clearingPricesByZone.getOrDefault(zone, Collections.emptyList());
            int len = Math.min(gtPrices.size(), hybPrices.size());
            for (int t = 0; t < len; t++) {
                double diff = gtPrices.get(t) - hybPrices.get(t);
                sumSqErr += diff * diff;
                sumAbsErr += Math.abs(diff);
                priceSamples++;
            }
        }

        double rmse = priceSamples > 0 ? Math.sqrt(sumSqErr / priceSamples) : 0.0;
        double mae = priceSamples > 0 ? (sumAbsErr / priceSamples) : 0.0;
        double avgBubbleRatioPct = 100.0 * hybrid.liveAgentsPerTick.stream()
                .mapToDouble(c -> (double) c / totalAgents)
                .average().orElse(0.0);
        double peakBubbleRatioPct = 100.0 * hybrid.liveAgentsPerTick.stream()
                .mapToDouble(c -> (double) c / totalAgents)
                .max().orElse(0.0);
        double stepReductionPct = 100.0 * (1.0 - ((double) hybrid.totalAgentStepsExecuted / groundTruth.totalAgentStepsExecuted));

        System.out.printf(Locale.US,
                "  GT: %.2f ms (%d steps) | Hybrid: %.2f ms (%d steps, catch-up %.2f ms) | Speedup: %.2fx | StepRed: %.2f%% | Bubble(Mean/Peak): %.2f%%/%.2f%% | RMSE: %.6f | MAE: %.6f%n",
                groundTruth.elapsedMs, groundTruth.totalAgentStepsExecuted,
                hybrid.elapsedMs, hybrid.totalAgentStepsExecuted, hybrid.catchUpMs,
                groundTruth.elapsedMs / hybrid.elapsedMs,
                stepReductionPct, avgBubbleRatioPct, peakBubbleRatioPct, rmse, mae);

        if (cfg.perTickCsvPath != null) {
            try (PrintWriter pw = new PrintWriter(new FileWriter(cfg.perTickCsvPath))) {
                pw.println("tick,live_agents,total_agents,bubble_ratio,gt_price_zone_a,hybrid_price_zone_a");
                List<Double> gtZoneA = groundTruth.clearingPricesByZone.get("Zone_A");
                List<Double> hybZoneA = hybrid.clearingPricesByZone.get("Zone_A");
                for (int t = 0; t < hybrid.liveAgentsPerTick.size(); t++) {
                    int live = hybrid.liveAgentsPerTick.get(t);
                    pw.printf(Locale.US, "%d,%d,%d,%.4f,%.4f,%.4f%n",
                            t, live, totalAgents, (double) live / totalAgents, gtZoneA.get(t), hybZoneA.get(t));
                }
            }
        }

        return new ExperimentSummary(cfg, groundTruth.elapsedMs, hybrid.elapsedMs, hybrid.catchUpMs,
                groundTruth.totalAgentStepsExecuted, hybrid.totalAgentStepsExecuted,
                stepReductionPct, avgBubbleRatioPct, peakBubbleRatioPct, rmse, mae);
    }

    private static void exportMasterSummaryCsv(List<ExperimentSummary> summaries, String path) throws Exception {
        try (PrintWriter pw = new PrintWriter(new FileWriter(path))) {
            pw.println("experiment,total_agents,solver_iters,epsilon,window_w,gt_ms,hybrid_ms,catchup_ms,speedup_x,gt_steps,hybrid_steps,step_reduction_pct,mean_bubble_pct,peak_bubble_pct,rmse,mae");
            for (ExperimentSummary s : summaries) {
                pw.printf(Locale.US, "%s,%d,%d,%.4f,%d,%.2f,%.2f,%.2f,%.2f,%d,%d,%.2f,%.2f,%.2f,%.6f,%.6f%n",
                        s.config.name, s.config.getTotalAgents(), s.config.solverIterations,
                        s.config.numericTolerance, s.config.realignmentWindow,
                        s.gtTimeMs, s.hybridTimeMs, s.catchUpMs, s.speedupRatio,
                        s.gtSteps, s.hybridSteps, s.stepReductionPct,
                        s.meanBubbleRatioPct, s.peakBubbleRatioPct, s.rmse, s.mae);
            }
        }
        System.out.println("\nExported master experiment suite summary to: " + path);
    }

    private static File findLatestSimulationLog() {
        File dir = new File(".");
        File[] logs = dir.listFiles((d, name) -> name.startsWith("simulation_log_") && name.endsWith(".json"));
        if (logs == null || logs.length == 0) {
            throw new IllegalStateException("No baseline simulation_log_*.json file found.");
        }
        return Arrays.stream(logs).max(Comparator.comparingLong(File::lastModified)).orElse(logs[0]);
    }
}