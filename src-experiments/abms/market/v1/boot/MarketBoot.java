package abms.market.v1.boot;

import org.json.simple.JSONObject;

import abms.common.BatchRunner;
import abms.common.JsonConfig;
import net.xqhs.util.logging.Logger.Level;

public class MarketBoot {
    public static final String DEFAULT_CONFIG_PATH = "resources/config/market/v1-baseline.json5";

    public static void main(String[] args) {
        String configPath = args.length > 0 ? args[0] : DEFAULT_CONFIG_PATH;
        final JsonConfig config = JsonConfig.load(configPath);
        final String scenarioName = config.getString("scenarioName", "market-v1");
        final int runs = config.getInt("runs", 1);
        final int steps = config.getInt("steps", 10000);
        final long baseSeed = config.getLong("baseSeed", 42L);
        Level logLevel = parseLogLevel(config.getString("logLevel", "ERROR"));

        System.out.println("Market v1 scenario: " + scenarioName + " (" + configPath + ")");
        System.out.println("Running " + runs + " run(s), " + steps + " step(s) each, baseSeed=" + baseSeed);

        BatchRunner.run(runs, logLevel,
                runIndex -> buildBootString(config, baseSeed + runIndex, steps),
                new MarketRunStats(scenarioName));
    }

    private static String buildBootString(JsonConfig config, long seed, int steps) {
        JSONObject marketParams = config.getObject("market");

        StringBuilder bootString = new StringBuilder();
        bootString.append(" -load_order simulation;executor;context;MarketGroup");
        bootString.append(" -package net.xqhs.flash.abms");
        bootString.append(" -package abms.market.v1.context");
        bootString.append(" -package abms.market.v1.agents");
        bootString.append(" -loader MarketGroup classpath:abms.market.v1.boot.MarketGroupLoader");
        bootString.append(" -node dummy -simulation sim classpath:Simulation");
        bootString.append(" -executor ShuffledStepWise:StepWise classpath:abms.market.v1.boot.ShuffledStepWiseExecutor steps:").append(steps);
        bootString.append(" -context AgentManagement:agentManagement");
        bootString.append(" -context Random:random seed:").append(seed);
        bootString.append(" -context Market:market");
        JsonConfig.appendCliParams(bootString, marketParams);
        bootString.append(" -MarketGroup g");

        for (JSONObject agentConfig : config.getObjectList("agents")) {
            String agentKind = JsonConfig.getString(agentConfig, "kind", "NoiseTrader");
            int agentCount = JsonConfig.getInt(agentConfig, "count", 0);
            JSONObject agentParams = (JSONObject) agentConfig.get("params");
            bootString.append(" -agent ").append(agentKind).append(" n:").append(agentCount);
            JsonConfig.appendCliParams(bootString, agentParams);
        }
        return bootString.toString();
    }

    private static Level parseLogLevel(String levelName) {
        try {
            return Level.valueOf(levelName.toUpperCase());
        } catch (IllegalArgumentException exception) {
            return Level.ERROR;
        }
    }
}
