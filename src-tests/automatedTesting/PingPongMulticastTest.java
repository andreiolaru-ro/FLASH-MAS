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
 * Tests multicast ping delivery on a single node and across three WebSocket pylons.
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
                + " -agent AgentA classpath:AgentPingPongMulticast"
                + " sendTo:AgentB sendTo:AgentC sendTo:AgentD ping-number:2"
                + " -agent AgentB classpath:AgentPingPongMulticast"
                + " sendTo:AgentA sendTo:AgentC sendTo:AgentD ping-number:2"
                + " -agent AgentC classpath:AgentPingPong"
                + " -agent AgentD classpath:AgentPingPong";

        String[][] expectedMessages = {
                {"AgentA", "AgentB"},
                {"AgentB", "AgentA"},
                {"AgentC", "AgentA"},
                {"AgentC", "AgentB"},
                {"AgentD", "AgentA"},
                {"AgentD", "AgentB"},
        };

        String[] expectedDestinations = {
                "AgentB/pong, AgentC/pong, AgentD/pong",
                "AgentA/pong, AgentC/pong, AgentD/pong",
        };

        runMulticastTest(
                configuration,
                1,
                expectedMessages,
                expectedDestinations,
                100
        );
    }

    /**
     * Checks that AgentA and AgentF deliver their first ping to all configured
     * recipients across three WebSocket pylons.
     */
    @Test
    public void testMulticastWithThreePylons() throws Exception {
        String configuration = "-package testing"
                + " -node P1 keep:-1"
                + " -pylon webSocket:pylon1 serverPort:8886"
                + " -agent AgentD classpath:AgentPingPong"
                + " -agent AgentE classpath:AgentPingPong"

                + " -node P2 keep:-1"
                + " -pylon webSocket:pylon2 connectTo:ws://localhost:8886"
                + " -agent AgentA classpath:AgentPingPongMulticast"
                + " sendTo:AgentD sendTo:AgentE sendTo:AgentB sendTo:AgentC ping-number:2"
                + " -agent AgentB classpath:AgentPingPong"

                + " -node P3 keep:-1"
                + " -pylon webSocket:pylon3 connectTo:ws://localhost:8886"
                + " -agent AgentC classpath:AgentPingPong"
                + " -agent AgentF classpath:AgentPingPongMulticast"
                + " sendTo:AgentB sendTo:AgentE ping-number:2";

        String[][] expectedMessages = {
                {"AgentD", "AgentA"},
                {"AgentE", "AgentA"},
                {"AgentB", "AgentA"},
                {"AgentC", "AgentA"},
                {"AgentB", "AgentF"},
                {"AgentE", "AgentF"},
        };

        String[] expectedDestinations = {
                "AgentD/pong, AgentE/pong, AgentB/pong, AgentC/pong",
                "AgentB/pong, AgentE/pong"
        };
        runMulticastTest(
                configuration,
                3,
                expectedMessages,
                expectedDestinations,
                400
        );
    }

    private void runMulticastTest(
            String configuration,
            int expectedNodes,
            String[][] expectedMessages,
            String[] expectedDestinations,
            int maxWaitCycles) throws Exception {

        List<Node> nodes = Deployment.get()
                .loadDeployment(Arrays.asList(configuration.split(" ")));

        try {
            assertEquals(expectedNodes, nodes.size());

            for (Node node : nodes) {
                node.start();
            }

            String output = "";

            for (int i = 0; i < maxWaitCycles; i++) {
                Thread.sleep(50);
                output = getOutput();

                if (allMessagesReceived(output, expectedMessages)) {
                    break;
                }
            }

            for (String destination: expectedDestinations) {
                assertTrue(
                        "Missing multicast destinations: " + destination,
                        output.contains(
                                "destination-complete=[" + destination + "]"
                        )
                );
            }

            for (String[] message : expectedMessages) {
                assertReceived(output, message[0], message[1]);
            }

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

    private boolean allMessagesReceived(
            String output,
            String[][] expectedMessages) {

        for (String[] message : expectedMessages) {
            if (!hasReceived(output, message[0], message[1])) {
                return false;
            }
        }

        return true;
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
