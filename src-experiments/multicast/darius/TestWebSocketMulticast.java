/*******************************************************************************
 * Copyright (C) 2021 Andrei Olaru.
 *
 * This file is part of Flash-MAS. The CONTRIBUTORS.md file lists people who have been previously involved with this project.
 *
 * Flash-MAS is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or any later version.
 *
 * Flash-MAS is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with Flash-MAS.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package multicast.darius;

import net.xqhs.flash.core.DeploymentConfiguration;
import net.xqhs.flash.core.Entity;
import net.xqhs.flash.core.agent.Agent;
import net.xqhs.flash.core.agent.AgentEvent;
import net.xqhs.flash.core.agent.AgentWave;
import net.xqhs.flash.core.node.Node;
import net.xqhs.flash.core.shard.AgentShard;
import net.xqhs.flash.core.shard.AgentShardDesignation;
import net.xqhs.flash.core.shard.ShardContainer;
import net.xqhs.flash.core.support.AbstractMessagingShard;
import net.xqhs.flash.core.support.MessagingPylonProxy;
import net.xqhs.flash.core.support.Pylon;
import net.xqhs.flash.core.util.MultiTreeMap;
import net.xqhs.flash.webSocket.WebSocketMessagingShard;
import net.xqhs.flash.webSocket.WebSocketPylon;

/**
 * Manual multicast demonstration over WebSocket pylons.
 * <p>
 * The deployment has three WebSocket clients: client 1 hosts D and Sender,
 * client 2 hosts A and B, and client 5 hosts C and E. Sender constructs one
 * wave addressed to A, B, C, D and E. The expected output contains exactly
 * one {@code RECEIVED} line for each of those five agents.
 */
public class TestWebSocketMulticast {
	/** Port reserved for this manual experiment. */
	private static final int SERVER_PORT = 8890;

	/**
	 * Minimal agent which registers a WebSocket messaging shard and prints every
	 * received wave. It is intentionally based on the AgentTest class from
	 * {@code test.webSocketDeployment.BootSimple}.
	 */
	private static class ReceiverAgent implements Agent {
		private final String name;
		private AbstractMessagingShard messagingShard;
		private MessagingPylonProxy pylon;

		ReceiverAgent(String name) {
			this.name = name;
		}

		@Override
		public boolean start() {
			messagingShard.signalAgentEvent(new AgentEvent(AgentEvent.AgentEventType.AGENT_START));
			return true;
		}

		@Override
		public boolean stop() {
			return true;
		}

		@Override
		public boolean isRunning() {
			return true;
		}

		@Override
		public String getName() {
			return name;
		}

		@Override
		public boolean addContext(EntityProxy<Pylon> context) {
			pylon = (MessagingPylonProxy) context;
			if(messagingShard != null)
				messagingShard.addGeneralContext(pylon);
			return true;
		}

		@Override
		public boolean addGeneralContext(EntityProxy<? extends Entity<?>> context) {
			return true;
		}

		@Override
		public boolean removeGeneralContext(EntityProxy<? extends Entity<?>> context) {
			return false;
		}

		@Override
		public boolean removeContext(EntityProxy<Pylon> context) {
			pylon = null;
			return true;
		}

		@Override
		public <C extends Entity<Pylon>> EntityProxy<C> asContext() {
			return null;
		}

		void addMessagingShard(AbstractMessagingShard shard) {
			messagingShard = shard;
			shard.addContext(new ShardContainer() {
				@Override
				public boolean postAgentEvent(AgentEvent event) {
					if(event instanceof AgentWave) {
						AgentWave wave = (AgentWave) event;
						System.out.println("RECEIVED [" + name + "] content=[" + wave.getContent()
								+ "] destinations=" + wave.getCompleteDestinations());
					}
					return true;
				}

				@Override
				public AgentShard getAgentShard(AgentShardDesignation designation) {
					return null;
				}

				@Override
				public String getEntityName() {
					return name;
				}
			});
			if(pylon != null)
				messagingShard.addGeneralContext(pylon);
		}

		void sendMulticast() {
			AgentWave wave = new AgentWave("one multicast wave", "AgentA")
					.addDestination("AgentB")
					.addDestination("AgentC")
					.addDestination("AgentD")
					.addDestination("AgentE")
					.addSourceElementFirst(name);

			System.out.println("SENDING one wave to " + wave.getCompleteDestinations());
			messagingShard.sendMessage(wave);
		}
	}

	private static WebSocketPylon createPylon(Node node, String name, boolean hostsServer) {
		WebSocketPylon pylon = new WebSocketPylon();
		MultiTreeMap configuration = new MultiTreeMap();
		if(hostsServer)
			configuration.addSingleValue(WebSocketPylon.WEBSOCKET_SERVER_PORT_NAME, String.valueOf(SERVER_PORT));
		else
			configuration.addSingleValue(WebSocketPylon.WEBSOCKET_SERVER_ADDRESS_NAME,
					"ws://localhost:" + SERVER_PORT);
		configuration.addFirstValue(DeploymentConfiguration.NAME_ATTRIBUTE_NAME, name);
		pylon.configure(configuration);
		pylon.addContext(node.asContext());
		pylon.start();
		return pylon;
	}

	private static Node createNode(String name) {
		Node node = new Node();
		node.configure(new MultiTreeMap().addFirstValue(DeploymentConfiguration.NAME_ATTRIBUTE_NAME, name));
		return node;
	}

	private static ReceiverAgent addAgent(String name, WebSocketPylon pylon) {
		ReceiverAgent agent = new ReceiverAgent(name);
		agent.addMessagingShard(new WebSocketMessagingShard());
		agent.addContext(pylon.asContext());
		agent.start();
		return agent;
	}

	/**
	 * Runs the manual experiment. Read the console output: each of AgentA,
	 * AgentB, AgentC, AgentD and AgentE must print one {@code RECEIVED} line.
	 *
	 * @param args
	 *            - not used.
	 * @throws InterruptedException
	 *             if the waits used for WebSocket setup are interrupted.
	 */
	public static void main(String[] args) throws InterruptedException {
		WebSocketPylon client1 = createPylon(createNode("client1"), "pylon1", true);
		WebSocketPylon client2 = createPylon(createNode("client2"), "pylon2", false);
		WebSocketPylon client5 = createPylon(createNode("client5"), "pylon5", false);

		ReceiverAgent sender = addAgent("Sender", client1);
		addAgent("AgentD", client1);
		addAgent("AgentA", client2);
		addAgent("AgentB", client2);
		addAgent("AgentC", client5);
		addAgent("AgentE", client5);

		// Allow all registrations to reach the server before sending the wave.
		Thread.sleep(1000);
		sender.sendMulticast();
		Thread.sleep(1000);

		client5.stop();
		client2.stop();
		client1.stop();
	}
}
