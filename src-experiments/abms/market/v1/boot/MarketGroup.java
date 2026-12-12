package abms.market.v1.boot;

import java.util.List;

import net.xqhs.flash.abms.EntityGroup;
import net.xqhs.flash.core.Entity;

public class MarketGroup extends EntityGroup {
    private static final long serialVersionUID = 1L;

    public MarketGroup(List<Entity<?>> entityList) {
        super(entityList);
    }

    @Override
    protected void display() {
    }
}
