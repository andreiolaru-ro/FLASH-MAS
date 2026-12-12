package abms.market.v2.agents;

import java.util.Random;

import abms.market.v2.book.OrderSide;
import abms.market.v2.context.MarketContext;
import abms.market.v2.context.MarketContext.MarketActionData;
import net.xqhs.flash.abms.RandomContext;
import net.xqhs.flash.abms.Simulation;
import net.xqhs.flash.abms.SimulationContext.ActionRecord;
import net.xqhs.flash.abms.SimulationContext.BaseContext.BaseActionData;
import net.xqhs.flash.abms.SteppableEntity;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.agent.AgentEvent;
import net.xqhs.flash.core.agent.BaseAgent;
import net.xqhs.flash.core.shard.AgentShard;
import net.xqhs.flash.core.shard.AgentShardDesignation;
import net.xqhs.flash.core.shard.ShardContainer;
import net.xqhs.flash.core.support.Pylon;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.core.util.MultiValueMap;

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

    protected void submitLimitOrder(OrderSide side, long priceTicks, long volume) {
        if (marketContext == null || volume <= 0L || priceTicks < 1L) {
            return;
        }
        MultiValueMap actionData = new MultiValueMap();
        actionData.add(BaseActionData.ACTION.s(), MarketActionData.SUBMIT_LIMIT.s());
        actionData.add(MarketActionData.SIDE.s(), side.name());
        actionData.add(MarketActionData.PRICE_TICKS.s(), Long.toString(priceTicks));
        actionData.add(MarketActionData.VOLUME.s(), Long.toString(volume));
        marketContext.addPendingAction(new ActionRecord(asContext(), actionData));
        ordersSubmitted++;
    }

    protected void submitMarketOrder(OrderSide side, long volume) {
        if (marketContext == null || volume <= 0L) {
            return;
        }
        MultiValueMap actionData = new MultiValueMap();
        actionData.add(BaseActionData.ACTION.s(), MarketActionData.SUBMIT_MARKET.s());
        actionData.add(MarketActionData.SIDE.s(), side.name());
        actionData.add(MarketActionData.VOLUME.s(), Long.toString(volume));
        marketContext.addPendingAction(new ActionRecord(asContext(), actionData));
        ordersSubmitted++;
    }

    protected void cancelAllOrders() {
        if (marketContext == null) {
            return;
        }
        MultiValueMap actionData = new MultiValueMap();
        actionData.add(BaseActionData.ACTION.s(), MarketActionData.CANCEL_ALL.s());
        marketContext.addPendingAction(new ActionRecord(asContext(), actionData));
        cancelsSubmitted++;
    }

    protected void cancelOldestOrder() {
        if (marketContext == null) {
            return;
        }
        MultiValueMap actionData = new MultiValueMap();
        actionData.add(BaseActionData.ACTION.s(), MarketActionData.CANCEL_OLDEST.s());
        marketContext.addPendingAction(new ActionRecord(asContext(), actionData));
        cancelsSubmitted++;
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
