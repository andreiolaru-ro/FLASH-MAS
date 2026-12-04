package multicast.maria;

import net.xqhs.flash.FlashBoot;

/**
 * Runs a multicast ping-pong scenario with four agents.
 * AgentA and AgentB send messages to the other three agents.
 */
public class Boot {

    public static void main(String[] args) {
        String testArgs = "";

        testArgs += " -package testing";
        testArgs += " -node main";

        testArgs += " -agent AgentA classpath:AgentPingPongMulticast sendTo:AgentB sendTo:AgentC sendTo:AgentD";
        testArgs += " -agent AgentB classpath:AgentPingPongMulticast sendTo:AgentA sendTo:AgentC sendTo:AgentD";

        testArgs += " -agent AgentC classpath:AgentPingPong";
        testArgs += " -agent AgentD classpath:AgentPingPong";

        FlashBoot.main(testArgs.split(" "));
    }
}

