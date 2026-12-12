package abms.market.v2.agents;

import abms.market.v2.book.OrderSide;
import net.xqhs.flash.core.util.MultiTreeMap;

public class MomentumTraderAgent extends TraderAgent {
    private static final long serialVersionUID = 1L;

    private int rateOfChangeLag = 5;
    private double tradeEntryThreshold = 0.001;

    private double[] priceHistory;
    private int historyIndex = 0;
    private int historyCount = 0;
    private double rateOfChange = 0.0;
    private boolean rateOfChangeReady = false;

    public MomentumTraderAgent() {
        super(0.40);
    }

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration)) {
            return false;
        }
        if (configuration != null) {
            if (configuration.containsKey("rateOfChangeLag")) {
                rateOfChangeLag = Math.max(1, Integer.parseInt(configuration.getAValue("rateOfChangeLag")));
            }
            if (configuration.containsKey("tradeEntryThreshold")) {
                tradeEntryThreshold = Double.parseDouble(configuration.getAValue("tradeEntryThreshold"));
            }
        }
        priceHistory = new double[rateOfChangeLag + 1];
        return true;
    }

    @Override
    public void step() {
        if (marketContext == null) {
            return;
        }
        if (priceHistory == null) {
            priceHistory = new double[rateOfChangeLag + 1];
        }
        double currentPrice = marketContext.getMidPrice();
        if (rateOfChangeReady && random().nextDouble() < actionProbability) {
            double agentWealth = Math.max(0.0, getWealth(currentPrice));
            long desiredOrderVolume = Math.round(Math.abs(rateOfChange) * agentWealth);
            if (desiredOrderVolume > 0L) {
                if (rateOfChange >= tradeEntryThreshold) {
                    double priceDenominator = Math.max(currentPrice, marketContext.getTickSize());
                    long maxAffordableVolume = (long) Math.floor(Math.max(0.0, cashBalance) / priceDenominator);
                    long orderVolume = Math.min(desiredOrderVolume, maxAffordableVolume);
                    if (orderVolume > 0L) {
                        submitMarketOrder(OrderSide.BUY, orderVolume);
                    }
                } else if (rateOfChange <= -tradeEntryThreshold) {
                    submitMarketOrder(OrderSide.SELL, desiredOrderVolume);
                }
            }
        }
        updateRateOfChange(currentPrice);
    }

    private void updateRateOfChange(double currentPrice) {
        int historyCapacity = rateOfChangeLag + 1;
        priceHistory[historyIndex] = currentPrice;
        if (historyCount < historyCapacity) {
            historyCount++;
        }
        if (historyCount == historyCapacity) {
            int laggedIndex = (historyIndex + 1) % historyCapacity;
            double laggedPrice = priceHistory[laggedIndex];
            rateOfChange = (laggedPrice > 0.0) ? ((currentPrice - laggedPrice) / laggedPrice) : 0.0;
            rateOfChangeReady = true;
        }
        historyIndex = (historyIndex + 1) % historyCapacity;
    }
}
