package multicast.maria;

import net.xqhs.flash.FlashBoot;

public class Boot {

    public static void main(String[] args) {
        String testArgs = "";

        testArgs += " -package testing";
        testArgs += " -node main";

        testArgs += " -agent AgentA classpath:PingPongAgentMulticast sendTo:AgentB sendTo:AgentC sendTo:AgentD";
        testArgs += " -agent AgentB classpath:PingPongAgentMulticast sendTo:AgentA sendTo:AgentC sendTo:AgentD";

        testArgs += " -agent AgentC classpath:PingPongAgent";
        testArgs += " -agent AgentD classpath:PingPongAgent";

        FlashBoot.main(testArgs.split(" "));
    }
}

