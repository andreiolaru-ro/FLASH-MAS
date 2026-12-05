package test.templateTest;

import net.xqhs.flash.FlashBoot;

public class Boot
{
    public static void main(String[] args_)
    {
//        String args = "";
//        args += " -package testing -loader agent:composite";
//        args += " -template senzor [ -shard messaging -shard $extra ]";
//        args += " -node node1";
//        args += " -agent composite:AgentA -set senzor extra:EchoTesting -shard PingTest otherAgent:AgentB";
//        args += " -agent composite:AgentB -set senzor extra:PingBackTest";

        String args = "";
        args += " -package testing -loader agent:composite";
        args += " -template ping [ -agent composite:$name -shard messaging -shard EchoTesting -shard PingTest otherAgent:$other ]";
        args += " -template pong [ -agent composite:$name -shard messaging -shard EchoTesting -shard PingBackTest ]";
        args += " -node node1";
        args += " -set ping name:agentA other:agentB -set pong name:agentB";
        args += " -set ping name:agentC other:agentB -set pong name:agentD";

        FlashBoot.main(args.split(" "));
    }
}