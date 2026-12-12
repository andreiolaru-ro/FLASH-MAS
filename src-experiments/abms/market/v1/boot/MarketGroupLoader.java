package abms.market.v1.boot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import abms.market.v1.agents.TraderAgent;
import abms.market.v1.context.MarketContext;
import net.xqhs.flash.abms.AgentManagementContext;
import net.xqhs.flash.abms.EntityGroup.EntityGroupLoader;
import net.xqhs.flash.abms.RandomContext;
import net.xqhs.flash.abms.Simulation;
import net.xqhs.flash.abms.SimulationContext;
import net.xqhs.flash.core.DeploymentConfiguration;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.Entity.EntityProxy;
import net.xqhs.flash.core.Loader;
import net.xqhs.flash.core.deployment.Deployment;
import net.xqhs.flash.core.util.MultiTreeMap;

public class MarketGroupLoader extends EntityGroupLoader {

    private static final String AGENT_CATEGORY = "agent";

    @Override
    public boolean preload(MultiTreeMap configuration, List<EntityProxy<? extends Entity<?>>> context) {
        return true;
    }

    @Override
    public MarketGroup load(MultiTreeMap groupConfig, List<EntityProxy<? extends Entity<?>>> context,
                            List<MultiTreeMap> subordinateEntities) {
        if (context == null) {
            return null;
        }

        Simulation simulation = (Simulation) Loader.getClosestContext(context, Simulation.class);
        if (simulation == null) {
            return null;
        }

        RandomContext randomContext = null;
        AgentManagementContext agentManagementContext = null;
        MarketContext marketContext = null;
        for (SimulationContext simulationContext : simulation.getSimulationContexts()) {
            if (simulationContext instanceof RandomContext) {
                randomContext = (RandomContext) simulationContext;
            }
            if (simulationContext instanceof AgentManagementContext) {
                agentManagementContext = (AgentManagementContext) simulationContext;
            }
            if (simulationContext instanceof MarketContext) {
                marketContext = (MarketContext) simulationContext;
            }
        }

        if (marketContext != null && randomContext != null) {
            marketContext.addGeneralContext(randomContext.asContext());
        }

        List<MultiTreeMap> entityConfigs = new ArrayList<>();
        if (groupConfig.getTreeKeys().contains(AGENT_CATEGORY)) {
            MultiTreeMap agentTree = groupConfig.getATree(AGENT_CATEGORY);
            addEntityConfigs(agentTree, entityConfigs);
        }

        lp.lf("Loading [] market agents...", Integer.valueOf(entityConfigs.size()));
        List<Entity<?>> loadedEntities = Deployment.get().loadEntities(entityConfigs, lp, new ArrayList<>(context));

        for (Entity<?> entity : loadedEntities) {
            if (agentManagementContext != null) {
                entity.addGeneralContext(agentManagementContext.asContext());
            }
            if (randomContext != null) {
                entity.addGeneralContext(randomContext.asContext());
            }
            if (marketContext != null) {
                entity.addGeneralContext(marketContext.asContext());
                if (entity instanceof TraderAgent) {
                    marketContext.registerTrader((TraderAgent) entity);
                }
            }
            entity.addGeneralContext(simulation.asContext());
            simulation.registerEntity(AGENT_CATEGORY, entity, entity.getName());
        }

        MarketGroup marketGroup = new MarketGroup(loadedEntities);
        marketGroup.configure(groupConfig);
        return marketGroup;
    }

    @Override
    public MarketGroup load(MultiTreeMap groupConfig) {
        return load(groupConfig, null, null);
    }

    private static void addEntityConfigs(MultiTreeMap categoryTree, List<MultiTreeMap> entityConfigs) {
        for (String agentTypeName : categoryTree.getTreeKeys()) {
            MultiTreeMap typeConfig = categoryTree.getATree(agentTypeName);
            int agentCount = readInt(typeConfig, "n", 0);
            Map<String, String[]> perInstanceOverrides = new LinkedHashMap<>();
            for (String key : typeConfig.getSimpleNames()) {
                if (!key.endsWith("List") || key.length() <= 4) {
                    continue;
                }
                String baseKey = key.substring(0, key.length() - 4);
                String rawList = typeConfig.getAValue(key);
                if (rawList != null) {
                    perInstanceOverrides.put(baseKey, rawList.split("\\|", -1));
                }
            }
            for (int index = 0; index < agentCount; index++) {
                MultiTreeMap entityConfig = new MultiTreeMap();
                entityConfig.addSingleValue(DeploymentConfiguration.CATEGORY_ATTRIBUTE_NAME, AGENT_CATEGORY);
                String instanceId = agentTypeName.toLowerCase() + index;
                entityConfig.addOneValue(DeploymentConfiguration.NAME_ATTRIBUTE_NAME,
                        agentTypeName + DeploymentConfiguration.NAME_SEPARATOR + instanceId);
                for (String key : typeConfig.getSimpleNames()) {
                    if (key.startsWith("#") || "n".equals(key) || key.endsWith("List")
                            || DeploymentConfiguration.NAME_ATTRIBUTE_NAME.equals(key)
                            || "package".equals(key) || "in-context-of".equals(key)) {
                        continue;
                    }
                    if (perInstanceOverrides.containsKey(key)) {
                        continue;
                    }
                    entityConfig.addOneValue(key, typeConfig.getAValue(key));
                }
                for (Map.Entry<String, String[]> overrideEntry : perInstanceOverrides.entrySet()) {
                    String[] values = overrideEntry.getValue();
                    entityConfig.addOneValue(overrideEntry.getKey(), values[index % values.length]);
                }
                entityConfigs.add(entityConfig);
            }
        }
    }

    private static int readInt(MultiTreeMap configTree, String key, int fallback) {
        if (configTree == null || !configTree.containsKey(key)) {
            return fallback;
        }
        try {
            return Integer.parseInt(configTree.getAValue(key));
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }
}
