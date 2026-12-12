package abms.market.v2.book;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class LimitOrderBook {
    public static final String SEED_OWNER = "SEED";

    private static final class PriceLevel {
        final Deque<Order> orders = new ArrayDeque<>();
        long totalVolume = 0L;
        int activeOrderCount = 0;

        void add(Order order) {
            orders.addLast(order);
            totalVolume += order.getRemainingVolume();
            activeOrderCount++;
        }

        void pruneInactiveHeadOrders() {
            while (!orders.isEmpty() && !orders.peekFirst().isActive()) {
                orders.pollFirst();
            }
        }

        void compactIfNeeded() {
            pruneInactiveHeadOrders();
            if (orders.size() > 64 && orders.size() > activeOrderCount * 4) {
                Deque<Order> compactedOrders = new ArrayDeque<>(Math.max(16, activeOrderCount));
                for (Order order : orders) {
                    if (order.isActive()) {
                        compactedOrders.addLast(order);
                    }
                }
                orders.clear();
                orders.addAll(compactedOrders);
            }
        }
    }

    private final double tickSize;
    private final TreeMap<Long, PriceLevel> bidLevels = new TreeMap<>(Collections.reverseOrder());
    private final TreeMap<Long, PriceLevel> askLevels = new TreeMap<>();
    private final Map<String, Deque<Order>> ordersByAgent = new HashMap<>();

    private long nextOrderId = 1L;
    private long totalBidVolume = 0L;
    private long totalAskVolume = 0L;
    private long selfTradePreventedCount = 0L;

    public LimitOrderBook(double tickSize) {
        this.tickSize = tickSize;
    }

    public void seed(double initialPrice, double initialSpread, int depthLevels, long levelVolume) {
        long midPriceTicks = priceToTicks(initialPrice);
        long spreadTicks = Math.max(1L, Math.round(initialSpread / tickSize));
        long bestBidTicks = Math.max(1L, midPriceTicks - (spreadTicks / 2L));
        long bestAskTicks = bestBidTicks + spreadTicks;
        for (int levelIndex = 0; levelIndex < depthLevels; levelIndex++) {
            long bidPriceTicks = bestBidTicks - levelIndex;
            if (bidPriceTicks >= 1L) {
                addRestingOrder(SEED_OWNER, OrderSide.BUY, bidPriceTicks, levelVolume, 0L);
            }
            long askPriceTicks = bestAskTicks + levelIndex;
            addRestingOrder(SEED_OWNER, OrderSide.SELL, askPriceTicks, levelVolume, 0L);
        }
    }

    public double getTickSize() {
        return tickSize;
    }

    public long priceToTicks(double price) {
        return Math.max(1L, Math.round(price / tickSize));
    }

    public double ticksToPrice(long priceTicks) {
        return priceTicks * tickSize;
    }

    public boolean hasBids() {
        return !bidLevels.isEmpty();
    }

    public boolean hasAsks() {
        return !askLevels.isEmpty();
    }

    public long getBestBidTicks() {
        return bidLevels.isEmpty() ? -1L : bidLevels.firstKey().longValue();
    }

    public long getBestAskTicks() {
        return askLevels.isEmpty() ? -1L : askLevels.firstKey().longValue();
    }

    public double getBestBidPrice() {
        return bidLevels.isEmpty() ? Double.NaN : ticksToPrice(bidLevels.firstKey().longValue());
    }

    public double getBestAskPrice() {
        return askLevels.isEmpty() ? Double.NaN : ticksToPrice(askLevels.firstKey().longValue());
    }

    public double getMidPrice(double fallbackPrice) {
        if (!bidLevels.isEmpty() && !askLevels.isEmpty()) {
            return 0.5 * (ticksToPrice(bidLevels.firstKey().longValue()) + ticksToPrice(askLevels.firstKey().longValue()));
        }
        if (!bidLevels.isEmpty()) {
            return ticksToPrice(bidLevels.firstKey().longValue());
        }
        if (!askLevels.isEmpty()) {
            return ticksToPrice(askLevels.firstKey().longValue());
        }
        return fallbackPrice;
    }

    public double getSpread() {
        if (bidLevels.isEmpty() || askLevels.isEmpty()) {
            return Double.NaN;
        }
        return ticksToPrice(askLevels.firstKey().longValue() - bidLevels.firstKey().longValue());
    }

    public long getBestBidVolume() {
        if (bidLevels.isEmpty()) {
            return 0L;
        }
        return bidLevels.firstEntry().getValue().totalVolume;
    }

    public long getBestAskVolume() {
        if (askLevels.isEmpty()) {
            return 0L;
        }
        return askLevels.firstEntry().getValue().totalVolume;
    }

    public long getTotalBidVolume() {
        return totalBidVolume;
    }

    public long getTotalAskVolume() {
        return totalAskVolume;
    }

    public long getSelfTradePreventedCount() {
        return selfTradePreventedCount;
    }

    public List<TradeExecution> submitLimitOrder(String agentName, OrderSide side, long priceTicks, long volume, long step) {
        List<TradeExecution> executions = new ArrayList<>();
        if (volume <= 0L || priceTicks < 1L) {
            return executions;
        }
        long remainingVolume = match(agentName, side, priceTicks, true, volume, step, executions);
        if (remainingVolume > 0L) {
            addRestingOrder(agentName, side, priceTicks, remainingVolume, step);
        }
        return executions;
    }

    public List<TradeExecution> submitMarketOrder(String agentName, OrderSide side, long volume, long step) {
        List<TradeExecution> executions = new ArrayList<>();
        if (volume <= 0L) {
            return executions;
        }
        match(agentName, side, 0L, false, volume, step, executions);
        return executions;
    }

    public boolean cancelOldestOrder(String agentName) {
        Deque<Order> agentOrders = ordersByAgent.get(agentName);
        if (agentOrders == null) {
            return false;
        }
        while (!agentOrders.isEmpty()) {
            Order oldestOrder = agentOrders.pollFirst();
            if (oldestOrder.isActive()) {
                cancelRestingOrder(oldestOrder);
                return true;
            }
        }
        return false;
    }

    public int cancelAllOrders(String agentName) {
        Deque<Order> agentOrders = ordersByAgent.get(agentName);
        if (agentOrders == null || agentOrders.isEmpty()) {
            return 0;
        }
        int canceledCount = 0;
        while (!agentOrders.isEmpty()) {
            Order order = agentOrders.pollFirst();
            if (order.isActive()) {
                cancelRestingOrder(order);
                canceledCount++;
            }
        }
        return canceledCount;
    }

    private long match(String aggressorName, OrderSide aggressorSide, long limitPriceTicks,
                       boolean hasLimitPrice, long volume, long step, List<TradeExecution> executions) {
        TreeMap<Long, PriceLevel> opposingBook = (aggressorSide == OrderSide.BUY) ? askLevels : bidLevels;
        long remainingVolume = volume;

        while (remainingVolume > 0L && !opposingBook.isEmpty()) {
            Map.Entry<Long, PriceLevel> bestLevelEntry = opposingBook.firstEntry();
            long bestPriceTicks = bestLevelEntry.getKey().longValue();
            if (hasLimitPrice) {
                if (aggressorSide == OrderSide.BUY && bestPriceTicks > limitPriceTicks) {
                    break;
                }
                if (aggressorSide == OrderSide.SELL && bestPriceTicks < limitPriceTicks) {
                    break;
                }
            }

            PriceLevel priceLevel = bestLevelEntry.getValue();
            while (remainingVolume > 0L && !priceLevel.orders.isEmpty()) {
                Order restingOrder = priceLevel.orders.peekFirst();
                if (!restingOrder.isActive()) {
                    priceLevel.orders.pollFirst();
                    continue;
                }
                long fillQuantity = Math.min(remainingVolume, restingOrder.getRemainingVolume());
                restingOrder.fill(fillQuantity);
                remainingVolume -= fillQuantity;
                priceLevel.totalVolume -= fillQuantity;
                if (aggressorSide == OrderSide.BUY) {
                    totalAskVolume -= fillQuantity;
                } else {
                    totalBidVolume -= fillQuantity;
                }
                if (!restingOrder.isActive()) {
                    priceLevel.orders.pollFirst();
                    priceLevel.activeOrderCount--;
                }
                if (aggressorName.equals(restingOrder.getAgentName())) {
                    selfTradePreventedCount++;
                } else {
                    String buyerName = (aggressorSide == OrderSide.BUY) ? aggressorName : restingOrder.getAgentName();
                    String sellerName = (aggressorSide == OrderSide.SELL) ? aggressorName : restingOrder.getAgentName();
                    executions.add(new TradeExecution(
                            step, bestPriceTicks, ticksToPrice(bestPriceTicks), fillQuantity,
                            aggressorSide, buyerName, sellerName));
                }
            }

            if (priceLevel.totalVolume <= 0L) {
                opposingBook.remove(bestLevelEntry.getKey());
            }
        }

        return remainingVolume;
    }

    private void addRestingOrder(String agentName, OrderSide side, long priceTicks, long volume, long step) {
        Order order = new Order(nextOrderId++, agentName, side, priceTicks, volume, step);
        TreeMap<Long, PriceLevel> bookSide = (side == OrderSide.BUY) ? bidLevels : askLevels;
        Long priceKey = Long.valueOf(priceTicks);
        PriceLevel priceLevel = bookSide.get(priceKey);
        if (priceLevel == null) {
            priceLevel = new PriceLevel();
            bookSide.put(priceKey, priceLevel);
        }
        priceLevel.add(order);
        if (side == OrderSide.BUY) {
            totalBidVolume += volume;
        } else {
            totalAskVolume += volume;
        }
        if (!SEED_OWNER.equals(agentName)) {
            ordersByAgent.computeIfAbsent(agentName, key -> new ArrayDeque<>()).addLast(order);
        }
    }

    private void cancelRestingOrder(Order order) {
        long canceledVolume = order.getRemainingVolume();
        order.cancel();
        TreeMap<Long, PriceLevel> bookSide = (order.getSide() == OrderSide.BUY) ? bidLevels : askLevels;
        Long priceKey = Long.valueOf(order.getPriceTicks());
        PriceLevel priceLevel = bookSide.get(priceKey);
        if (priceLevel != null) {
            priceLevel.totalVolume -= canceledVolume;
            priceLevel.activeOrderCount--;
            if (priceLevel.totalVolume <= 0L || priceLevel.activeOrderCount <= 0) {
                bookSide.remove(priceKey);
            } else {
                priceLevel.compactIfNeeded();
            }
        }
        if (order.getSide() == OrderSide.BUY) {
            totalBidVolume = Math.max(0L, totalBidVolume - canceledVolume);
        } else {
            totalAskVolume = Math.max(0L, totalAskVolume - canceledVolume);
        }
    }
}
