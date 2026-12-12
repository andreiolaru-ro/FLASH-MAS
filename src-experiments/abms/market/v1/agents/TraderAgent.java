package abms.market.v1.agents;

import java.util.Random;

import abms.market.v1.book.OrderSide;
import abms.market.v1.context.MarketContext;
import net.xqhs.flash.abms.RandomContext;
import net.xqhs.flash.abms.Simulation;
import net.xqhs.flash.abms.SteppableEntity;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.agent.AgentEvent;
import net.xqhs.flash.core.agent.BaseAgent;
import net.xqhs.flash.core.shard.AgentShard;
import net.xqhs.flash.core.shard.AgentShardDesignation;
import net.xqhs.flash.core.shard.ShardContainer;
import net.xqhs.flash.core.support.Pylon;
import net.xqhs.flash.core.util.MultiTreeMap;

public abstract class TraderAgent extends BaseAgent implements SteppableEntity, ShardContainer {
    private static final long serialVersionUID = 1L;

    protected Simulation simulation;
    protected MarketContext marketContext;
    protected RandomContext randomContext;
    protected Random randomGenerator;

    protected double actionProbability;
    protected double initialWealth = 1_000_000.0;
    protected double cashBalance = 1_000_000.0;
    protected long inventory = 0L;

    protected long ordersSubmitted = 0L;
    protected long cancelsSubmitted = 0L;
    protected long tradesExecuted = 0L;

    protected TraderAgent(double defaultActionProbability) {
        this.actionProbability = defaultActionProbability;
    }

    @Override
    public boolean configure(MultiTreeMap configuration) {
        if (!super.configure(configuration)) {
            return false;
        }
        if (configuration != null) {
            if (configuration.containsKey("actionProbability")) {
                actionProbability = Double.parseDouble(configuration.getAValue("actionProbability"));
            }
            if (configuration.containsKey("initialWealth")) {
                initialWealth = Double.parseDouble(configuration.getAValue("initialWealth"));
                cashBalance = initialWealth;
            }
        }
        return true;
    }

    @Override
    public boolean addGeneralContext(EntityProxy<? extends Entity<?>> context) {
        if (context instanceof Simulation) {
            simulation = (Simulation) context;
        }
        if (context instanceof MarketContext) {
            marketContext = (MarketContext) context;
        }
        if (context instanceof RandomContext) {
            randomContext = (RandomContext) context;
        }
        return super.addGeneralContext(context);
    }

    protected Random random() {
        if (randomGenerator == null) {
            randomGenerator = (randomContext != null) ? randomContext.forEntity(getName()) : new Random();
        }
        return randomGenerator;
    }

    protected long submitLimitOrder(OrderSide side, long priceTicks, long volume) {
        if (marketContext == null || volume <= 0L || priceTicks < 1L) {
            return 0L;
        }
        ordersSubmitted++;
        return marketContext.executeLimitOrder(getName(), side, priceTicks, volume);
    }

    protected long submitMarketOrder(OrderSide side, long volume) {
        if (marketContext == null || volume <= 0L) {
            return 0L;
        }
        ordersSubmitted++;
        return marketContext.executeMarketOrder(getName(), side, volume);
    }

    protected void cancelAllOrders() {
        if (marketContext == null) {
            return;
        }
        cancelsSubmitted++;
        marketContext.executeCancelAll(getName());
    }

    protected void cancelOldestOrder() {
        if (marketContext == null) {
            return;
        }
        cancelsSubmitted++;
        marketContext.executeCancelOldest(getName());
    }

    public void onFill(OrderSide side, double executionPrice, long filledVolume) {
        if (side == OrderSide.BUY) {
            cashBalance -= executionPrice * filledVolume;
            inventory += filledVolume;
        } else {
            cashBalance += executionPrice * filledVolume;
            inventory -= filledVolume;
        }
        tradesExecuted++;
    }

    public double getInitialWealth() {
        return initialWealth;
    }

    public long getInventory() {
        return inventory;
    }

    public double getWealth(double midPrice) {
        return cashBalance + inventory * midPrice;
    }

    public double getProfitAndLoss(double midPrice) {
        return getWealth(midPrice) - initialWealth;
    }

    public long getOrdersSubmitted() {
        return ordersSubmitted;
    }

    public long getCancelsSubmitted() {
        return cancelsSubmitted;
    }

    public long getTradesExecuted() {
        return tradesExecuted;
    }

    @Override
    public String getEntityName() {
        return getName();
    }

    @Override
    public boolean postAgentEvent(AgentEvent event) {
        return false;
    }

    @Override
    public AgentShard getAgentShard(AgentShardDesignation designation) {
        throw new UnsupportedOperationException();
    }

    @SuppressWarnings("unchecked")
    @Override
    public <C extends Entity<Pylon>> EntityProxy<C> asContext() {
        return (EntityProxy<C>) this;
    }
}
