package testing;

import net.xqhs.flash.core.agent.AgentWave;

public class PingPongAgentMulticast extends PingPongAgent {

    @Override
    protected void sendPing() {
        tick++;

        String content = "ping-no " + tick + (tick == pingLimit ? " last" : "");

        if (otherAgents == null || otherAgents.isEmpty()) {
            return;
        }

        AgentWave wave = new AgentWave(content, otherAgents.get(0), "pong");

        for (int i = 1; i < otherAgents.size(); i++) {
            wave.add(AgentWave.COMPLETE_DESTINATION, otherAgents.get(i) + "/pong");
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
