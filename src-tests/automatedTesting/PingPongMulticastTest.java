package automatedTesting;

import net.xqhs.flash.core.deployment.Deployment;
import net.xqhs.flash.core.node.Node;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Tests multicast message delivery between four ping-pong agents.
 */
public class PingPongMulticastTest {

    private final ByteArrayOutputStream outContent = new ByteArrayOutputStream();
    private final PrintStream originalOut = System.out;
    private PrintStream testOut;

    @Before
    public void setUpStreams() {
        testOut = new PrintStream(outContent, true);
        System.setOut(testOut);
    }

    @After
    public void restoreStreams() {
        System.setOut(originalOut);
        testOut.close();
    }

    /**
     * Checks that both senders deliver their first ping to all recipients.
     */
    @Test
    public void testMulticastWithFourAgents() throws Exception {
        String configuration = "-package testing -node main keep:-1"
                + " -agent AgentA classpath:PingPongAgentMulticast"
                + " sendTo:AgentB sendTo:AgentC sendTo:AgentD ping-number:2"
                + " -agent AgentB classpath:PingPongAgentMulticast"
                + " sendTo:AgentA sendTo:AgentC sendTo:AgentD ping-number:2"
                + " -agent AgentC classpath:PingPongAgent"
                + " -agent AgentD classpath:PingPongAgent";

        List<Node> nodes = Deployment.get()
                .loadDeployment(Arrays.asList(configuration.split(" ")));

        try {
            assertEquals(1, nodes.size());

            for (Node node : nodes) {
                node.start();
            }

            String output = "";

            for (int i = 0; i < 100; i++) {
                Thread.sleep(50);
                output = getOutput();

                if (allMessagesReceived(output)) {
                    break;
                }
            }

            assertTrue(output.contains(
                    "destination-complete=[AgentB/pong, AgentC/pong, AgentD/pong]"));

            assertTrue(output.contains(
                    "destination-complete=[AgentA/pong, AgentC/pong, AgentD/pong]"));

            assertReceived(output, "AgentA", "AgentB");
            assertReceived(output, "AgentB", "AgentA");

            assertReceived(output, "AgentC", "AgentA");
            assertReceived(output, "AgentC", "AgentB");

            assertReceived(output, "AgentD", "AgentA");
            assertReceived(output, "AgentD", "AgentB");

        } finally {
            for (Node node : nodes) {
                if (node.isRunning()) {
                    node.stop();
                }
            }
        }
    }

    private String getOutput() {
        synchronized (testOut) {
            return outContent.toString();
        }
    }

    private boolean allMessagesReceived(String output) {
        return hasReceived(output, "AgentA", "AgentB")
                && hasReceived(output, "AgentB", "AgentA")
                && hasReceived(output, "AgentC", "AgentA")
                && hasReceived(output, "AgentC", "AgentB")
                && hasReceived(output, "AgentD", "AgentA")
                && hasReceived(output, "AgentD", "AgentB");
    }

    private boolean hasReceived(String output, String receiver, String sender) {
        for (String line : output.split("\n")) {
            int start = line.indexOf('[');
            int end = line.indexOf(']');

            if (start == -1 || end == -1) {
                continue;
            }

            String agent = line.substring(start + 1, end).trim();

            if (agent.equals(receiver)
                    && line.contains("received:")
                    && line.contains("content=[ping-no 1]")
                    && line.contains("source-element=[" + sender + ", ping]")) {
                return true;
            }
        }

        return false;
    }

    private void assertReceived(String output, String receiver, String sender) {
        assertTrue(receiver + " did not receive ping from " + sender,
                hasReceived(output, receiver, sender));
    }
}
