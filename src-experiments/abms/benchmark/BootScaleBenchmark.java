package abms.benchmark;

import net.xqhs.flash.FlashBoot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;


/**
 * Parameterized scalability benchmark launching N lightweight {@link ScaleAgent} instances
 * with 4 simultaneous Web UI plots pre-configured via {@code scale-ui.yml}.
 */
public class BootScaleBenchmark {

	private static final int DEFAULT_AGENT_COUNT = 200000;
	private static final int DEFAULT_GRID_SIZE = 100;
	private static final int DEFAULT_STEPS = 500;
	private static final int DEFAULT_STEP_PERIOD_MS = 200;

	public static void main(String[] args) {
		int agentCount = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_AGENT_COUNT;
		int stepPeriodMs = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_STEP_PERIOD_MS;

		long t0 = System.currentTimeMillis();
		StringBuilder a = new StringBuilder(agentCount * 64);
		a.append(" -load_order executor;context;agent");
		a.append(" -package abms.benchmark net.xqhs.flash.abms");
		a.append(" -node sim classpath:Simulation central:web ui-config:src-experiments/abms/benchmark/scale-ui.yml");
		a.append(" -executor StepWise:StepWise steps:").append(DEFAULT_STEPS).append(" stepPeriod:").append(stepPeriodMs);
		a.append(" -context GeneralCommunication:communication");

		for (int i = 0; i < agentCount; i++) {
			a.append(" -agent agent_").append(i)
					.append(" classpath:abms.benchmark.ScaleAgent")
					.append(" gridSize:").append(DEFAULT_GRID_SIZE);
		}

		System.out.println("[Benchmark] Booting " + agentCount + " agents (CLI build: "
				+ (System.currentTimeMillis() - t0) + " ms)...");
		FlashBoot.main(a.toString().trim().split("\\s+"));
		// --- BENCHMARK LOG ---
		String bootLine = String.format("%n=== [%s] agents=%d | bootTime=%.2f s | maxHeap=%d MB ===%n",
				LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")),
				agentCount,
				(System.currentTimeMillis() - t0) / 1000.0,
				Runtime.getRuntime().maxMemory() / (1024 * 1024));
		System.out.print(bootLine);
		try {
			Files.writeString(Path.of("benchmark_results.log"), bootLine,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) {
			System.err.println("Failed to write benchmark boot log: " + e.getMessage());
		}
		// --- END BENCHMARK LOG ---

	}
}
