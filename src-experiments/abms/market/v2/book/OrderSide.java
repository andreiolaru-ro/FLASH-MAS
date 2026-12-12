package abms.market.v2.book;

public enum OrderSide {
    BUY,
    SELL;

    public OrderSide opposite() {
        return this == BUY ? SELL : BUY;
    }

    public int sign() {
        return this == BUY ? 1 : -1;
    }
}
