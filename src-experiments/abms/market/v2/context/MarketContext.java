package abms.market.v2.context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import abms.market.v2.agents.TraderAgent;
import abms.market.v2.book.LimitOrderBook;
import abms.market.v2.book.OrderSide;
import abms.market.v2.book.TradeExecution;
import net.xqhs.flash.abms.RandomContext;
import net.xqhs.flash.abms.Simulation;
import net.xqhs.flash.abms.SimulationContext;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.Entity.EntityProxy;
import net.xqhs.flash.core.util.MultiTreeMap;

public class MarketContext extends SimulationContext.BaseContext
        implements SimulationContext, EntityProxy<MarketContext> {

    public enum MarketActionData implements ActionData {
        SUBMIT_LIMIT,
        SUBMIT_MARKET,
        CANCEL_ALL,
        CANCEL_OLDEST,
        SIDE,
        PRICE_TICKS,
        VOLUME;

        @Override
        public String s() {
            return this.toString();
        }
    }

    private static final class FillNotification {
        final OrderSide side;
        final double price;
        final long volume;

        FillNotification(OrderSide side, double price, long volume) {
            this.side = side;
            this.price = price;
            this.volume = volume;
        }
    }

    private double initialPrice = 100.0;
    private double initialSpread = 0.05;
    private double tickSize = 0.01;
    private int initialDepthLevels = 10;
    private long initialLevelVolume = 100L;

    private LimitOrderBook orderBook;
    private Simulation simulation;
    private RandomContext randomContext;

    private long currentStep = 0L;
    private double lastMidPrice = 100.0;
    private double lastTradePrice = 100.0;
    private double lastStepOrderSign = 0.0;

    private long totalOrdersSubmitted = 0L;
    private long totalLimitOrders = 0L;
    private long totalMarketOrders = 0L;
    private long totalCancels = 0L;
    private long totalTrades = 0L;
    private long totalTradedVolume = 0L;

    private final Map<String, List<FillNotification>> pendingFillsByAgent = new HashMap<>();

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration)) {
            return false;
        }
        if (configuration != null) {
            if (configuration.containsKey("initialPrice")) {
                initialPrice = Double.parseDouble(configuration.getAValue("initialPrice"));
            }
            if (configuration.containsKey("initialSpread")) {
                initialSpread = Double.parseDouble(configuration.getAValue("initialSpread"));
            }
            if (configuration.containsKey("tickSize")) {
                tickSize = Double.parseDouble(configuration.getAValue("tickSize"));
            }
            if (configuration.containsKey("initialDepthLevels")) {
                initialDepthLevels = Integer.parseInt(configuration.getAValue("initialDepthLevels"));
            }
            if (configuration.containsKey("initialLevelVolume")) {
                initialLevelVolume = Long.parseLong(configuration.getAValue("initialLevelVolume"));
            }
        }
        orderBook = new LimitOrderBook(tickSize);
        orderBook.seed(initialPrice, initialSpread, initialDepthLevels, initialLevelVolume);
        lastMidPrice = orderBook.getMidPrice(initialPrice);
        lastTradePrice = lastMidPrice;
        return true;
    }

    @Override
    public boolean addGeneralContext(EntityProxy<? extends Entity<?>> context) {
        if (context instanceof Simulation) {
            simulation = (Simulation) context;
        }
        if (context instanceof RandomContext) {
            randomContext = (RandomContext) context;
        }
        return super.addGeneralContext(context);
    }

    @Override
    public void validateAndExecutePendingActions() {
        if (randomContext == null && simulation != null) {
            for (SimulationContext simulationContext : simulation.getSimulationContexts()) {
                if (simulationContext instanceof RandomContext) {
                    randomContext = (RandomContext) simulationContext;
                    break;
                }
            }
        }

        Map<String, List<ActionRecord>> actionsByAgent = new LinkedHashMap<>();
        for (ActionRecord actionRecord : pendingActions) {
            String agentName = actionRecord.getEntity().getEntityName();
            actionsByAgent.computeIfAbsent(agentName, key -> new ArrayList<>(2)).add(actionRecord);
        }
        pendingActions.clear();

        List<String> agentExecutionOrder = new ArrayList<>(actionsByAgent.keySet());
        if (randomContext != null && agentExecutionOrder.size() > 1) {
            randomContext.shuffle(agentExecutionOrder);
        }

        int stepOrderSignSum = 0;
        int stepOrderCount = 0;

        for (String agentName : agentExecutionOrder) {
            List<ActionRecord> agentActions = actionsByAgent.get(agentName);
            for (ActionRecord actionRecord : agentActions) {
                String actionType = actionRecord.getActionData().get(BaseActionData.ACTION.s());
                if (MarketActionData.CANCEL_ALL.s().equals(actionType)) {
                    totalCancels += orderBook.cancelAllOrders(agentName);
                } else if (MarketActionData.CANCEL_OLDEST.s().equals(actionType)) {
                    if (orderBook.cancelOldestOrder(agentName)) {
                        totalCancels++;
                    }
                } else if (MarketActionData.SUBMIT_LIMIT.s().equals(actionType)) {
                    OrderSide side = OrderSide.valueOf(actionRecord.getActionData().get(MarketActionData.SIDE.s()));
                    long priceTicks = Long.parseLong(actionRecord.getActionData().get(MarketActionData.PRICE_TICKS.s()));
                    long volume = Long.parseLong(actionRecord.getActionData().get(MarketActionData.VOLUME.s()));
                    totalOrdersSubmitted++;
                    totalLimitOrders++;
                    stepOrderSignSum += side.sign();
                    stepOrderCount++;
                    List<TradeExecution> executions = orderBook.submitLimitOrder(agentName, side, priceTicks, volume, currentStep);
                    processExecutions(executions);
                } else if (MarketActionData.SUBMIT_MARKET.s().equals(actionType)) {
                    OrderSide side = OrderSide.valueOf(actionRecord.getActionData().get(MarketActionData.SIDE.s()));
                    long volume = Long.parseLong(actionRecord.getActionData().get(MarketActionData.VOLUME.s()));
                    totalOrdersSubmitted++;
                    totalMarketOrders++;
                    stepOrderSignSum += side.sign();
                    stepOrderCount++;
                    List<TradeExecution> executions = orderBook.submitMarketOrder(agentName, side, volume, currentStep);
                    processExecutions(executions);
                }
            }
        }

        lastStepOrderSign = (stepOrderCount == 0) ? 0.0 : ((double) stepOrderSignSum / stepOrderCount);
        lastMidPrice = orderBook.getMidPrice(lastMidPrice);
        currentStep++;
    }

    private void processExecutions(List<TradeExecution> executions) {
        for (TradeExecution execution : executions) {
            totalTrades++;
            totalTradedVolume += execution.getVolume();
            lastTradePrice = execution.getPrice();
            if (!LimitOrderBook.SEED_OWNER.equals(execution.getBuyerName())) {
                pendingFillsByAgent.computeIfAbsent(execution.getBuyerName(), key -> new ArrayList<>(2))
                        .add(new FillNotification(OrderSide.BUY, execution.getPrice(), execution.getVolume()));
            }
            if (!LimitOrderBook.SEED_OWNER.equals(execution.getSellerName())) {
                pendingFillsByAgent.computeIfAbsent(execution.getSellerName(), key -> new ArrayList<>(2))
                        .add(new FillNotification(OrderSide.SELL, execution.getPrice(), execution.getVolume()));
            }
        }
    }

    @Override
    public void sendEvents(Entity<?> entity) {
        if (!(entity instanceof TraderAgent)) {
            return;
        }
        List<FillNotification> fills = pendingFillsByAgent.remove(entity.getName());
        if (fills != null) {
            TraderAgent traderAgent = (TraderAgent) entity;
            for (FillNotification fill : fills) {
                traderAgent.onFill(fill.side, fill.price, fill.volume);
            }
        }
    }

    public boolean hasBids() {
        return orderBook.hasBids();
    }

    public boolean hasAsks() {
        return orderBook.hasAsks();
    }

    public long getBestBidTicks() {
        return orderBook.getBestBidTicks();
    }

    public long getBestAskTicks() {
        return orderBook.getBestAskTicks();
    }

    public double getBestBidPrice() {
        return orderBook.getBestBidPrice();
    }

    public double getBestAskPrice() {
        return orderBook.getBestAskPrice();
    }

    public double getMidPrice() {
        return lastMidPrice;
    }

    public double getLastTradePrice() {
        return lastTradePrice;
    }

    public double getSpread() {
        return orderBook.getSpread();
    }

    public double getTickSize() {
        return tickSize;
    }

    public long priceToTicks(double price) {
        return orderBook.priceToTicks(price);
    }

    public double ticksToPrice(long priceTicks) {
        return orderBook.ticksToPrice(priceTicks);
    }

    public long getBestBidVolume() {
        return orderBook.getBestBidVolume();
    }

    public long getBestAskVolume() {
        return orderBook.getBestAskVolume();
    }

    public long getTotalBidVolume() {
        return orderBook.getTotalBidVolume();
    }

    public long getTotalAskVolume() {
        return orderBook.getTotalAskVolume();
    }

    public double getLastStepOrderSign() {
        return lastStepOrderSign;
    }

    public long getCurrentStep() {
        return currentStep;
    }

    public long getTotalOrdersSubmitted() {
        return totalOrdersSubmitted;
    }

    public long getTotalLimitOrders() {
        return totalLimitOrders;
    }

    public long getTotalMarketOrders() {
        return totalMarketOrders;
    }

    public long getTotalCancels() {
        return totalCancels;
    }

    public long getTotalTrades() {
        return totalTrades;
    }

    public long getTotalTradedVolume() {
        return totalTradedVolume;
    }

    public long getSelfTradePreventedCount() {
        return orderBook.getSelfTradePreventedCount();
    }

    @Override
    public String visualizeAsString() {
        return String.format("Step %d | Mid %.4f | Spread %.4f | Orders %d | Trades %d",
                Long.valueOf(currentStep), Double.valueOf(lastMidPrice),
                Double.valueOf(orderBook.getSpread()), Long.valueOf(totalOrdersSubmitted),
                Long.valueOf(totalTrades));
    }

    @SuppressWarnings("unchecked")
    @Override
    public <C extends Entity<Simulation>> EntityProxy<C> asContext() {
        return (EntityProxy<C>) this;
    }

    @Override
    public String getEntityName() {
        return name;
    }
}
