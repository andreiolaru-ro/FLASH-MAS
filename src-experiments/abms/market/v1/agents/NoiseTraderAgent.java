package abms.market.v1.agents;

import abms.market.v1.book.OrderSide;
import net.xqhs.flash.core.util.MultiTreeMap;

public class NoiseTraderAgent extends TraderAgent {
    private static final long serialVersionUID = 1L;

    private double buyOrSellProbability = 0.5;
    private double marketOrderProbability = 0.03;
    private double limitOrderProbability = 0.54;
    private double cancelOrderProbability = 0.43;
    private double marketOrderSizeMean = 7.0;
    private double marketOrderSizeStdDev = 0.1;
    private double limitOrderSizeMean = 8.0;
    private double limitOrderSizeStdDev = 0.7;
    private double offSpreadMinRelativePrice = 0.005;
    private double offSpreadPowerLawExponent = 2.72;
    private double crossingLimitOrderProbability = 0.003;
    private double insideSpreadLimitOrderProbability = 0.098;
    private double spreadLimitOrderProbability = 0.173;
    private double offSpreadLimitOrderProbability = 0.726;

    public NoiseTraderAgent() {
        super(0.75);
    }

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration)) {
            return false;
        }
        if (configuration != null) {
            if (configuration.containsKey("buyOrSellProbability")) {
                buyOrSellProbability = Double.parseDouble(configuration.getAValue("buyOrSellProbability"));
            }
            if (configuration.containsKey("marketOrderProbability")) {
                marketOrderProbability = Double.parseDouble(configuration.getAValue("marketOrderProbability"));
            }
            if (configuration.containsKey("limitOrderProbability")) {
                limitOrderProbability = Double.parseDouble(configuration.getAValue("limitOrderProbability"));
            }
            if (configuration.containsKey("cancelOrderProbability")) {
                cancelOrderProbability = Double.parseDouble(configuration.getAValue("cancelOrderProbability"));
            }
            if (configuration.containsKey("marketOrderSizeMean")) {
                marketOrderSizeMean = Double.parseDouble(configuration.getAValue("marketOrderSizeMean"));
            }
            if (configuration.containsKey("marketOrderSizeStdDev")) {
                marketOrderSizeStdDev = Double.parseDouble(configuration.getAValue("marketOrderSizeStdDev"));
            }
            if (configuration.containsKey("limitOrderSizeMean")) {
                limitOrderSizeMean = Double.parseDouble(configuration.getAValue("limitOrderSizeMean"));
            }
            if (configuration.containsKey("limitOrderSizeStdDev")) {
                limitOrderSizeStdDev = Double.parseDouble(configuration.getAValue("limitOrderSizeStdDev"));
            }
            if (configuration.containsKey("offSpreadMinRelativePrice")) {
                offSpreadMinRelativePrice = Double.parseDouble(configuration.getAValue("offSpreadMinRelativePrice"));
            }
            if (configuration.containsKey("offSpreadPowerLawExponent")) {
                offSpreadPowerLawExponent = Double.parseDouble(configuration.getAValue("offSpreadPowerLawExponent"));
            }
            if (configuration.containsKey("crossingLimitOrderProbability")) {
                crossingLimitOrderProbability = Double.parseDouble(configuration.getAValue("crossingLimitOrderProbability"));
            }
            if (configuration.containsKey("insideSpreadLimitOrderProbability")) {
                insideSpreadLimitOrderProbability = Double.parseDouble(configuration.getAValue("insideSpreadLimitOrderProbability"));
            }
            if (configuration.containsKey("spreadLimitOrderProbability")) {
                spreadLimitOrderProbability = Double.parseDouble(configuration.getAValue("spreadLimitOrderProbability"));
            }
            if (configuration.containsKey("offSpreadLimitOrderProbability")) {
                offSpreadLimitOrderProbability = Double.parseDouble(configuration.getAValue("offSpreadLimitOrderProbability"));
            }
        }
        return true;
    }

    @Override
    public void step() {
        if (marketContext == null || random().nextDouble() >= actionProbability) {
            return;
        }
        if (!marketContext.hasBids()) {
            long replacementBidTicks = marketContext.hasAsks()
                    ? Math.max(1L, marketContext.getBestAskTicks() - 1L)
                    : Math.max(1L, marketContext.priceToTicks(marketContext.getMidPrice()) - 1L);
            submitLimitOrder(OrderSide.BUY, replacementBidTicks, sampleLogNormalVolume(limitOrderSizeMean, limitOrderSizeStdDev));
            return;
        }
        if (!marketContext.hasAsks()) {
            long replacementAskTicks = marketContext.hasBids()
                    ? (marketContext.getBestBidTicks() + 1L)
                    : (marketContext.priceToTicks(marketContext.getMidPrice()) + 1L);
            submitLimitOrder(OrderSide.SELL, replacementAskTicks, sampleLogNormalVolume(limitOrderSizeMean, limitOrderSizeStdDev));
            return;
        }

        OrderSide side = (random().nextDouble() < buyOrSellProbability) ? OrderSide.BUY : OrderSide.SELL;
        double actionRoll = random().nextDouble();
        double actionProbabilitySum = marketOrderProbability + limitOrderProbability + cancelOrderProbability;
        double normalizedMarketProb = (actionProbabilitySum > 0.0) ? (marketOrderProbability / actionProbabilitySum) : 0.0;
        double normalizedLimitProb = (actionProbabilitySum > 0.0) ? (limitOrderProbability / actionProbabilitySum) : 0.0;

        if (actionRoll < normalizedMarketProb) {
            long orderVolume = sampleLogNormalVolume(marketOrderSizeMean, marketOrderSizeStdDev);
            long opposingSideTotalVolume = (side == OrderSide.BUY)
                    ? marketContext.getTotalAskVolume()
                    : marketContext.getTotalBidVolume();
            long maxAllowedMarketVolume = opposingSideTotalVolume / 2L;
            if (maxAllowedMarketVolume > 0L) {
                submitMarketOrder(side, Math.min(orderVolume, maxAllowedMarketVolume));
            }
        } else if (actionRoll < normalizedMarketProb + normalizedLimitProb) {
            submitNoiseLimitOrder(side);
        } else {
            cancelOldestOrder();
        }
    }

    private void submitNoiseLimitOrder(OrderSide side) {
        long orderVolume = sampleLogNormalVolume(limitOrderSizeMean, limitOrderSizeStdDev);
        long bestBidTicks = marketContext.getBestBidTicks();
        long bestAskTicks = marketContext.getBestAskTicks();

        double limitTypeProbabilitySum = crossingLimitOrderProbability
                + insideSpreadLimitOrderProbability
                + spreadLimitOrderProbability
                + offSpreadLimitOrderProbability;
        double normalizedCrossingProb = (limitTypeProbabilitySum > 0.0)
                ? (crossingLimitOrderProbability / limitTypeProbabilitySum) : 0.0;
        double normalizedInsideSpreadProb = (limitTypeProbabilitySum > 0.0)
                ? (insideSpreadLimitOrderProbability / limitTypeProbabilitySum) : 0.0;
        double normalizedSpreadProb = (limitTypeProbabilitySum > 0.0)
                ? (spreadLimitOrderProbability / limitTypeProbabilitySum) : 0.0;
        double limitTypeRoll = random().nextDouble();

        long targetPriceTicks;
        if (limitTypeRoll < normalizedCrossingProb) {
            targetPriceTicks = (side == OrderSide.BUY) ? bestAskTicks : bestBidTicks;
        } else if (limitTypeRoll < normalizedCrossingProb + normalizedInsideSpreadProb) {
            if (bestAskTicks - bestBidTicks > 1L) {
                long insideSpreadTickSpan = bestAskTicks - bestBidTicks - 1L;
                targetPriceTicks = bestBidTicks + 1L + (long) (random().nextDouble() * insideSpreadTickSpan);
            } else {
                targetPriceTicks = (side == OrderSide.BUY) ? bestBidTicks : bestAskTicks;
            }
        } else if (limitTypeRoll < normalizedCrossingProb + normalizedInsideSpreadProb + normalizedSpreadProb) {
            targetPriceTicks = (side == OrderSide.BUY) ? bestBidTicks : bestAskTicks;
        } else {
            double uniformDraw = Math.min(0.999999, random().nextDouble());
            double powerLawExponent = -1.0 / Math.max(1e-6, offSpreadPowerLawExponent - 1.0);
            double relativePriceOffset = Math.min(0.5, offSpreadMinRelativePrice * Math.pow(1.0 - uniformDraw, powerLawExponent));
            if (side == OrderSide.BUY) {
                double targetPrice = marketContext.ticksToPrice(bestBidTicks) * (1.0 - relativePriceOffset);
                targetPriceTicks = Math.max(1L, Math.min(bestBidTicks - 1L, marketContext.priceToTicks(targetPrice)));
            } else {
                double targetPrice = marketContext.ticksToPrice(bestAskTicks) * (1.0 + relativePriceOffset);
                targetPriceTicks = Math.max(bestAskTicks + 1L, marketContext.priceToTicks(targetPrice));
            }
        }
        submitLimitOrder(side, targetPriceTicks, orderVolume);
    }

    private long sampleLogNormalVolume(double logMean, double logStdDev) {
        double standardNormalDraw = random().nextGaussian();
        return Math.max(1L, Math.round(Math.exp(logMean + logStdDev * standardNormalDraw)));
    }
}
