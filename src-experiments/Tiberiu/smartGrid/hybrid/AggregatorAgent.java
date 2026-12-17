package Tiberiu.smartGrid.hybrid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
import net.xqhs.flash.hybrid.HybridAwareAgent;
import net.xqhs.flash.hybrid.HybridMessagingShard;

/**
 * Local double-auction market clearing aggregator agent for a microgrid zone.
 * <p>
 * Accepts both pipe-delimited orders ({@code BID|qty|price}, {@code ASK|qty|price})
 * from {@link ProsumerAgent} and structured JSON orders
 * ({@code {"action":"BID|ASK","kwh":...,"price":...}}) from {@link ProsumerAgentLLM}.
 * Implements {@link HybridAwareAgent} so historical catch-up replay does not pollute
 * live telemetry buffers.
 */
public class AggregatorAgent extends BaseAgent implements HybridAwareAgent {

    private static class MarketOrder {
        final String	sender;
        final String	type;
        final double	quantity;
        final double	price;

        MarketOrder(String sender, String type, double quantity, double price) {
            this.sender = sender;
            this.type = type;
            this.quantity = quantity;
            this.price = price;
        }
    }

    private static final double				BASE_GRID_PRICE				= 0.25;
    private static final double				INTER_ZONE_THRESHOLD_KWH	= 65.0;

    private static final Pattern			JSON_ACTION_PATTERN			=
            Pattern.compile("\"action\"\\s*:\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern			JSON_KWH_PATTERN			=
            Pattern.compile("\"kwh\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern			JSON_PRICE_PATTERN			=
            Pattern.compile("\"price\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)", Pattern.CASE_INSENSITIVE);

    private MessagingShard					msgShard;
    private PylonProxy						pylonContext;

    private List<String>					localProsumers				= new ArrayList<>();
    private List<String>					neighborAggregators			= new ArrayList<>();

    private final Map<String, MarketOrder>	latestOrdersBySender		= new LinkedHashMap<>();
    private final Map<String, Double>		neighborSupportKw			= new HashMap<>();
    private final Map<Long, Double>			livePricesByTick			= new LinkedHashMap<>();

    private boolean							catchUpReplayMode			= false;

    /** Zero-argument constructor required by FLASH-MAS XML SimpleLoader. */
    public AggregatorAgent() {
        super();
    }

    public AggregatorAgent(String name, List<String> localProsumers, List<String> neighborAggregators) {
        MultiTreeMap config = new MultiTreeMap();
        config.addOneValue(DeploymentConfiguration.NAME_ATTRIBUTE_NAME, name);
        configure(config);

        if (localProsumers != null) {
            this.localProsumers = new ArrayList<>(localProsumers);
        }
        if (neighborAggregators != null) {
            this.neighborAggregators = new ArrayList<>(neighborAggregators);
        }
    }

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration))
            return false;

        if (configuration.containsKey("prosumers")) {
            this.localProsumers.clear();
            for (String p : configuration.getSingleValue("prosumers").split(",")) {
                String trimmed = p.trim();
                if (!trimmed.isEmpty()) {
                    this.localProsumers.add(trimmed);
                }
            }
        }
        if (configuration.containsKey("neighbors")) {
            this.neighborAggregators.clear();
            for (String n : configuration.getSingleValue("neighbors").split(",")) {
                String trimmed = n.trim();
                if (!trimmed.isEmpty()) {
                    this.neighborAggregators.add(trimmed);
                }
            }
        }
        return true;
    }

    @Override
    public void setCatchUpReplayMode(boolean catchUp) {
        this.catchUpReplayMode = catchUp;
    }

    public Map<Long, Double> getLivePricesByTick() {
        return Collections.unmodifiableMap(livePricesByTick);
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

        AgentWave wave = (AgentWave) e;
        String content = wave.getContent();
        if (content == null)
            return false;

        if (content.startsWith(HybridMessagingShard.TICK_WAVE_CONTENT)) {
            long tick = Long.parseLong(content.split(":")[1]);
            executeStepLogic(tick);
            return true;
        }

        String sender = resolveSender(wave);
        if (sender == null)
            return true;

        String trimmed = content.trim();

        // 1. JSON order format from ProsumerAgentLLM: {"action":"BID|ASK","kwh":...,"price":...}
        if (trimmed.startsWith("{")) {
            String action = extractJsonString(JSON_ACTION_PATTERN, trimmed);
            double qty = extractJsonDouble(JSON_KWH_PATTERN, trimmed, -1.0);
            double price = extractJsonDouble(JSON_PRICE_PATTERN, trimmed, -1.0);
            if (("BID".equalsIgnoreCase(action) || "ASK".equalsIgnoreCase(action)) && qty > 0 && price > 0) {
                latestOrdersBySender.put(sender, new MarketOrder(sender, action.toUpperCase(Locale.ROOT), qty, price));
            }
            return true;
        }

        // 2. Pipe-delimited order format from ProsumerAgent: BID|qty|price or ASK|qty|price
        if (trimmed.startsWith("BID|") || trimmed.startsWith("ASK|")) {
            String[] parts = trimmed.split("\\|");
            if (parts.length >= 3) {
                try {
                    double qty = Double.parseDouble(parts[1]);
                    double price = Double.parseDouble(parts[2]);
                    latestOrdersBySender.put(sender, new MarketOrder(sender, parts[0], qty, price));
                } catch (NumberFormatException ignored) {
                }
            }
            return true;
        }

        // 3. Inter-zone feeder balancing request from neighboring AggregatorAgent
        if (trimmed.startsWith("INTER_ZONE_REQ|")) {
            String[] parts = trimmed.split("\\|");
            if (parts.length >= 2) {
                try {
                    double reqKwh = Double.parseDouble(parts[1]);
                    neighborSupportKw.put(sender, reqKwh);
                } catch (NumberFormatException ignored) {
                }
            }
            return true;
        }

        return true;
    }

    private void executeStepLogic(long tick) {
        List<MarketOrder> bids = new ArrayList<>();
        List<MarketOrder> asks = new ArrayList<>();

        double localDemandKwh = 0.0;
        double localSupplyKwh = 0.0;

        for (MarketOrder order : latestOrdersBySender.values()) {
            if ("BID".equals(order.type)) {
                bids.add(order);
                localDemandKwh += order.quantity;
            } else if ("ASK".equals(order.type)) {
                asks.add(order);
                localSupplyKwh += order.quantity;
            }
        }

        // Damped inter-zone support (prevents multi-hop ping-pong amplification across neighbors)
        double neighborDeltaKwh = 0.0;
        for (double extReq : neighborSupportKw.values()) {
            neighborDeltaKwh += 0.20 * extReq;
        }

        // Merit-order double-auction clearing: highest bids matched against lowest asks
        bids.sort(Comparator.comparingDouble((MarketOrder o) -> o.price).reversed());
        asks.sort(Comparator.comparingDouble((MarketOrder o) -> o.price));

        double auctionMidpoint = BASE_GRID_PRICE;
        if (!bids.isEmpty() && !asks.isEmpty()) {
            int bIdx = 0;
            int aIdx = 0;
            double remBid = bids.get(0).quantity;
            double remAsk = asks.get(0).quantity;
            double lastMatchedBidPrice = bids.get(0).price;
            double lastMatchedAskPrice = asks.get(0).price;
            boolean matchedAny = false;

            while (bIdx < bids.size() && aIdx < asks.size()) {
                MarketOrder b = bids.get(bIdx);
                MarketOrder a = asks.get(aIdx);
                if (b.price < a.price) {
                    break;
                }
                matchedAny = true;
                lastMatchedBidPrice = b.price;
                lastMatchedAskPrice = a.price;

                double traded = Math.min(remBid, remAsk);
                remBid -= traded;
                remAsk -= traded;

                if (remBid <= 1e-6) {
                    bIdx++;
                    if (bIdx < bids.size()) {
                        remBid = bids.get(bIdx).quantity;
                    }
                }
                if (remAsk <= 1e-6) {
                    aIdx++;
                    if (aIdx < asks.size()) {
                        remAsk = asks.get(aIdx).quantity;
                    }
                }
            }

            if (matchedAny) {
                auctionMidpoint = 0.5 * (lastMatchedBidPrice + lastMatchedAskPrice);
            }
        }

        double localImbalance = localDemandKwh - localSupplyKwh;
        double effectiveImbalance = localImbalance + neighborDeltaKwh;
        double anchoredPrice = 0.80 * BASE_GRID_PRICE + 0.20 * auctionMidpoint;
        double congestionFactor = 1.0 + (effectiveImbalance / 350.0);
        double clearingPrice = Math.max(0.14, Math.min(0.60, anchoredPrice * congestionFactor));

        if (!catchUpReplayMode) {
            livePricesByTick.put(tick, clearingPrice);
        }

        // Broadcast clearing price to all local zone prosumers
        String clearPayload = String.format(Locale.US, "CLEAR|%.3f", clearingPrice);
        if (msgShard != null) {
            for (String prosumer : localProsumers) {
                msgShard.sendMessage(new AgentWave(clearPayload, prosumer));
            }

            // Trigger inter-zone request based strictly on local zone transformer headroom
            if (Math.abs(localImbalance) > INTER_ZONE_THRESHOLD_KWH && !neighborAggregators.isEmpty()) {
                double sharePerNeighbor = localImbalance / neighborAggregators.size();
                String interZonePayload = String.format(Locale.US, "INTER_ZONE_REQ|%.2f", sharePerNeighbor);
                for (String neighbor : neighborAggregators) {
                    msgShard.sendMessage(new AgentWave(interZonePayload, neighbor));
                }
            }
        }

        latestOrdersBySender.clear();
        neighborSupportKw.clear();
    }

    private String resolveSender(AgentWave wave) {
        String raw = wave.getFirstSource();
        if (raw == null || raw.isEmpty()) {
            raw = wave.getCompleteSource();
        }
        if (raw == null || raw.isEmpty())
            return null;
        int slash = raw.lastIndexOf('/');
        return slash >= 0 ? raw.substring(slash + 1) : raw;
    }

    private static String extractJsonString(Pattern pattern, String json) {
        Matcher m = pattern.matcher(json);
        return m.find() ? m.group(1) : null;
    }

    private static double extractJsonDouble(Pattern pattern, String json, double fallback) {
        Matcher m = pattern.matcher(json);
        if (m.find()) {
            try {
                return Double.parseDouble(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }
}