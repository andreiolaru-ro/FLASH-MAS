package test.compositeMobility;

import java.util.Arrays;

import net.xqhs.flash.core.deployment.Deployment;
import testing.ManualTest;
import testing.TestCase;

/**
 * Tests the mobility of a composite agent between two nodes.
 * <p>
 * The two nodes can be started together, in the same process, or separately, on different machines.
 *
 * @author Andrei Olaru
 */
public class Boot extends ManualTest {

	/**
	 * Tested functionality.
	 */
	public static final String	FUNCTIONALITY	= "MOBILITY";

	/**
	 * Start node A, which hosts the WebSocket server and the mobile agent.
	 */
	static final int			NODE_A			= 1 << 0;
	/**
	 * Start node B, which connects to node A.
	 */
	static final int			NODE_B			= 1 << 1;
	/**
	 * If set, the mobile agent pings the other two agents. If not set, another agent pings the mobile agent.
	 */
	static final int			MOBILE_PINGS	= 1 << 2;
	/**
	 * If set, the nodes run on different machines, using {@link #MAIN_IP} and {@link #MAIN_PORT}.
	 */
	static final int			DISTRIBUTED		= 1 << 3;

	/**
	 * Port for the WebSocket server, when both nodes run in the same process.
	 */
	static final int			LOCAL_PORT		= 8988;
	/**
	 * The IP address of node A, when the nodes run on different machines.
	 */
	static final String			MAIN_IP			= "192.168.100.3";
	/**
	 * The port of node A, when the nodes run on different machines.
	 */
	static final int			MAIN_PORT		= 8886;

	/**
	 * The mobility scenario. The mask decides which nodes are started and which agent pings.
	 */
	@TestCase(name = "local", mask = NODE_A | NODE_B | MOBILE_PINGS, isDefault = true,
			description = "both nodes in the same process; the mobile agent pings the others")
	@TestCase(name = "localPinged", mask = NODE_A | NODE_B,
			description = "both nodes in the same process; another agent pings the mobile agent")
	@TestCase(name = "nodeA", mask = NODE_A | MOBILE_PINGS | DISTRIBUTED,
			description = "only node A, for running on a different machine than node B")
	@TestCase(name = "nodeB", mask = NODE_B | MOBILE_PINGS | DISTRIBUTED,
			description = "only node B, which connects to node A at MAIN_IP")
	void mobility() {
		String host = has(DISTRIBUTED) ? MAIN_IP : "localhost";
		int port = has(DISTRIBUTED) ? MAIN_PORT : LOCAL_PORT;

		a("-package testing test.compositeMobility -loader agent:composite -loader agent:mobileComposite");

		if(has(NODE_A)) {
			a("-node nodeA -pylon webSocket:pylonA serverPort:" + port);
			a("-agent mobileComposite:agentA1 -shard messaging -shard EchoTesting -shard MobilityTest to:nodeB time:5000");
			aif(MOBILE_PINGS, "-shard PingTest every:500 n:10 otherAgent:agentB1 otherAgent:agentA2");
			aif(!has(MOBILE_PINGS), "-shard PingBackTest");
			a("-agent agentA2 -shard messaging -shard EchoTesting -shard PingBackTest");
		}

		if(has(NODE_B)) {
			a("-node nodeB -pylon webSocket:pylonB connectTo:ws://" + host + ":" + port);
			a("-agent agentB1 -shard messaging -shard EchoTesting");
			aif(MOBILE_PINGS, "-shard PingBackTest");
			aif(!has(MOBILE_PINGS), "-shard PingTest otherAgent:agentA1 otherAgent:agentA2 n:10");
		}
	}

	/**
	 * Starts the nodes directly, using {@link Deployment}.
	 */
	@Override
	protected void start(String[] args) {
		new Deployment().loadDeployment(Arrays.asList(args)).forEach(node -> node.start());
	}

	/**
	 * Main method.
	 *
	 * @param args
	 *            - <code>case:name</code> to choose the test case.
	 */
	public static void main(String[] args) {
		run(Boot.class, args);
	}
}