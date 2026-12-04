package testing;

import net.xqhs.flash.core.agent.AgentWave;

/**
 * PingPong agent that sends one wave to multiple agents.
 */
public class AgentPingPongMulticast extends AgentPingPong {

    /**
     * Sends a ping wave to all configured destinations.
     */
    @Override
    protected void sendPing() {
        if (otherAgents == null || otherAgents.isEmpty()) {
            stop();
            return;
        }

        tick++;

        String content = "ping-no " + tick
                + (tick == pingLimit ? " last" : "");

        AgentWave wave = new AgentWave(content, otherAgents.get(0), "pong");

        for (int i = 1; i < otherAgents.size(); i++) {
            wave.addDestination(otherAgents.get(i), "pong");
        }

        wave.addSourceElementFirst("ping");
        wave.addSourceElementFirst(getName());

        lf("Sending multicast wave: ", wave);

        if (!send(wave)) {
            le("Message sending failed");
        }

        if (pingLimit >= 0 && tick >= pingLimit) {
            li("Ping limit reached, stopping agent.");
            stop();
        }
    }
}
