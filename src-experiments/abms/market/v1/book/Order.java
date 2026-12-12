package abms.market.v1.book;

public class Order {
    private final long orderId;
    private final String agentName;
    private final OrderSide side;
    private final long priceTicks;
    private final long initialVolume;
    private long remainingVolume;
    private final long timestampStep;
    private boolean active;

    public Order(long orderId, String agentName, OrderSide side, long priceTicks, long volume, long timestampStep) {
        this.orderId = orderId;
        this.agentName = agentName;
        this.side = side;
        this.priceTicks = priceTicks;
        this.initialVolume = volume;
        this.remainingVolume = volume;
        this.timestampStep = timestampStep;
        this.active = true;
    }

    public long getOrderId() {
        return orderId;
    }

    public String getAgentName() {
        return agentName;
    }

    public OrderSide getSide() {
        return side;
    }

    public long getPriceTicks() {
        return priceTicks;
    }

    public long getInitialVolume() {
        return initialVolume;
    }

    public long getRemainingVolume() {
        return remainingVolume;
    }

    public long getTimestampStep() {
        return timestampStep;
    }

    public boolean isActive() {
        return active;
    }

    public void fill(long fillQuantity) {
        remainingVolume -= fillQuantity;
        if (remainingVolume <= 0L) {
            remainingVolume = 0L;
            active = false;
        }
    }

    public void cancel() {
        remainingVolume = 0L;
        active = false;
    }
}
