package abms.market.v2.agents;

import abms.market.v2.book.OrderSide;
import net.xqhs.flash.core.util.MultiTreeMap;

public class MarketMakerAgent extends TraderAgent {
    private static final long serialVersionUID = 1L;

    private long minOrderVolume = 1L;
    private long maxOrderVolume = 200000L;
    private long oppositeSideVolume = 1L;
    private int rollingMeanPeriod = 50;

    private double[] orderSignWindow;
    private int windowIndex = 0;
    private int windowCount = 0;
    private double windowSum = 0.0;
    private double predictedOrderSign = 0.0;

    public MarketMakerAgent() {
        super(0.10);
    }

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration)) {
            return false;
        }
        if (configuration != null) {
            if (configuration.containsKey("minOrderVolume")) {
                minOrderVolume = Long.parseLong(configuration.getAValue("minOrderVolume"));
            }
            if (configuration.containsKey("maxOrderVolume")) {
                maxOrderVolume = Long.parseLong(configuration.getAValue("maxOrderVolume"));
            }
            if (configuration.containsKey("oppositeSideVolume")) {
                oppositeSideVolume = Long.parseLong(configuration.getAValue("oppositeSideVolume"));
            }
            if (configuration.containsKey("rollingMeanPeriod")) {
                rollingMeanPeriod = Math.max(1, Integer.parseInt(configuration.getAValue("rollingMeanPeriod")));
            }
        }
        orderSignWindow = new double[rollingMeanPeriod];
        return true;
    }

    @Override
    public void step() {
        if (marketContext == null) {
            return;
        }
        if (orderSignWindow == null) {
            orderSignWindow = new double[rollingMeanPeriod];
        }
        if (random().nextDouble() < actionProbability) {
            cancelAllOrders();
            long midPriceTicks = marketContext.priceToTicks(marketContext.getMidPrice());
            long bestBidTicks = marketContext.hasBids() ? marketContext.getBestBidTicks() : Math.max(1L, midPriceTicks - 1L);
            long bestAskTicks = marketContext.hasAsks() ? marketContext.getBestAskTicks() : (bestBidTicks + 2L);
            long volumeRange = Math.max(1L, maxOrderVolume - minOrderVolume + 1L);
            long randomOrderVolume = minOrderVolume + (long) (random().nextDouble() * volumeRange);
            boolean predictsNextOrderIsBuy = (predictedOrderSign > 0.0)
                    || (predictedOrderSign == 0.0 && random().nextBoolean());
            if (predictsNextOrderIsBuy) {
                submitLimitOrder(OrderSide.SELL, bestAskTicks, randomOrderVolume);
                submitLimitOrder(OrderSide.BUY, bestBidTicks, oppositeSideVolume);
            } else {
                submitLimitOrder(OrderSide.BUY, bestBidTicks, randomOrderVolume);
                submitLimitOrder(OrderSide.SELL, bestAskTicks, oppositeSideVolume);
            }
        }
        updateOrderSignPrediction(marketContext.getLastStepOrderSign());
    }

    private void updateOrderSignPrediction(double lastStepOrderSign) {
        if (windowCount == rollingMeanPeriod) {
            windowSum -= orderSignWindow[windowIndex];
        } else {
            windowCount++;
        }
        orderSignWindow[windowIndex] = lastStepOrderSign;
        windowSum += lastStepOrderSign;
        windowIndex = (windowIndex + 1) % rollingMeanPeriod;
        predictedOrderSign = windowSum / windowCount;
    }
}
