package net.xqhs.flash.hybrid;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.agent.AgentWave;
import net.xqhs.flash.core.recorder.RecorderService;
import net.xqhs.flash.core.shard.AgentShardDesignation;
import net.xqhs.flash.core.shard.AgentShardDesignation.StandardAgentShard;
import net.xqhs.flash.core.support.PylonProxy;
import net.xqhs.flash.core.support.WaveReceiver;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.local.LocalPylon;

/**
 * Core FLASH-MAS support infrastructure pylon enabling transparent hybrid execution
 * (LIVE vs. MOCKED) for unmodified FLASH-MAS agents via {@link HybridMessagingShard}.
 */
public class HybridPylon extends LocalPylon {

    private double								numericTolerance			= 0.002;
    private BehavioralEquivalenceStrategy		equivalenceStrategy			=
            BehavioralEquivalenceStrategy.structuredAndJsonDefault(numericTolerance);

    private final Set<String>					liveAgents					= new HashSet<>();
    private final Map<String, List<String>>		outboundLogThisTick			= new HashMap<>();
    private final Map<String, Set<String>>		actualDestinationsThisTick	= new HashMap<>();

    private BubbleContext						bubbleContext				= null;
    private TickTraceStore						traceStore					= null;
    private long								currentTick					= 0;
    private boolean								hybridMode					= false;

    @Override
    public boolean configure(MultiTreeMap configuration) {
        this.useThread = false;
        if (configuration != null) {
            if (configuration.containsKey("tolerance")) {
                setNumericTolerance(Double.parseDouble(configuration.getSingleValue("tolerance")));
            }
            if (configuration.containsKey("traceFile")) {
                try {
                    TickTraceStore store = new TickTraceStore();
                    store.loadFromJson(configuration.getSingleValue("traceFile"));
                    Set<String> initLive = new HashSet<>();
                    if (configuration.containsKey("initialLive")) {
                        for (String item : configuration.getSingleValue("initialLive").split(",")) {
                            String trimmed = item.trim();
                            if (!trimmed.isEmpty()) {
                                initLive.add(trimmed);
                            }
                        }
                    }
                    enableHybridMode(store, initLive);
                } catch (IOException e) {
                    le("Failed to load hybrid traceFile: " + e.getMessage());
                }
            }
        }
        return super.configure(configuration);
    }

    @Override
    public boolean addGeneralContext(EntityProxy<? extends Entity<?>> context) {
        if (context instanceof BubbleContext) {
            this.bubbleContext = (BubbleContext) context;
        }
        return super.addGeneralContext(context);
    }

    @Override
    public String getRecommendedShardImplementation(AgentShardDesignation shardName) {
        if (shardName.equals(AgentShardDesignation.standardShard(StandardAgentShard.MESSAGING))) {
            return HybridMessagingShard.class.getName();
        }
        return super.getRecommendedShardImplementation(shardName);
    }

    public PylonProxy getPylonProxy() {
        return this.messagingProxy;
    }

    public void enableHybridMode(TickTraceStore traceStore, Set<String> initialLiveAgents) {
        this.traceStore = traceStore;
        this.liveAgents.clear();
        this.liveAgents.addAll(initialLiveAgents);
        this.hybridMode = true;
    }

    public void promoteAgent(String agentName) {
        liveAgents.add(agentName);
    }

    public void demoteAgent(String agentName) {
        liveAgents.remove(agentName);
    }

    public boolean isLive(String agentName) {
        return !hybridMode || liveAgents.contains(agentName);
    }

    public Set<String> getLiveAgents() {
        return Collections.unmodifiableSet(liveAgents);
    }

    public List<String> getOutboundPayloadsForAgent(String agentName) {
        return outboundLogThisTick.getOrDefault(agentName, Collections.emptyList());
    }

    public void stepAgent(String agentName, long tick) {
        AgentWave tickWave = new AgentWave(HybridMessagingShard.TICK_WAVE_CONTENT + ":" + tick, agentName)
                .addSourceElements(agentName);
        deliverDirectToReceiver(agentName, tickWave);
    }

    private WaveReceiver findReceiverForAgent(String agentName) {
        WaveReceiver direct = messageReceivers.get(agentName);
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, WaveReceiver> entry : messageReceivers.entrySet()) {
            if (agentName.equals(resolveAgentName(entry.getKey()))) {
                return entry.getValue();
            }
        }
        return null;
    }

    public void onTickStart(long tick) {
        this.currentTick = tick;
        this.outboundLogThisTick.clear();
        this.actualDestinationsThisTick.clear();

        if (!hybridMode || traceStore == null || liveAgents.isEmpty())
            return;

        for (String liveDest : liveAgents) {
            List<TickTraceStore.RecordedMessage> incoming =
                    traceStore.getIncomingMessagesForAgent(liveDest, tick);
            for (int i = 0; i < incoming.size(); i++) {
                TickTraceStore.RecordedMessage msg = incoming.get(i);
                if (!liveAgents.contains(msg.source)) {
                    AgentWave syntheticWave = new AgentWave(msg.content, msg.destination)
                            .addSourceElements(msg.source);
                    super.deliver(syntheticWave);
                }
            }
        }
    }

    public void deliverDirectToReceiver(String destAgentName, AgentWave wave) {
        WaveReceiver receiver = findReceiverForAgent(destAgentName);
        if (receiver != null) {
            receiver.receive(wave);
        }
    }

    @Override
    public boolean send(AgentWave wave) {
        String rawSource = wave.getFirstSource();
        if (rawSource == null || rawSource.isEmpty()) {
            rawSource = wave.getCompleteSource();
        }
        String source = resolveAgentName(rawSource);
        String dest = resolveAgentName(wave.getFirstDestinationElement());

        if (!hybridMode && source != null && dest != null) {
            RecorderService.record(source, source, dest, wave.getContent());
        }

        return super.send(wave);
    }

    @Override
    protected boolean deliver(AgentWave wave) {
        if (!hybridMode || traceStore == null) {
            return super.deliver(wave);
        }

        String rawSource = wave.getFirstSource();
        if (rawSource == null || rawSource.isEmpty()) {
            rawSource = wave.getCompleteSource();
        }
        String source = resolveAgentName(rawSource);
        String dest = resolveAgentName(wave.getFirstDestinationElement());

        // Suppress outbound waves emitted by an agent undergoing isolated historical catch-up
        if (!liveAgents.contains(source)) {
            return true;
        }

        String actualContent = wave.getContent();
        outboundLogThisTick.computeIfAbsent(source, k -> new ArrayList<>(4))
                .add(actualContent);
        if (dest != null) {
            actualDestinationsThisTick.computeIfAbsent(source, k -> new HashSet<>())
                    .add(dest);
        }

        // Case 1: LIVE -> LIVE
        if (liveAgents.contains(dest)) {
            return super.deliver(wave);
        }

        // Case 2: LIVE -> MOCKED
        Optional<TickTraceStore.RecordedMessage> recordedOpt = traceStore.findMessage(currentTick, source, dest);
        boolean matchesRecording = recordedOpt.isPresent()
                && equivalenceStrategy.areEquivalent(recordedOpt.get().content, actualContent);

        if (matchesRecording) {
            return true;
        } else {
            if (bubbleContext != null) {
                bubbleContext.reportDivergence(source, dest, currentTick, wave);
            }
            if (liveAgents.contains(dest)) {
                return super.deliver(wave);
            }
            return true;
        }
    }

    /**
     * Detects causal omission divergence: if a LIVE agent remained silent toward a MOCKED
     * destination that received a message from it in the baseline trace at {@code tick},
     * reports a divergence so the MOCKED destination is promoted and updated.
     */
    public void checkOmittedMessagesForLiveAgent(String liveSource, long tick) {
        if (!hybridMode || traceStore == null || bubbleContext == null)
            return;
        Set<String> sentDests = actualDestinationsThisTick.getOrDefault(liveSource, Collections.emptySet());
        for (TickTraceStore.RecordedMessage msg : traceStore.getMessagesAtTick(tick)) {
            if (liveSource.equals(msg.source) && !liveAgents.contains(msg.destination)
                    && !sentDests.contains(msg.destination)) {
                AgentWave omissionNotice = new AgentWave("__OMITTED__", msg.destination)
                        .addSourceElements(liveSource);
                bubbleContext.reportDivergence(liveSource, msg.destination, tick, omissionNotice);
            }
        }
    }

    private String resolveAgentName(String rawAddress) {
        if (rawAddress == null)
            return null;
        int lastSlash = rawAddress.lastIndexOf('/');
        if (lastSlash < 0) {
            return rawAddress;
        }
        int end = rawAddress.length();
        while (lastSlash >= 0) {
            String segment = rawAddress.substring(lastSlash + 1, end);
            if (!segment.isEmpty() && !segment.equals("local") && !segment.equals("node") && !segment.equals("hybrid")) {
                return segment;
            }
            end = lastSlash;
            lastSlash = rawAddress.lastIndexOf('/', end - 1);
        }
        return rawAddress.substring(0, end);
    }

    public void setEquivalenceStrategy(BehavioralEquivalenceStrategy strategy) {
        if (strategy != null) {
            this.equivalenceStrategy = strategy;
        }
    }

    public void setNumericTolerance(double numericTolerance) {
        this.numericTolerance = numericTolerance;
        this.equivalenceStrategy = BehavioralEquivalenceStrategy.structuredAndJsonDefault(numericTolerance);
    }
}