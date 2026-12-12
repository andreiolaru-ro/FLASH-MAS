package abms.market.v1.book;

public class TradeExecution {
    private final long step;
    private final long priceTicks;
    private final double price;
    private final long volume;
    private final OrderSide aggressorSide;
    private final String buyerName;
    private final String sellerName;

    public TradeExecution(long step, long priceTicks, double price, long volume,
                          OrderSide aggressorSide, String buyerName, String sellerName) {
        this.step = step;
        this.priceTicks = priceTicks;
        this.price = price;
        this.volume = volume;
        this.aggressorSide = aggressorSide;
        this.buyerName = buyerName;
        this.sellerName = sellerName;
    }

    public long getStep() {
        return step;
    }

    public long getPriceTicks() {
        return priceTicks;
    }

    public double getPrice() {
        return price;
    }

    public long getVolume() {
        return volume;
    }

    public OrderSide getAggressorSide() {
        return aggressorSide;
    }

    public String getBuyerName() {
        return buyerName;
    }

    public String getSellerName() {
        return sellerName;
    }
}
