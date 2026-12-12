package abms.market.v1.agents;

import abms.market.v1.book.OrderSide;
import net.xqhs.flash.core.util.MultiTreeMap;

public class MeanReversionTraderAgent extends TraderAgent {
    private static final long serialVersionUID = 1L;

    private long orderVolume = 1L;
    private double emaDiscountFactor = 0.94;
    private double stdDevThresholdMultiplier = 2.0;
    private int stdDevWindowSize = 50;

    private boolean emaInitialized = false;
    private double exponentialMovingAverage = 0.0;
    private double[] priceWindow;
    private int windowIndex = 0;
    private int windowCount = 0;

    public MeanReversionTraderAgent() {
        super(0.40);
    }

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration)) {
            return false;
        }
        if (configuration != null) {
            if (configuration.containsKey("orderVolume")) {
                orderVolume = Long.parseLong(configuration.getAValue("orderVolume"));
            }
            if (configuration.containsKey("emaDiscountFactor")) {
                emaDiscountFactor = Double.parseDouble(configuration.getAValue("emaDiscountFactor"));
            }
            if (configuration.containsKey("stdDevThresholdMultiplier")) {
                stdDevThresholdMultiplier = Double.parseDouble(configuration.getAValue("stdDevThresholdMultiplier"));
            }
            if (configuration.containsKey("stdDevWindowSize")) {
                stdDevWindowSize = Math.max(2, Integer.parseInt(configuration.getAValue("stdDevWindowSize")));
            }
        }
        priceWindow = new double[stdDevWindowSize];
        return true;
    }

    @Override
    public void step() {
        if (marketContext == null) {
            return;
        }
        if (priceWindow == null) {
            priceWindow = new double[stdDevWindowSize];
        }
        double currentPrice = marketContext.getMidPrice();
        if (emaInitialized && windowCount >= 2 && random().nextDouble() < actionProbability) {
            double priceStdDev = computePriceStdDev();
            double minMeaningfulStdDev = 1e-9 * Math.max(1.0, Math.abs(currentPrice));
            if (priceStdDev > minMeaningfulStdDev) {
                long bestBidTicks = marketContext.getBestBidTicks();
                long bestAskTicks = marketContext.getBestAskTicks();
                double deviationThreshold = stdDevThresholdMultiplier * priceStdDev;
                if (currentPrice - exponentialMovingAverage >= deviationThreshold && bestAskTicks > 0L) {
                    long improvedAskTicks = (bestBidTicks > 0L && bestAskTicks - 1L > bestBidTicks)
                            ? (bestAskTicks - 1L)
                            : bestAskTicks;
                    submitLimitOrder(OrderSide.SELL, improvedAskTicks, orderVolume);
                } else if (exponentialMovingAverage - currentPrice >= deviationThreshold && bestBidTicks > 0L) {
                    long improvedBidTicks = (bestAskTicks > 0L && bestBidTicks + 1L < bestAskTicks)
                            ? (bestBidTicks + 1L)
                            : bestBidTicks;
                    submitLimitOrder(OrderSide.BUY, improvedBidTicks, orderVolume);
                }
            }
        }
        updateExponentialMovingAverageAndWindow(currentPrice);
    }

    private double computePriceStdDev() {
        double minPrice = priceWindow[0];
        double maxPrice = priceWindow[0];
        double meanPrice = 0.0;
        for (int index = 0; index < windowCount; index++) {
            double price = priceWindow[index];
            if (price < minPrice) {
                minPrice = price;
            }
            if (price > maxPrice) {
                maxPrice = price;
            }
            meanPrice += price;
        }
        if (maxPrice == minPrice) {
            return 0.0;
        }
        meanPrice /= windowCount;
        double squaredDeviationSum = 0.0;
        for (int index = 0; index < windowCount; index++) {
            double deviation = priceWindow[index] - meanPrice;
            squaredDeviationSum += deviation * deviation;
        }
        return Math.sqrt(squaredDeviationSum / windowCount);
    }

    private void updateExponentialMovingAverageAndWindow(double currentPrice) {
        if (!emaInitialized) {
            exponentialMovingAverage = currentPrice;
            emaInitialized = true;
        } else {
            exponentialMovingAverage = emaDiscountFactor * exponentialMovingAverage
                    + (1.0 - emaDiscountFactor) * currentPrice;
        }
        priceWindow[windowIndex] = currentPrice;
        if (windowCount < stdDevWindowSize) {
            windowCount++;
        }
        windowIndex = (windowIndex + 1) % stdDevWindowSize;
    }
}
