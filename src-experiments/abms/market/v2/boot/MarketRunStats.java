package abms.market.v2.boot;

import java.util.LinkedHashMap;
import java.util.Map;

import abms.common.BatchRunner.RunObserver;
import abms.common.RunStatistics;
import abms.market.v2.agents.TraderAgent;
import abms.market.v2.context.MarketContext;
import net.xqhs.flash.abms.Simulation;
import net.xqhs.flash.abms.SimulationContext;
import net.xqhs.flash.core.Entity;

public class MarketRunStats implements RunObserver {
    private final RunStatistics runStatistics = new RunStatistics();
    private final String scenarioName;

    public MarketRunStats(String scenarioName) {
        this.scenarioName = scenarioName;
    }

    @Override
    public void onRunCompleted(int runIndex, Simulation simulation) {
        MarketContext marketContext = null;
        for (SimulationContext simulationContext : simulation.getSimulationContexts()) {
            if (simulationContext instanceof MarketContext) {
                marketContext = (MarketContext) simulationContext;
                break;
            }
        }
        if (marketContext == null) {
            return;
        }

        double finalMidPrice = marketContext.getMidPrice();
        double finalSpread = marketContext.getSpread();
        long totalOrders = marketContext.getTotalOrdersSubmitted();
        long totalCancels = marketContext.getTotalCancels();
        long totalTrades = marketContext.getTotalTrades();
        long totalTradedVolume = marketContext.getTotalTradedVolume();

        runStatistics.record("final_mid_price", finalMidPrice);
        if (!Double.isNaN(finalSpread)) {
            runStatistics.record("final_spread", finalSpread);
        }
        runStatistics.record("orders_submitted", totalOrders);
        runStatistics.record("cancels", totalCancels);
        runStatistics.record("trades", totalTrades);
        runStatistics.record("traded_volume", totalTradedVolume);

        Map<String, long[]> totalsByAgentType = new LinkedHashMap<>();
        for (Entity<?> entity : simulation.getSimulationObjects()) {
            if (entity instanceof TraderAgent) {
                TraderAgent traderAgent = (TraderAgent) entity;
                String agentTypeName = traderAgent.getClass().getSimpleName();
                long[] totals = totalsByAgentType.computeIfAbsent(agentTypeName, key -> new long[4]);
                totals[0] += 1L;
                totals[1] += traderAgent.getOrdersSubmitted();
                totals[2] += traderAgent.getCancelsSubmitted();
                totals[3] += traderAgent.getTradesExecuted();
            }
        }

        System.out.printf("Run %d: steps=%d mid=%.4f spread=%.4f orders=%d (limit=%d market=%d) cancels=%d trades=%d stp=%d vol=%d%n",
                Integer.valueOf(runIndex),
                Long.valueOf(marketContext.getCurrentStep()),
                Double.valueOf(finalMidPrice),
                Double.valueOf(finalSpread),
                Long.valueOf(totalOrders),
                Long.valueOf(marketContext.getTotalLimitOrders()),
                Long.valueOf(marketContext.getTotalMarketOrders()),
                Long.valueOf(totalCancels),
                Long.valueOf(totalTrades),
                Long.valueOf(marketContext.getSelfTradePreventedCount()),
                Long.valueOf(totalTradedVolume));
        for (Map.Entry<String, long[]> entry : totalsByAgentType.entrySet()) {
            long[] totals = entry.getValue();
            System.out.printf("  %-26s agents=%-4d orders=%-7d cancels=%-7d fills=%-7d%n",
                    entry.getKey(),
                    Long.valueOf(totals[0]),
                    Long.valueOf(totals[1]),
                    Long.valueOf(totals[2]),
                    Long.valueOf(totals[3]));
        }
    }

    @Override
    public void onAllRunsCompleted(int runs) {
        System.out.println();
        System.out.println("==========================================================");
        System.out.println("Market v2 summary over " + runs + " run(s) (" + scenarioName + ")");
        System.out.println("==========================================================");
        System.out.println(runStatistics.formatSummary("final_mid_price", "final mid price"));
        System.out.println(runStatistics.formatSummary("final_spread", "final spread"));
        System.out.println(runStatistics.formatSummary("orders_submitted", "orders submitted"));
        System.out.println(runStatistics.formatSummary("cancels", "cancels"));
        System.out.println(runStatistics.formatSummary("trades", "trades"));
        System.out.println(runStatistics.formatSummary("traded_volume", "traded volume"));
        System.out.println("==========================================================");
    }
}
