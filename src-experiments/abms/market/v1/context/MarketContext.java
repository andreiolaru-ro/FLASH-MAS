package abms.market.v1.context;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import abms.market.v1.agents.TraderAgent;
import abms.market.v1.book.LimitOrderBook;
import abms.market.v1.book.OrderSide;
import abms.market.v1.book.TradeExecution;
import net.xqhs.flash.abms.Simulation;
import net.xqhs.flash.abms.SimulationContext;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.Entity.EntityProxy;
import net.xqhs.flash.core.util.MultiTreeMap;

public class MarketContext extends SimulationContext.BaseContext
        implements SimulationContext, EntityProxy<MarketContext> {

    private double initialPrice = 100.0;
    private double initialSpread = 0.05;
    private double tickSize = 0.01;
    private int initialDepthLevels = 10;
    private long initialLevelVolume = 100L;

    private LimitOrderBook orderBook;
    private final Map<String, TraderAgent> registeredTraders = new HashMap<>();

    private long currentStep = 0L;
    private double lastMidPrice = 100.0;
    private double lastTradePrice = 100.0;
    private double lastStepOrderSign = 0.0;
    private int currentStepOrderSignSum = 0;
    private int currentStepOrderCount = 0;

    private long totalOrdersSubmitted = 0L;
    private long totalLimitOrders = 0L;
    private long totalMarketOrders = 0L;
    private long totalCancels = 0L;
    private long totalTrades = 0L;
    private long totalTradedVolume = 0L;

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

    public void registerTrader(TraderAgent traderAgent) {
        if (traderAgent != null && traderAgent.getName() != null) {
            registeredTraders.put(traderAgent.getName(), traderAgent);
        }
    }

    public long executeLimitOrder(String agentName, OrderSide side, long priceTicks, long volume) {
        if (volume <= 0L || priceTicks < 1L) {
            return 0L;
        }
        totalOrdersSubmitted++;
        totalLimitOrders++;
        currentStepOrderSignSum += side.sign();
        currentStepOrderCount++;
        List<TradeExecution> executions = orderBook.submitLimitOrder(agentName, side, priceTicks, volume, currentStep);
        long filledVolume = deliverExecutionsImmediately(executions);
        lastMidPrice = orderBook.getMidPrice(lastMidPrice);
        return filledVolume;
    }

    public long executeMarketOrder(String agentName, OrderSide side, long volume) {
        if (volume <= 0L) {
            return 0L;
        }
        totalOrdersSubmitted++;
        totalMarketOrders++;
        currentStepOrderSignSum += side.sign();
        currentStepOrderCount++;
        List<TradeExecution> executions = orderBook.submitMarketOrder(agentName, side, volume, currentStep);
        long filledVolume = deliverExecutionsImmediately(executions);
        lastMidPrice = orderBook.getMidPrice(lastMidPrice);
        return filledVolume;
    }

    public int executeCancelAll(String agentName) {
        int canceledCount = orderBook.cancelAllOrders(agentName);
        totalCancels += canceledCount;
        lastMidPrice = orderBook.getMidPrice(lastMidPrice);
        return canceledCount;
    }

    public boolean executeCancelOldest(String agentName) {
        boolean canceled = orderBook.cancelOldestOrder(agentName);
        if (canceled) {
            totalCancels++;
            lastMidPrice = orderBook.getMidPrice(lastMidPrice);
        }
        return canceled;
    }

    private long deliverExecutionsImmediately(List<TradeExecution> executions) {
        long filledVolume = 0L;
        for (TradeExecution execution : executions) {
            totalTrades++;
            totalTradedVolume += execution.getVolume();
            filledVolume += execution.getVolume();
            lastTradePrice = execution.getPrice();
            if (!LimitOrderBook.SEED_OWNER.equals(execution.getBuyerName())) {
                TraderAgent buyer = registeredTraders.get(execution.getBuyerName());
                if (buyer != null) {
                    buyer.onFill(OrderSide.BUY, execution.getPrice(), execution.getVolume());
                }
            }
            if (!LimitOrderBook.SEED_OWNER.equals(execution.getSellerName())) {
                TraderAgent seller = registeredTraders.get(execution.getSellerName());
                if (seller != null) {
                    seller.onFill(OrderSide.SELL, execution.getPrice(), execution.getVolume());
                }
            }
        }
        return filledVolume;
    }

    @Override
    public void validateAndExecutePendingActions() {
        pendingActions.clear();
        lastStepOrderSign = (currentStepOrderCount == 0)
                ? 0.0
                : ((double) currentStepOrderSignSum / currentStepOrderCount);
        currentStepOrderSignSum = 0;
        currentStepOrderCount = 0;
        lastMidPrice = orderBook.getMidPrice(lastMidPrice);
        currentStep++;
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
