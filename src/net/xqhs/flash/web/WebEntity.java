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
package net.xqhs.flash.web;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import java.io.IOException;
import java.io.StringWriter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;


import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonWriter;

import io.vertx.core.AbstractVerticle;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.ext.bridge.BridgeEventType;
import io.vertx.ext.bridge.PermittedOptions;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.handler.StaticHandler;
import io.vertx.ext.web.handler.sockjs.BridgeOptions;
import io.vertx.ext.web.handler.sockjs.SockJSHandler;
import net.xqhs.flash.core.DeploymentConfiguration;
import net.xqhs.flash.core.agent.AgentWave;
import net.xqhs.flash.core.shard.ShardContainer;
import net.xqhs.flash.gui.structure.Element;
import net.xqhs.flash.gui.structure.ElementIdManager;
import net.xqhs.flash.remoteOperation.CentralGUI;
import net.xqhs.flash.remoteOperation.CentralMonitoringAndControlEntity;
import net.xqhs.flash.remoteOperation.CentralMonitoringAndControlEntity.CentralEntityProxy;
import net.xqhs.flash.remoteOperation.CentralMonitoringAndControlEntity.DaemonInfo;
/**
 * Web entity for the connection between the MAS and the web interface.
 */
public class WebEntity extends CentralGUI {

	/**
	 * Serial version UID.
	 */
	private static final long serialVersionUID = -8088098471516262577L;

	/** Address for ws communication from server to client */
	protected static final String SERVER_TO_CLIENT = "server-to-client";

	/** Address for ws communication from client to server */
	protected static final String CLIENT_TO_SERVER = "client-to-server";

	/** The endpoint for ws communication */
	protected static final String WS_ENDPOINT = "/eventbus";

	/** The scope for server messages regarding updates to a port */
	protected static final String PORT_SCOPE = "port";

	/** The scope for client messages regarding a client registration */
	protected static final String REGISTERED_SCOPE = "registered";

	/** The scope for client messages regarding a notification */
	protected static final String NOTIFY_SCOPE = "notify";

	/** The scope key for a message from the client */
	protected static final String MESSAGE_SCOPE = "scope";

	/** The subject key for a message from the client */
	protected static final String MESSAGE_SUBJECT = "subject";

	/** The content key for a message from the client */
	protected static final String MESSAGE_CONTENT = "content";

	/** The source key for a message from the client */
	protected static final String MESSAGE_SOURCE_PORT = "source";

	/** The port on which the HTTP server is running */
	protected int httpPort;

	/** Is the web server started? */
	protected boolean isRunning = false;

	private long flushCount = 0;

	/**
	 * Accumulated updates pending to be sent to the GUI: entity → port/metric → role → value.
	 * Latest-wins per port — a new update on the same port replaces the previous one.
	 */
	protected final Map<String, Map<String, Map<String, String>>> pendingUpdates = new ConcurrentHashMap<>();

	/**
	 * Dedicated latest-wins metric buffer (entity -> metricName -> value), kept separate from GUI port
	 * updates to avoid per-metric wrapper map allocations and allow lock-free atomic swaps on flush.
	 */
	protected final AtomicReference<ConcurrentHashMap<String, Map<String, String>>> pendingMetrics =
			new AtomicReference<>(new ConcurrentHashMap<>());

	/** Active browser sockets; skips serialization completely when no client is connected. */
	protected final Set<Object> connectedSockets = ConcurrentHashMap.newKeySet();

	/** Active visualization subscriptions used for server-side aggregation at high agent counts. */
	protected final Map<String, PlotSpec> activePlots = new ConcurrentHashMap<>();

	/** Switch from raw per-agent streaming to server-side plot aggregation above this batch size. */
	protected static final int HIGH_SCALE_THRESHOLD = 2000;
	/** Set to false to benchmark raw per-agent streaming; true to enable server-side aggregation. */
	protected static final boolean ENABLE_SERVER_AGGREGATION = true;
	/** Maximum points sent to the browser per scatter plot per flush in high-scale mode. */
	protected static final int MAX_SCATTER_SAMPLE = 8000;
	/** Maximum grid resolution along each axis for server-aggregated heatmaps. */
	protected static final int MAX_HEATMAP_BINS = 50;

	protected static class PlotSpec {
		final String id;
		final String type;
		final String categoryPrefix;
		final String xProp;
		final String yProp;
		final String zProp;

		PlotSpec(String id, String type, String categoryPrefix, String xProp, String yProp, String zProp) {
			this.id = id;
			this.type = type;
			this.categoryPrefix = categoryPrefix != null ? categoryPrefix : "";
			this.xProp = xProp != null ? xProp : "";
			this.yProp = yProp != null ? yProp : "";
			this.zProp = zProp != null ? zProp : "";
		}

		boolean matches(String agentName) {
			return categoryPrefix.isEmpty() || agentName.startsWith(categoryPrefix);
		}
	}

	/**
	 * How often (ms) WebEntity flushes accumulated updates to the GUI.
	 * Independent of the agent's {@code update-frequency}.
	 */
	protected static final long GUI_UPDATE_FREQUENCY_MS = 200;

	/** The Gson object used for JSON serialization and deserialization */
	protected static final Gson gson = new Gson();

	/**
	 * Constructor for the web entity.
	 * @param port - the port the HTTP server is started on.
	 */
	public WebEntity(int port) {
		super();
		this.httpPort = port;
	}

	/**
	 * The server verticle for the web entity.
	 */
	class ServerVerticle extends AbstractVerticle {
		/**
		 * The web entity this verticle is associated with.
		 */
		private WebEntity entity;

		/**
		 * Constructor for the server verticle.
		 *
		 * @param entity
		 *            - the web entity this verticle is associated with.
		 */
		public ServerVerticle(WebEntity entity) {
			this.entity = entity;
		}

		@Override
		public void start(Promise<Void> startPromise) throws Exception {
			Router router = Router.router(vertx);
			SockJSHandler sockJSHandler = SockJSHandler.create(vertx);
			BridgeOptions options = new BridgeOptions()
					.addOutboundPermitted(new PermittedOptions().setAddress(SERVER_TO_CLIENT))
					.addInboundPermitted(new PermittedOptions().setAddress(CLIENT_TO_SERVER));

			// mount the bridge on the router
			router.mountSubRouter(WS_ENDPOINT, sockJSHandler.bridge(options, bridgeEvent -> {
				try {
					if (bridgeEvent.type() == BridgeEventType.SOCKET_CREATED && bridgeEvent.socket() != null) {
						connectedSockets.add(bridgeEvent.socket());
						li("Socket created: []", bridgeEvent.socket().remoteAddress());
					}
					else if (bridgeEvent.type() == BridgeEventType.REGISTER && bridgeEvent.socket() != null) {
						connectedSockets.add(bridgeEvent.socket());
						li("Registering client []", bridgeEvent.socket().remoteAddress());
					}
					else if (bridgeEvent.type() == BridgeEventType.UNREGISTER && bridgeEvent.socket() != null) {
						li("Unregistering client []", bridgeEvent.socket().remoteAddress());
					}
					else if (bridgeEvent.type() == BridgeEventType.SOCKET_CLOSED && bridgeEvent.socket() != null) {
						connectedSockets.remove(bridgeEvent.socket());
						li("Socket closed: []", bridgeEvent.socket().remoteAddress());
					}
				} catch (Exception e) {
					// do nothing
				} finally {
					bridgeEvent.complete(Boolean.valueOf(true));
				}
			}));

			// handle messages from the client
			vertx.eventBus().consumer(CLIENT_TO_SERVER).handler(objectMessage -> {
				// convert from vertx.json.JsonObject to Gson JsonObject
				JsonObject msg = JsonParser.parseString(objectMessage.body().toString()).getAsJsonObject();
				String scope = msg.get(MESSAGE_SCOPE).getAsString();

				if (REGISTERED_SCOPE.equals(scope)) {
					JsonObject entities = getEntities();
					String message = buildMessage("global", "entities list", entities);
					vertx.eventBus().publish(SERVER_TO_CLIENT, message);

					AgentWave wave = new AgentWave();
					wave.resetDestination("CLIENT_CONNECTED");
					wave.addSourceElements(getShardDesignation().toString(), "web-ui");
					cep.postAgentEvent(wave);

					AgentWave req = new AgentWave();
					req.resetDestination(CentralMonitoringAndControlEntity.Operations.GET_DAEMONS_LIST.toString());
					req.addSourceElements(getShardDesignation().toString(), "web-ui");
					cep.postAgentEvent(req);
				}
				else if (NOTIFY_SCOPE.equals(scope)) {
					JsonArray source = msg.get(MESSAGE_SOURCE_PORT).getAsJsonArray();
					JsonArray subject = msg.get(MESSAGE_SUBJECT).getAsJsonArray();
					JsonObject content = msg.get(MESSAGE_CONTENT).getAsJsonObject();
					entity.sendNotification(source, subject, content);
				}
				else if ("deployment".equals(scope)) {
					String opName = CentralMonitoringAndControlEntity.Operations.DEPLOY_REMOTE.toString();

					if (msg.has("command")) {
						opName = msg.get("command").getAsString();
					}

					if ("SUBSCRIBE_METRICS".equals(opName) && msg.has("vizId")) {
						String vizId = msg.get("vizId").getAsString();
						String vizType = msg.has("vizType") ? msg.get("vizType").getAsString() : "";
						String category = msg.has("category") ? msg.get("category").getAsString() : "";
						String xProp = msg.has("xProp") ? msg.get("xProp").getAsString() : "";
						String yProp = msg.has("yProp") ? msg.get("yProp").getAsString() : "";
						String zProp = msg.has("zProp") ? msg.get("zProp").getAsString() : "";
						activePlots.put(vizId, new PlotSpec(vizId, vizType, category, xProp, yProp, zProp));
					} else if ("UNSUBSCRIBE_VIZ".equals(opName)) {
						String vizId = msg.has("vizId") ? msg.get("vizId").getAsString() : "*";
						if ("*".equals(vizId))
							activePlots.clear();
						else
							activePlots.remove(vizId);
						return;
					}

					AgentWave wave = new AgentWave();
					wave.resetDestination(opName);
					wave.add(AgentWave.CONTENT, msg.toString());
					cep.postAgentEvent(wave);

					entity.li("Deployment command [" + opName + "] forwarded to M&C.");
				}

				if ("global_command".equals(scope)) {
					String command = msg.get("command").getAsString();

					if (command.equals("START_APPLICATION") ||
							command.equals("STOP_APPLICATION") ||
							command.equals("PAUSE_APPLICATION") ||
							command.equals("KILL_ALL_JVMS") ||
							command.equals("KILL_ALL_DAEMONS")) {
						AgentWave wave = new AgentWave();
						wave.resetDestination(command);
						wave.addSourceElements(getShardDesignation().toString(), "web-ui");
						cep.postAgentEvent(wave);

						li("Forwarded global command [" + command + "] to M&C.");
					} else {
						le("Received unknown global command: " + command);
					}
				}
			});

			System.out.println(WebEntity.class.getPackage().getName());
			String pkg = DeploymentConfiguration.SOURCE_FILE_DIRECTORIES[0] + "/"
					+ WebEntity.class.getPackage().getName().replace(".", "/");

			router.route().handler(StaticHandler.create(pkg).setIndexPage("page.html").setCachingEnabled(false));

			vertx.createHttpServer().requestHandler(router).listen(httpPort, http -> {
				if (http.succeeded()) {
					entity.li("HTTP server started on port []", Integer.valueOf(httpPort));
					startPromise.complete();
				} else {
					entity.li("HTTP server failed to start on port []", Integer.valueOf(httpPort));
					startPromise.fail(http.cause());
				}
			});
		}

		@Override
		public void stop(Promise<Void> stopPromise) throws Exception {
			System.out.println("HTTP server stoped");
			stopPromise.complete();
		}
	}

	/**
	 * The {@link CentralMonitoringAndControlEntity} that holds this instance.
	 */
	static CentralEntityProxy cep;
	/**
	 * The {@link ElementIdManager} used for managing IDs for the web application.
	 */
	protected ElementIdManager idManager = new ElementIdManager();
	/**
	 * The web server.
	 */
	private Vertx web;

	@Override
	public boolean start() {
		lock();
		if (isRunning)
			return false;

		VertxOptions options = new VertxOptions();
		web = Vertx.vertx(options);
		web.deployVerticle(new ServerVerticle(this));
		web.setPeriodic(GUI_UPDATE_FREQUENCY_MS, id -> flushUpdates());
		isRunning = true;
		return true;
	}

	@Override
	public boolean stop() {
		if (isRunning) {
			web.close();
			isRunning = false;
		}
		return !isRunning;
	}

	@Override
	protected void parentChangeNotifier(ShardContainer oldParent) {
		super.parentChangeNotifier(oldParent);
		cep = (CentralEntityProxy) getAgent();
	}

	/**
	 * Sends a message to the client after a connection has been established.
	 * @param message - the message to be sent.
	 */
	public void sendToClient(String message) {
		web.eventBus().publish(SERVER_TO_CLIENT, message);
	}

	/**
	 * Constructs a message for the client.
	 * @param scope - the scope of the message.
	 * @param subject - the subject of the message.
	 * @param content - the content of the message.
	 * @return the message as a string.
	 */
	public static String buildMessage(String scope, String subject, JsonObject content) {
		JsonObject message = new JsonObject();
		message.addProperty(MESSAGE_SCOPE, scope);
		message.addProperty(MESSAGE_SUBJECT, subject);
		message.add(MESSAGE_CONTENT, content);
		return message.toString();
	}

	/**
	 * Constructs a message for the client.
	 * @param scope - the scope of the message.
	 * @param subject - the subject of the message.
	 * @param content - the content of the message.
	 * @return the message as a string.
	 */
	protected static String buildMessage(String scope, JsonObject subject, JsonObject content) {
		JsonObject message = new JsonObject();
		message.addProperty(MESSAGE_SCOPE, scope);
		message.add(MESSAGE_SUBJECT, subject);
		message.add(MESSAGE_CONTENT, content);
		return message.toString();
	}

	/**
	 * @return a {@link JsonObject} containing the specifications of all entities.
	 */
	public JsonObject getEntities() {
		JsonObject specifications = new JsonObject();
		entityGUIs.entrySet().forEach(entry -> {
			String entityName = entry.getKey();
			Element guiSpecification = entry.getValue();

			specifications.add(entityName, guiSpecification.toJSON());
		});
		return specifications;
	}

	/**
	 * Removes an entity's GUI specification from the registry.
	 * @param entityName The name of the entity to remove.
	 */
	public void removeEntityGui(String entityName) {
		if (entityGUIs.containsKey(entityName)) {
			entityGUIs.remove(entityName);
			idManager.removeIdsWithPrefix(entityName);
		}
	}

	@Override
	public synchronized boolean updateGui(String entity, Element guiSpecification) {
		// Andrei Olaru: placed this here as a workaround, don't know why entity is null
		if (entity == null)
			return false;
		idManager.removeIdsWithPrefix(entity);
		idManager.insertIdsInto(guiSpecification, entity);

		super.updateGui(entity, guiSpecification);

		String message = buildMessage("entity", "update",
				guiSpecification.toJSON());
		sendToClient(message);
		return true;
	}

	/**
	 * Sends an event to the agent when an active input on a port is received from the client.
	 * @param source - a JsonArray containing the entity, port, and role of the source
	 * @param subject - a JsonArray containing the destination elements on the agent
	 * @param content - a JsonObject containing all the roles and their values
	 */
	public void sendNotification(JsonArray source, JsonArray subject, JsonObject content) {
		AgentWave wave = new AgentWave();
		wave.resetDestination(
				CentralMonitoringAndControlEntity.Operations.GUI_INPUT_TO_ENTITY.toString(),
				gson.fromJson(subject, String[].class)
		);
		for (Entry<String, JsonElement> entry : content.entrySet()) {
			String key = entry.getKey();
			JsonElement value = entry.getValue();
			if (value.isJsonArray()) {
				JsonArray array = value.getAsJsonArray();
				List<String> values = Arrays.asList(gson.fromJson(array, String[].class));
				wave.addAll(key, values);
			} else if (value.isJsonPrimitive()) {
				String val = value.getAsString();
				wave.add(key, val);
			}
		}

		String srcEntity = source.get(0).getAsString();
		String srcPort = source.get(1).getAsString();
		String srcRole = source.get(2).getAsString();
		wave.addSourceElements(getShardDesignation().toString(), srcEntity, srcPort, srcRole);
		li("Sending notification to client: []", wave.toString());
		cep.postAgentEvent(wave);
	}

	@Override
	public boolean sendOutput(AgentWave wave) {
		if(CentralMonitoringAndControlEntity.Operations.SEND_NODE_CONFIGS.toString().equals(wave.getFirstDestinationElement())) {
			JsonObject content = new JsonObject();
			for(String key : wave.getContentElements())
				content.addProperty(key, wave.getValue(key));
			sendToClient(buildMessage("global", "node-configs", content));
			return true;
		}
		if(CentralMonitoringAndControlEntity.Operations.SEND_UI_CONFIG.toString().equals(wave.getFirstDestinationElement())) {
			JsonObject content = new JsonObject();
			content.addProperty("yaml", wave.getValue("yaml"));
			sendToClient(buildMessage("global", "ui-config", content));
			return true;
		}
		super.sendOutput(wave);
		li("Accumulating output wave: []", wave.toString());

		// wave destination is entity/port
		String entity = wave.popDestinationElement();
		String port = wave.popDestinationElement();

		if(entityGUIs.get(entity) == null)
			return ler(false, "GUI for entity [] not present.", entity);

		Map<String, String> roles = new LinkedHashMap<>();
		for(String role : wave.getContentElements())
			roles.put(role, wave.getValue(role));
		accumulate(entity, port, roles);
		return true;
	}

	/**
	 * Accumulates metric key-value pairs for the given entity without intermediate wrapper maps.
	 * Uses copy-on-merge only when the same entity reports multiple waves within one flush window.
	 */
	public void accumulateMetric(String entity, Map<String, String> metrics) {
		if (metrics == null || metrics.isEmpty())
			return;
		pendingMetrics.get().merge(entity, metrics, (existing, incoming) -> {
			Map<String, String> merged = new HashMap<>(existing.size() + incoming.size());
			merged.putAll(existing);
			merged.putAll(incoming);
			return merged;
		});
	}

	/**
	 * Adds or replaces the roles for a given entity/port in {@link #pendingUpdates}.
	 * Latest-wins: a new call with the same entity+port overwrites the previous entry completely.
	 *
	 * @param entity the entity name.
	 * @param port   the port or metric name.
	 * @param roles  map of role → value.
	 */
	protected void accumulate(String entity, String port, Map<String, String> roles) {
		pendingUpdates
				.computeIfAbsent(entity, k -> new ConcurrentHashMap<>())
				.put(port, roles);
	}

	/**
	 * Flushes all accumulated updates to the GUI as a single batch message and clears the pending map.
	 * Called periodically by the Vertx timer started in {@link #start()}.
	 */
	protected void flushUpdates() {
		// 1. Standard GUI port updates (entity control cards)
		if (!pendingUpdates.isEmpty()) {
			if (!connectedSockets.isEmpty()) {
				JsonObject batch = new JsonObject();
				pendingUpdates.forEach((entity, ports) -> {
					JsonObject entityJson = new JsonObject();
					ports.forEach((port, roles) -> {
						JsonObject rolesJson = new JsonObject();
						roles.forEach(rolesJson::addProperty);
						entityJson.add(port, rolesJson);
					});
					batch.add(entity, entityJson);
				});
				sendToClient(buildMessage("updates", "batch", batch));
			}
			pendingUpdates.clear();
		}

		// 2. Metrics flush (atomic swap prevents dropping updates arriving mid-flush)
		ConcurrentHashMap<String, Map<String, String>> snapshot = pendingMetrics.getAndSet(new ConcurrentHashMap<>());
		if (snapshot.isEmpty() || connectedSockets.isEmpty())
			return;

		try {
			long t0 = System.nanoTime();
			boolean aggregated = ENABLE_SERVER_AGGREGATION
					&& snapshot.size() > HIGH_SCALE_THRESHOLD
					&& !activePlots.isEmpty();
			String payload = aggregated
					? serializeAggregatedMetrics(snapshot)
					: serializeCompactMetricBatch(snapshot);
			sendToClient(payload);

			// --- BENCHMARK LOG ---
			flushCount++;
			if (flushCount % 25 == 0) {
				double serializeMs = (System.nanoTime() - t0) / 1_000_000.0;
				String line = String.format(
						"[Benchmark] webFlush=%d | mode=%s | agents=%d | serialize=%.2f ms | payload=%.1f KB%n",
						flushCount, aggregated ? "aggregated" : "raw", snapshot.size(),
						serializeMs, payload.length() / 1024.0);
				System.out.print(line);
				try {
					Files.writeString(Path.of("benchmark_results.log"), line,
							StandardOpenOption.CREATE, StandardOpenOption.APPEND);
				} catch (IOException ignored) {}
			}
			// --- END BENCHMARK LOG ---
		} catch (IOException e) {
			le("Failed to serialize metric batch: []", e.getMessage());
		}
	}

	/**
	 * Streams compact per-agent metrics using {@link JsonWriter} (no intermediate Gson DOM tree).
	 */
	protected String serializeCompactMetricBatch(Map<String, Map<String, String>> snapshot) throws IOException {
		StringWriter sw = new StringWriter(Math.min(snapshot.size() * 64, 1 << 20));
		try (JsonWriter w = new JsonWriter(sw)) {
			w.beginObject();
			w.name(MESSAGE_SCOPE).value("metrics");
			w.name(MESSAGE_SUBJECT).value("batch");
			w.name(MESSAGE_CONTENT).beginObject();
			for (Entry<String, Map<String, String>> entry : snapshot.entrySet()) {
				w.name(entry.getKey()).beginObject();
				for (Entry<String, String> m : entry.getValue().entrySet()) {
					w.name(m.getKey()).value(m.getValue());
				}
				w.endObject();
			}
			w.endObject();
			w.endObject();
		}
		return sw.toString();
	}

	/**
	 * Computes exact aggregates (bar, line, heatmap) and bounded uniform samples (scatter) across
	 * arbitrarily large agent populations so browser payloads stay compact and smooth.
	 */
	protected String serializeAggregatedMetrics(Map<String, Map<String, String>> snapshot) throws IOException {
		StringWriter sw = new StringWriter(32_768);
		try (JsonWriter w = new JsonWriter(sw)) {
			w.beginObject();
			w.name(MESSAGE_SCOPE).value("metrics");
			w.name(MESSAGE_SUBJECT).value("aggregated");
			w.name(MESSAGE_CONTENT).beginObject();
			w.name("totalAgents").value(snapshot.size());
			w.name("plots").beginObject();

			for (PlotSpec plot : activePlots.values()) {
				w.name(plot.id).beginObject();
				w.name("type").value(plot.type);

				switch (plot.type) {
					case "bar":
						writeBarAggregate(w, plot, snapshot);
						break;
					case "line":
						writeLineAggregate(w, plot, snapshot);
						break;
					case "heatmap":
						writeHeatmapAggregate(w, plot, snapshot);
						break;
					case "scatter":
						writeScatterSample(w, plot, snapshot);
						break;
					default:
						break;
				}
				w.endObject();
			}

			w.endObject();
			w.endObject();
			w.endObject();
		}
		return sw.toString();
	}

	private void writeBarAggregate(JsonWriter w, PlotSpec plot, Map<String, Map<String, String>> snapshot)
			throws IOException {
		Map<String, Integer> counts = new LinkedHashMap<>();
		int matched = 0;
		for (Entry<String, Map<String, String>> e : snapshot.entrySet()) {
			if (!plot.matches(e.getKey())) continue;
			String val = e.getValue().get(plot.xProp);
			if (val != null) {
				counts.merge(val, 1, Integer::sum);
				matched++;
			}
		}
		w.name("total").value(matched);
		w.name("counts").beginObject();
		for (Entry<String, Integer> c : counts.entrySet()) {
			w.name(c.getKey()).value(c.getValue());
		}
		w.endObject();
	}

	private void writeLineAggregate(JsonWriter w, PlotSpec plot, Map<String, Map<String, String>> snapshot)
			throws IOException {
		double sum = 0.0;
		double min = Double.POSITIVE_INFINITY;
		double max = Double.NEGATIVE_INFINITY;
		int count = 0;
		for (Entry<String, Map<String, String>> e : snapshot.entrySet()) {
			if (!plot.matches(e.getKey())) continue;
			double v = parseDoubleOrNaN(e.getValue().get(plot.xProp));
			if (!Double.isNaN(v)) {
				sum += v;
				if (v < min) min = v;
				if (v > max) max = v;
				count++;
			}
		}
		w.name("total").value(count);
		if (count > 0) {
			w.name("mean").value(Math.round((sum / count) * 100.0) / 100.0);
			w.name("min").value(Math.round(min * 100.0) / 100.0);
			w.name("max").value(Math.round(max * 100.0) / 100.0);
		}
	}

	private void writeHeatmapAggregate(JsonWriter w, PlotSpec plot, Map<String, Map<String, String>> snapshot)
			throws IOException {
		double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
		double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
		int matched = 0;
		boolean hasZ = !plot.zProp.isEmpty();

		for (Entry<String, Map<String, String>> e : snapshot.entrySet()) {
			if (!plot.matches(e.getKey())) continue;
			Map<String, String> m = e.getValue();
			double x = parseDoubleOrNaN(m.get(plot.xProp));
			double y = parseDoubleOrNaN(m.get(plot.yProp));
			if (Double.isNaN(x) || Double.isNaN(y)) continue;
			if (x < minX) minX = x;
			if (x > maxX) maxX = x;
			if (y < minY) minY = y;
			if (y > maxY) maxY = y;
			matched++;
		}

		w.name("total").value(matched);
		if (matched == 0) {
			w.name("categoriesX").beginArray().endArray();
			w.name("categoriesY").beginArray().endArray();
			w.name("cells").beginArray().endArray();
			return;
		}

		double spanX = Math.max(1.0, maxX - minX);
		double spanY = Math.max(1.0, maxY - minY);
		int binsX = Math.min(MAX_HEATMAP_BINS, Math.max(1, (int) Math.ceil(spanX) + 1));
		int binsY = Math.min(MAX_HEATMAP_BINS, Math.max(1, (int) Math.ceil(spanY) + 1));
		double stepX = (maxX - minX + 1e-9) / binsX;
		double stepY = (maxY - minY + 1e-9) / binsY;
		if (stepX <= 0) stepX = 1.0;
		if (stepY <= 0) stepY = 1.0;

		double[] binSum = new double[binsX * binsY];
		int[] binCount = new int[binsX * binsY];

		for (Entry<String, Map<String, String>> e : snapshot.entrySet()) {
			if (!plot.matches(e.getKey())) continue;
			Map<String, String> m = e.getValue();
			double x = parseDoubleOrNaN(m.get(plot.xProp));
			double y = parseDoubleOrNaN(m.get(plot.yProp));
			if (Double.isNaN(x) || Double.isNaN(y)) continue;
			int bx = Math.min(binsX - 1, Math.max(0, (int) ((x - minX) / stepX)));
			int by = Math.min(binsY - 1, Math.max(0, (int) ((y - minY) / stepY)));
			int idx = bx * binsY + by;
			binCount[idx]++;
			if (hasZ) {
				double z = parseDoubleOrNaN(m.get(plot.zProp));
				if (!Double.isNaN(z)) binSum[idx] += z;
			}
		}

		w.name("categoriesX").beginArray();
		for (int i = 0; i < binsX; i++)
			w.value(String.valueOf(Math.round(minX + i * stepX)));
		w.endArray();

		w.name("categoriesY").beginArray();
		for (int j = 0; j < binsY; j++)
			w.value(String.valueOf(Math.round(minY + j * stepY)));
		w.endArray();

		double minVal = Double.POSITIVE_INFINITY, maxVal = Double.NEGATIVE_INFINITY;
		w.name("cells").beginArray();
		for (int i = 0; i < binsX; i++) {
			for (int j = 0; j < binsY; j++) {
				int idx = i * binsY + j;
				if (binCount[idx] == 0) continue;
				double val = hasZ ? (binSum[idx] / binCount[idx]) : binCount[idx];
				val = Math.round(val * 100.0) / 100.0;
				if (val < minVal) minVal = val;
				if (val > maxVal) maxVal = val;
				w.beginArray().value(i).value(j).value(val).endArray();
			}
		}
		w.endArray();
		w.name("minVal").value(minVal == Double.POSITIVE_INFINITY ? 0 : minVal);
		w.name("maxVal").value(maxVal == Double.NEGATIVE_INFINITY ? 100 : Math.max(maxVal, minVal + 1));
	}

	private void writeScatterSample(JsonWriter w, PlotSpec plot, Map<String, Map<String, String>> snapshot)
			throws IOException {
		int stride = Math.max(1, snapshot.size() / MAX_SCATTER_SAMPLE);
		Map<String, List<Double>> byColor = new LinkedHashMap<>();
		int matched = 0;
		int shown = 0;

		for (Entry<String, Map<String, String>> e : snapshot.entrySet()) {
			if (!plot.matches(e.getKey())) continue;
			Map<String, String> m = e.getValue();
			double x = parseDoubleOrNaN(m.get(plot.xProp));
			double y = parseDoubleOrNaN(m.get(plot.yProp));
			if (Double.isNaN(x) || Double.isNaN(y)) continue;

			if ((matched % stride == 0) && shown < MAX_SCATTER_SAMPLE) {
				String color = m.getOrDefault("color", "#6200ea");
				List<Double> coords = byColor.computeIfAbsent(color, k -> new ArrayList<>(512));
				coords.add(x);
				coords.add(y);
				shown++;
			}
			matched++;
		}

		w.name("total").value(matched);
		w.name("shown").value(shown);
		w.name("series").beginObject();
		for (Entry<String, List<Double>> s : byColor.entrySet()) {
			w.name(s.getKey()).beginArray();
			List<Double> coords = s.getValue();
			for (int i = 0; i < coords.size(); i++) {
				w.value(coords.get(i));
			}
			w.endArray();
		}
		w.endObject();
	}

	private static double parseDoubleOrNaN(String s) {
		if (s == null || s.isEmpty())
			return Double.NaN;
		try {
			return Double.parseDouble(s);
		} catch (NumberFormatException e) {
			return Double.NaN;
		}
	}

	/**
	 * Sends the list of daemons to the connected web clients.
	 */
	public void sendDaemonList(Collection<DaemonInfo> daemons) {
		JsonArray array = new JsonArray();
		for (DaemonInfo d : daemons) {
			JsonObject obj = new JsonObject();
			obj.addProperty("ip", d.ip);
			obj.addProperty("port", d.port);
			obj.addProperty("status", d.status.name());
			obj.addProperty("uploaded", d.jarUploaded);
			obj.addProperty("deployed", d.isDeployed);
			array.add(obj);
		}

		JsonObject wrapper = new JsonObject();
		wrapper.add("list", array);

		String message = buildMessage("global", "daemons list", wrapper);
		sendToClient(message);
	}

	/**
	 * Relay for the enclosed class.
	 */
	@Override
	protected void li(String message, Object... arguments) {
		super.li(message, arguments);
	}
}