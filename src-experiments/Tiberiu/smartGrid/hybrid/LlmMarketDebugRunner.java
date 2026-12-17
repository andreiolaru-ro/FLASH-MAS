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

import Tiberiu.smartGrid.hybrid.LlmBiddingAdvisor.PromptPolicy;
import net.xqhs.flash.core.recorder.RecorderService;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.hybrid.BubbleContext;
import net.xqhs.flash.hybrid.HybridPylon;
import net.xqhs.flash.hybrid.HybridSimulationExecutor;
import net.xqhs.flash.hybrid.TickTraceStore;

/**
 * SOTA Counterfactual Prompt-Debugging Benchmark for LLM-Driven Prosumer Markets
 * (arXiv:2609.05462 strategic LLM bidding + DoVer intervention replay on HybridPylon).
 * <p>
 * Runs an 8-hour afternoon/evening peak window (14:00 - 22:00, slots 28..43) across
 * 3 zones x 3 LLM prosumers + 3 aggregators (12 agents) using live Ollama inference
 * across all three phases (Baseline, 100% LIVE Counterfactual, Hybrid Bubble Replay).
 */
public class LlmMarketDebugRunner {

    private static String getZoneName(int index) {
        return index < 26 ? "Zone_" + (char) ('A' + index) : "Zone_" + index;
    }

    public static void main(String[] args) throws Exception {
        int numZones = 3;              // 3 zones x 3 LLM prosumers = 9 real Ausgrid households + 3 aggregators (12 agents)
        int prosumersPerZone = 3;
        int totalAgents = numZones * (prosumersPerZone + 1);
        long maxTicks = 16;            // 8-hour peak window (16 half-hour slots: 14:00 -> 21:30)
        long slotOffset = 28L;         // Slot 28 = 14:00; evening peak (slots 34..43 = 17:00..21:30) hits mid-run

        boolean useLiveHttpLlm = true;
        String endpoint = "http://127.0.0.1:11434/api/chat";
        String modelName = "qwen2.5:3b";

        AusgridDatasetLoader dataset = new AusgridDatasetLoader();
        File csv = new File("Solar home 2012-2013.csv");
        if (!csv.exists())
            csv = new File("data/Solar home 2012-2013.csv");
        if (csv.exists()) {
            dataset.loadFromCsv(csv.getPath(), "1/07/2012", 1);
            System.out.printf("[DATA] Loaded %d real Ausgrid households from %s%n",
                    dataset.getCustomerCount(), csv.getPath());
        } else {
            dataset.generateSyntheticAusgridProfiles(300, 48, 42L);
        }

        // Scenario A (Buggy / Unregulated Trace): 2 prosumers in Zone A use OUTSIDE_OPTION_EXPLOITER
        Map<String, PromptPolicy> exploiterPolicies = new LinkedHashMap<>();
        exploiterPolicies.put("Prosumer_Zone_A_0", PromptPolicy.OUTSIDE_OPTION_EXPLOITER);
        exploiterPolicies.put("Prosumer_Zone_A_1", PromptPolicy.OUTSIDE_OPTION_EXPLOITER);

        // Scenario B (Counterfactual Regulatory Intervention): Patch Zone A agents to NASH_EQUILIBRIUM_GUARDRAIL
        Map<String, PromptPolicy> patchedPolicies = Collections.emptyMap();

        // Pre-warm Ollama model in VRAM before starting benchmark phases
        LlmBiddingAdvisor baselineAdvisor = new LlmBiddingAdvisor(useLiveHttpLlm, endpoint, modelName, "", 0L, false);
        if (useLiveHttpLlm) {
            System.out.printf("[WARMUP] Loading Ollama model '%s' into VRAM (timeout 60s)...%n", modelName);
            boolean ok = baselineAdvisor.warmUpEndpoint();
            System.out.println(ok
                    ? "[WARMUP] Ollama ready!"
                    : "[WARMUP] Warning: Ollama did not respond; falling back to calibrated simulator.");
        }

        // 1. Record the buggy/exploitative baseline trace using the same Ollama model
        System.out.printf("[PHASE 1] Recording unregulated peak baseline trace with Ollama (%s)...%n", modelName);
        System.setProperty("flash.recorder.enabled", "true");
        System.setProperty("flash.recorder.file_mode", "true");
        RecorderService.reinitialize();
        Map<String, List<Double>> buggyZonePrices = new HashMap<>();
        runPass(dataset, numZones, prosumersPerZone, maxTicks, slotOffset, null, false,
                exploiterPolicies, Collections.emptySet(), baselineAdvisor, buggyZonePrices, null, null);
        RecorderService.shutdown();

        File latestLog = null;
        for (File f : new File(".").listFiles((d, n) -> n.startsWith("simulation_log_") && n.endsWith(".json"))) {
            if (latestLog == null || f.lastModified() > latestLog.lastModified()) {
                latestLog = f;
            }
        }

        // 2. Counterfactual Intervention — 100% Full Re-Simulation Ground Truth (Live Ollama)
        System.out.printf("[PHASE 2] Running 100%% LIVE Counterfactual Rollout with Ollama (%s)...%n", modelName);
        System.setProperty("flash.recorder.enabled", "false");
        RecorderService.reinitialize();
        LlmBiddingAdvisor gtAdvisor = new LlmBiddingAdvisor(useLiveHttpLlm, endpoint, modelName, "", 0L, true);
        Map<String, List<Double>> gtPatchedPrices = new HashMap<>();
        long tGt0 = System.nanoTime();
        long gtSteps = runPass(dataset, numZones, prosumersPerZone, maxTicks, slotOffset, null, false,
                patchedPolicies, Collections.emptySet(), gtAdvisor, gtPatchedPrices, null, null);
        double gtMs = (System.nanoTime() - tGt0) / 1_000_000.0;

        // 3. Counterfactual Intervention — HybridPylon Causal Execution Bubble (Live Ollama)
        System.out.printf("[PHASE 3] Running Hybrid Bubble Counterfactual Replay with Ollama (%s)...%n", modelName);
        LlmBiddingAdvisor hybAdvisor = new LlmBiddingAdvisor(useLiveHttpLlm, endpoint, modelName, "", 0L, true);
        Map<String, List<Double>> hybPatchedPrices = new HashMap<>();
        List<Integer> bubbleTimeline = new ArrayList<>();
        long tHyb0 = System.nanoTime();
        long hybSteps = runPass(dataset, numZones, prosumersPerZone, maxTicks, slotOffset, latestLog.getPath(), true,
                patchedPolicies, exploiterPolicies.keySet(), hybAdvisor, hybPatchedPrices, buggyZonePrices, bubbleTimeline);
        double hybMs = (System.nanoTime() - tHyb0) / 1_000_000.0;

        double sqErr = 0.0;
        int samples = 0;
        for (String zone : gtPatchedPrices.keySet()) {
            List<Double> g = gtPatchedPrices.get(zone);
            List<Double> h = hybPatchedPrices.get(zone);
            for (int t = 0; t < maxTicks; t++) {
                double diff = g.get(t) - h.get(t);
                sqErr += diff * diff;
                samples++;
            }
        }
        double rmse = Math.sqrt(sqErr / samples);

        long gtCalls = gtAdvisor.getTotalInferenceCalls();
        long hybCalls = hybAdvisor.getTotalInferenceCalls();
        long gtTokens = gtAdvisor.getTotalTokensConsumed();
        long hybTokens = hybAdvisor.getTotalTokensConsumed();

        List<Double> buggyA = buggyZonePrices.get("Zone_A");
        List<Double> gtA = gtPatchedPrices.get("Zone_A");
        List<Double> hybA = hybPatchedPrices.get("Zone_A");

        System.out.println("\n================ SOTA LLM PROSUMER COUNTERFACTUAL DEBUGGING ================");
        System.out.printf(Locale.US, "LLM Backend        : Ollama (%s) @ %s%n", modelName, endpoint);
        System.out.printf(Locale.US, "Swarm Topology     : %d Agents (%d Zones x %d LLM Prosumers + %d Aggregators)%n",
                totalAgents, numZones, prosumersPerZone, numZones);
        System.out.printf(Locale.US, "Simulation Window  : 14:00 - 21:30 (%d half-hour peak slots)%n", maxTicks);
        System.out.printf(Locale.US, "Intervention       : Patch Zone_A OUTSIDE_OPTION_EXPLOITERs -> NASH_GUARDRAIL%n");
        System.out.printf(Locale.US, "100%% LIVE Rollout  : %7.2f ms | %5d steps | %5d LLM calls | %,9d tokens%n",
                gtMs, gtSteps, gtCalls, gtTokens);
        System.out.printf(Locale.US, "Hybrid Bubble Replay: %7.2f ms | %5d steps | %5d LLM calls | %,9d tokens%n",
                hybMs, hybSteps, hybCalls, hybTokens);
        System.out.printf(Locale.US, "Efficiency Gains   : %.2fx Speedup | %.1f%% LLM Calls Saved | %.1f%% Tokens Saved%n",
                gtMs / Math.max(1.0, hybMs),
                100.0 * (1.0 - (double) hybCalls / Math.max(1, gtCalls)),
                100.0 * (1.0 - (double) hybTokens / Math.max(1, gtTokens)));
        System.out.printf(Locale.US, "Counterfactual RMSE: %.6f $/kWh across all %d zones%n", rmse, numZones);
        System.out.println("----------------------------------------------------------------------------");
        System.out.println("Time  | Live Bubble | Zone A Buggy -> Patched (GT / Hyb) | Bubble Activation");
        for (int t = 0; t < maxTicks; t++) {
            int actualSlot = (int) ((t + slotOffset) % 48);
            int live = bubbleTimeline.get(t);
            int bars = Math.max(1, (int) Math.round((live / (double) totalAgents) * 35));
            String bar = String.join("", Collections.nCopies(bars, "#"));
            System.out.printf(Locale.US, "%02d:%02d | %3d / %3d   | $%.3f -> $%.3f / $%.3f         | %s%n",
                    actualSlot / 2, (actualSlot % 2) * 30, live, totalAgents,
                    buggyA.get(t), gtA.get(t), hybA.get(t), bar);
        }
        System.out.println("============================================================================");
    }

    private static long runPass(AusgridDatasetLoader dataset, int numZones, int prosumersPerZone,
                                long maxTicks, long slotOffset, String tracePath, boolean hybridMode,
                                Map<String, PromptPolicy> customPolicies,
                                java.util.Set<String> intervenedAgents,
                                LlmBiddingAdvisor advisor,
                                Map<String, List<Double>> zonePricesOut,
                                Map<String, List<Double>> baselineFallback,
                                List<Integer> bubbleTimelineOut) throws Exception {
        BubbleContext bubbleContext = new BubbleContext("LlmDebugBubble");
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
                PromptPolicy policy = customPolicies.getOrDefault(pName, PromptPolicy.NASH_EQUILIBRIUM_GUARDRAIL);
                ProsumerAgentLLM agent = new ProsumerAgentLLM(
                        pName, cid++, aggName, dataset, advisor, policy, false, slotOffset);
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