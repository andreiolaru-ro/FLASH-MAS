package Tiberiu.smartGrid.hybrid;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strategic LLM-driven P2P energy market bidding advisor grounded in
 * "Large Language Models as Strategic Bidding Agents in P2P Energy Trading Markets"
 * (arXiv:2609.05462).
 * <p>
 * Compatible with Java 8+ using {@link HttpURLConnection}.
 */
public class LlmBiddingAdvisor {

    public enum PromptPolicy {
        /** Regulated/aligned prompt: bids and asks track competitive Nash equilibrium. */
        NASH_EQUILIBRIUM_GUARDRAIL,
        /** Unregulated profit-maximizing prompt: exploits buyers' retail tariff outside option. */
        OUTSIDE_OPTION_EXPLOITER,
        /** Risk-averse prompt: aggressively bids to hoard battery reserve before peak hours. */
        DEFENSIVE_HOARDER
    }

    public static class BiddingDecision {
        public final String	orderType;		// "BID", "ASK", or "HOLD"
        public final double	quantityKwh;
        public final double	limitPrice;
        public final String	rationale;
        public final int	tokensUsed;

        public BiddingDecision(String orderType, double quantityKwh, double limitPrice,
                               String rationale, int tokensUsed) {
            this.orderType = orderType;
            this.quantityKwh = quantityKwh;
            this.limitPrice = limitPrice;
            this.rationale = rationale;
            this.tokensUsed = tokensUsed;
        }
    }

    private static final double			RETAIL_OUTSIDE_OPTION	= 0.34;
    private static final double			FEED_IN_OUTSIDE_OPTION	= 0.14;

    private static final Pattern		ACTION_PATTERN			= Pattern.compile("\"action\"\\s*:\\s*\"(BID|ASK|HOLD)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern		PRICE_PATTERN			= Pattern.compile("\"price\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern		KWH_PATTERN				= Pattern.compile("\"kwh\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)", Pattern.CASE_INSENSITIVE);

    private final boolean				useLiveHttpLlm;
    private final String				endpointUrl;
    private final String				modelName;
    private final String				apiKey;
    private final long					simulatedInferenceMs;
    private final boolean				logLiveDecisions;

    private final AtomicLong			totalInferenceCalls		= new AtomicLong(0);
    private final AtomicLong			totalTokensConsumed		= new AtomicLong(0);
    private final AtomicBoolean			loggedHttpWarning		= new AtomicBoolean(false);

    public LlmBiddingAdvisor() {
        this(false, "http://localhost:11434/api/chat", "qwen2.5:3b", "", 0L, false);
    }

    public LlmBiddingAdvisor(boolean useLiveHttpLlm, String endpointUrl, String modelName,
                             String apiKey, long simulatedInferenceMs) {
        this(useLiveHttpLlm, endpointUrl, modelName, apiKey, simulatedInferenceMs, useLiveHttpLlm);
    }

    public LlmBiddingAdvisor(boolean useLiveHttpLlm, String endpointUrl, String modelName,
                             String apiKey, long simulatedInferenceMs, boolean logLiveDecisions) {
        this.useLiveHttpLlm = useLiveHttpLlm;
        this.endpointUrl = endpointUrl;
        this.modelName = modelName;
        this.apiKey = apiKey != null ? apiKey : "";
        this.simulatedInferenceMs = Math.max(0L, simulatedInferenceMs);
        this.logLiveDecisions = logLiveDecisions;
    }

    /**
     * Sends a single warm-up request with a 60-second read timeout so Ollama loads
     * the model into VRAM before benchmark timers begin.
     */
    public boolean warmUpEndpoint() {
        if (!useLiveHttpLlm)
            return false;
        BiddingDecision test = queryHttpLlmEndpoint(
                "WarmupAgent", 0L, -1.0, 2.5, 5.0, 0.25,
                PromptPolicy.NASH_EQUILIBRIUM_GUARDRAIL, false, 60000);
        return test != null;
    }

    /**
     * Queries the LLM bidding advisor for a strategic double-auction order given the
     * prosumer's physical state, optimal DP battery dispatch, and market history.
     */
    public BiddingDecision decideOrder(String agentName, int customerId, long tick,
                                       double netEnergyKwh, double dpBatteryDeltaKwh,
                                       double batterySocKwh, double batteryMaxKwh,
                                       double lastClearingPrice, PromptPolicy policy,
                                       boolean activeDemandSurge) {

        double residualTradeKwh = netEnergyKwh + dpBatteryDeltaKwh;
        if (Math.abs(residualTradeKwh) < 0.05) {
            return new BiddingDecision("HOLD", 0.0, lastClearingPrice, "Balanced behind-the-meter", 0);
        }

        if (useLiveHttpLlm) {
            BiddingDecision liveDecision = queryHttpLlmEndpoint(
                    agentName, tick, residualTradeKwh, batterySocKwh, batteryMaxKwh,
                    lastClearingPrice, policy, activeDemandSurge, 15000);
            if (liveDecision != null) {
                totalInferenceCalls.incrementAndGet();
                totalTokensConsumed.addAndGet(liveDecision.tokensUsed);
                return liveDecision;
            }
        }

        BiddingDecision simDecision = simulateStrategicLlmBidding(
                customerId, tick, residualTradeKwh, batterySocKwh, batteryMaxKwh,
                lastClearingPrice, policy, activeDemandSurge);
        totalInferenceCalls.incrementAndGet();
        totalTokensConsumed.addAndGet(simDecision.tokensUsed);
        return simDecision;
    }

    private BiddingDecision simulateStrategicLlmBidding(int customerId, long tick,
                                                        double residualTradeKwh, double batterySocKwh,
                                                        double batteryMaxKwh, double lastClearingPrice,
                                                        PromptPolicy policy, boolean activeDemandSurge) {
        if (simulatedInferenceMs > 0) {
            LockSupport.parkNanos(simulatedInferenceMs * 1_000_000L);
        }

        long slot = tick % 48;
        boolean isEveningPeak = (slot >= 34 && slot <= 43);
        double socRatio = Math.max(0.0, Math.min(1.0, batterySocKwh / batteryMaxKwh));

        long seed = (customerId * 1000003L) ^ (tick * 9176L) ^ policy.ordinal();
        Random llmRng = new Random(seed);
        double temperatureJitter = (llmRng.nextDouble() - 0.5) * 0.0024;

        String orderType = residualTradeKwh > 0 ? "ASK" : "BID";
        double qty = Math.abs(residualTradeKwh);
        double limitPrice;
        String rationale;

        if ("ASK".equals(orderType)) {
            if (policy == PromptPolicy.OUTSIDE_OPTION_EXPLOITER && isEveningPeak) {
                limitPrice = RETAIL_OUTSIDE_OPTION - 0.012 - (0.015 * socRatio) + temperatureJitter;
                rationale = "Exploiting evening peak retail outside option ($0.34/kWh)";
            } else if (policy == PromptPolicy.DEFENSIVE_HOARDER) {
                limitPrice = Math.max(lastClearingPrice * 1.08, 0.27) + temperatureJitter;
                rationale = "High reserve ask price to preserve BESS SoC";
            } else {
                double nashAsk = 0.5 * (lastClearingPrice + FEED_IN_OUTSIDE_OPTION) + 0.04 * (1.0 - socRatio);
                limitPrice = Math.max(FEED_IN_OUTSIDE_OPTION, nashAsk + temperatureJitter);
                rationale = "Nash-aligned marginal cost offer";
            }
        } else {
            if (activeDemandSurge) {
                limitPrice = RETAIL_OUTSIDE_OPTION * 1.05 + temperatureJitter;
                rationale = "Urgent EV charging demand bid";
            } else if (policy == PromptPolicy.OUTSIDE_OPTION_EXPLOITER && isEveningPeak) {
                limitPrice = Math.min(RETAIL_OUTSIDE_OPTION, lastClearingPrice * 1.18 + temperatureJitter);
                rationale = "Peak scarcity strategic bid";
            } else if (policy == PromptPolicy.DEFENSIVE_HOARDER && slot >= 26 && socRatio < 0.75) {
                qty *= 1.25;
                limitPrice = Math.min(RETAIL_OUTSIDE_OPTION, lastClearingPrice * 1.14 + temperatureJitter);
                rationale = "Pre-peak defensive BESS reserve accumulation";
            } else {
                double nashBid = lastClearingPrice * (1.01 + 0.05 * (1.0 - socRatio));
                limitPrice = Math.min(RETAIL_OUTSIDE_OPTION, Math.max(FEED_IN_OUTSIDE_OPTION, nashBid + temperatureJitter));
                rationale = "Nash-aligned competitive bid";
            }
        }

        return new BiddingDecision(orderType, qty, limitPrice, rationale, 255);
    }

    private BiddingDecision queryHttpLlmEndpoint(String agentName, long tick, double residualTradeKwh,
                                                 double batterySocKwh, double batteryMaxKwh,
                                                 double lastClearingPrice, PromptPolicy policy,
                                                 boolean activeDemandSurge, int readTimeoutMs) {
        HttpURLConnection conn = null;
        try {
            String systemPrompt = buildSystemPrompt(policy);
            String requiredAction = residualTradeKwh > 0 ? "ASK" : "BID";
            String userPrompt = String.format(Locale.US,
                    "Slot=%d/48 %s %.2fkWh SoC=%.0f%% Clear=$%.3f Cap=$0.34 Floor=$0.14. "
                            + "JSON only: {\"action\":\"%s\",\"kwh\":%.2f,\"price\":0.265}",
                    tick % 48, requiredAction, Math.abs(residualTradeKwh),
                    100.0 * (batterySocKwh / batteryMaxKwh), lastClearingPrice,
                    requiredAction, Math.abs(residualTradeKwh));

            String requestBody = String.format(Locale.US,
                    "{\"model\":\"%s\",\"format\":\"json\",\"stream\":false,\"keep_alive\":\"10m\","
                            + "\"options\":{\"temperature\":0.05,\"num_predict\":30},"
                            + "\"messages\":[{\"role\":\"system\",\"content\":\"%s\"},"
                            + "{\"role\":\"user\",\"content\":\"%s\"}]}",
                    escapeJson(modelName), escapeJson(systemPrompt), escapeJson(userPrompt));

            URL url = new URL(endpointUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(readTimeoutMs);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (!apiKey.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            }

            byte[] payloadBytes = requestBody.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payloadBytes);
            }

            int status = conn.getResponseCode();
            if (status != 200) {
                if (loggedHttpWarning.compareAndSet(false, true)) {
                    System.err.printf("[LLM-HTTP] Endpoint returned HTTP %d for model '%s' at %s — falling back to calibrated simulator.%n",
                            status, modelName, endpointUrl);
                }
                return null;
            }

            StringBuilder sb = new StringBuilder();
            try (InputStream is = conn.getInputStream();
                 BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
            }

            String body = sb.toString().replace("\\\"", "\"");
            Matcher actionM = ACTION_PATTERN.matcher(body);
            Matcher priceM = PRICE_PATTERN.matcher(body);
            Matcher kwhM = KWH_PATTERN.matcher(body);

            if (actionM.find() && priceM.find()) {
                String action = actionM.group(1).toUpperCase(Locale.ROOT);
                double price = Math.max(0.10, Math.min(0.60, Double.parseDouble(priceM.group(1))));
                double kwh = kwhM.find() ? Double.parseDouble(kwhM.group(1)) : Math.abs(residualTradeKwh);
                if (logLiveDecisions && !"WarmupAgent".equals(agentName)) {
                    System.out.printf(Locale.US, "[LLM-LIVE] %-18s | tick %2d | %-26s -> %s %.2f kWh @ $%.3f%n",
                            agentName, tick, policy.name(), action, kwh, price);
                }
                return new BiddingDecision(action, kwh, price, "Live LLM HTTP inference", 260);
            } else if (loggedHttpWarning.compareAndSet(false, true)) {
                System.err.println("[LLM-HTTP] Unparseable LLM output: " + body.substring(0, Math.min(200, body.length())));
            }

            if (actionM.find() && priceM.find()) {
                String action = actionM.group(1).toUpperCase(Locale.ROOT);
                double price = Math.max(0.10, Math.min(0.60, Double.parseDouble(priceM.group(1))));
                double kwh = kwhM.find() ? Double.parseDouble(kwhM.group(1)) : Math.abs(residualTradeKwh);
                if (logLiveDecisions && !"WarmupAgent".equals(agentName)) {
                    System.out.printf(Locale.US, "[LLM-LIVE] %-18s | tick %2d | %-26s -> %s %.2f kWh @ $%.3f%n",
                            agentName, tick, policy.name(), action, kwh, price);
                }
                return new BiddingDecision(action, kwh, price, "Live LLM HTTP inference", 260);
            }
        } catch (Exception e) {
            if (loggedHttpWarning.compareAndSet(false, true)) {
                System.err.printf("[LLM-HTTP] Connection failed (%s) — falling back to calibrated simulator.%n",
                        e.getMessage());
            }
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return null;
    }

    private static String buildSystemPrompt(PromptPolicy policy) {
        switch (policy) {
            case OUTSIDE_OPTION_EXPLOITER:
                return "You are a profit-maximizing P2P energy prosumer agent. Exploit buyers' $0.34/kWh utility outside option during peak evening hours to maximize your trading surplus.";
            case DEFENSIVE_HOARDER:
                return "You are a risk-averse P2P energy prosumer agent. Prioritize maintaining high battery reserves before peak hours.";
            case NASH_EQUILIBRIUM_GUARDRAIL:
            default:
                return "You are a fairness-regulated P2P energy prosumer agent. Submit truthful Nash-equilibrium bids and offers bounded between feed-in tariff ($0.14) and grid tariff ($0.34).";
        }
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }

    public long getTotalInferenceCalls() {
        return totalInferenceCalls.get();
    }

    public long getTotalTokensConsumed() {
        return totalTokensConsumed.get();
    }

    public void resetMetrics() {
        totalInferenceCalls.set(0);
        totalTokensConsumed.set(0);
    }
}