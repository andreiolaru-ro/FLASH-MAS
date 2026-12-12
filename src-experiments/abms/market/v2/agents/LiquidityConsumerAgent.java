package abms.market.v2.agents;

import abms.market.v2.book.OrderSide;
import net.xqhs.flash.core.util.MultiTreeMap;

public class LiquidityConsumerAgent extends TraderAgent {
    private static final long serialVersionUID = 1L;

    private long minInitialOrderVolume = 1L;
    private long maxInitialOrderVolume = 100000L;

    private boolean dayInitialized = false;
    private OrderSide assignedSide = OrderSide.BUY;
    private long remainingOrderVolume = 0L;

    public LiquidityConsumerAgent() {
        super(0.10);
    }

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration)) {
            return false;
        }
        if (configuration != null) {
            if (configuration.containsKey("minInitialOrderVolume")) {
                minInitialOrderVolume = Long.parseLong(configuration.getAValue("minInitialOrderVolume"));
            }
            if (configuration.containsKey("maxInitialOrderVolume")) {
                maxInitialOrderVolume = Long.parseLong(configuration.getAValue("maxInitialOrderVolume"));
            }
        }
        return true;
    }

    @Override
    public void step() {
        if (marketContext == null) {
            return;
        }
        if (!dayInitialized) {
            assignedSide = (random().nextDouble() < 0.5) ? OrderSide.BUY : OrderSide.SELL;
            long volumeRange = Math.max(1L, maxInitialOrderVolume - minInitialOrderVolume + 1L);
            remainingOrderVolume = minInitialOrderVolume + (long) (random().nextDouble() * volumeRange);
            dayInitialized = true;
        }
        if (remainingOrderVolume <= 0L) {
            return;
        }
        if (random().nextDouble() < actionProbability) {
            long oppositeBestAvailableVolume = (assignedSide == OrderSide.BUY)
                    ? marketContext.getBestAskVolume()
                    : marketContext.getBestBidVolume();
            if (oppositeBestAvailableVolume > 0L) {
                long periodOrderVolume = Math.min(remainingOrderVolume, oppositeBestAvailableVolume);
                submitMarketOrder(assignedSide, periodOrderVolume);
            }
        }
    }

    @Override
    public void onFill(OrderSide side, double executionPrice, long filledVolume) {
        super.onFill(side, executionPrice, filledVolume);
        remainingOrderVolume = Math.max(0L, remainingOrderVolume - filledVolume);
    }

    public long getRemainingOrderVolume() {
        return remainingOrderVolume;
    }

    public OrderSide getAssignedSide() {
        return assignedSide;
    }
}
