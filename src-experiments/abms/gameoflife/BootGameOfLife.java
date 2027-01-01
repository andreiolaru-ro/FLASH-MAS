/**
 * Bootstraps Conway's Game of Life in StepWise ABMS simulation mode with the central web interface enabled.
 * Cells report their state directly through {@link net.xqhs.flash.remoteOperation.RemoteOperationShard}
 * without requiring an auxiliary monitor agent.
 */
package abms.gameoflife;

import net.xqhs.flash.FlashBoot;

public class BootGameOfLife {

	enum Pattern {
		GOSPER_GLIDER_GUN,
		R_PENTOMINO,
		PULSAR,
		GLIDER
	}

	// Select the initial pattern for the simulation demo.
	private static final Pattern SELECTED_PATTERN = Pattern.GOSPER_GLIDER_GUN;

	public static void main(String[] args) {
		int rows;
		int cols;
		boolean[][] initialGrid;

		switch (SELECTED_PATTERN) {
			case GOSPER_GLIDER_GUN:
				rows = 20;
				cols = 40;
				initialGrid = createGosperGliderGun(rows, cols);
				break;
			case R_PENTOMINO:
				rows = 25;
				cols = 25;
				initialGrid = createRPentomino(rows, cols);
				break;
			case PULSAR:
				rows = 17;
				cols = 17;
				initialGrid = createPulsar(rows, cols);
				break;
			default:
				rows = 12;
				cols = 12;
				initialGrid = createGlider(rows, cols);
				break;
		}

		// CellAgent uses 2 steps per generation (phase 0: broadcast state, phase 1: compute next state),
		// so 150 ms/step corresponds to ~300 ms/generation. High step cap keeps interactive runs open until Stop.
		int steps = 99999;
		int stepPeriodMs = 150;

		StringBuilder a = new StringBuilder();
		a.append(" -load_order executor;context;agent");
		a.append(" -package abms.gameoflife testing net.xqhs.flash.abms");
		a.append(" -node sim classpath:Simulation central:web ui-config:src-experiments/abms/gameoflife/gol-ui.yml");
		a.append(" -executor StepWise:StepWise steps:").append(steps).append(" stepPeriod:").append(stepPeriodMs);
		a.append(" -context AgentManagement:agentManagement");
		a.append(" -context GeneralCommunication:communication");

		for (int r = 0; r < rows; r++) {
			for (int c = 0; c < cols; c++) {
				String cellName = "cell_" + r + "_" + c;
				a.append(" -agent ").append(cellName)
						.append(" classpath:abms.gameoflife.CellAgent")
						.append(" initialState:").append(initialGrid[r][c]);

				for (int dr = -1; dr <= 1; dr++) {
					for (int dc = -1; dc <= 1; dc++) {
						if (dr == 0 && dc == 0) continue;
						int nr = r + dr;
						int nc = c + dc;
						if (nr >= 0 && nr < rows && nc >= 0 && nc < cols) {
							a.append(" neighbor:cell_").append(nr).append("_").append(nc);
						}
					}
				}
			}
		}

		FlashBoot.main(a.toString().trim().split("\\s+"));
	}

	private static boolean[][] createGosperGliderGun(int rows, int cols) {
		boolean[][] grid = new boolean[rows][cols];
		int[][] coords = {
				{5, 1}, {5, 2}, {6, 1}, {6, 2},
				{3, 13}, {3, 14}, {4, 12}, {4, 16}, {5, 11}, {5, 17},
				{6, 11}, {6, 15}, {6, 17}, {6, 18}, {7, 11}, {7, 17},
				{8, 12}, {8, 16}, {9, 13}, {9, 14},
				{1, 25}, {2, 23}, {2, 25}, {3, 21}, {3, 22}, {4, 21},
				{4, 22}, {5, 21}, {5, 22}, {6, 23}, {6, 25}, {7, 25},
				{3, 35}, {3, 36}, {4, 35}, {4, 36}
		};
		for (int[] p : coords) {
			if (p[0] < rows && p[1] < cols)
				grid[p[0]][p[1]] = true;
		}
		return grid;
	}

	private static boolean[][] createRPentomino(int rows, int cols) {
		boolean[][] grid = new boolean[rows][cols];
		int r = rows / 2;
		int c = cols / 2;
		grid[r - 1][c] = true;
		grid[r - 1][c + 1] = true;
		grid[r][c - 1] = true;
		grid[r][c] = true;
		grid[r + 1][c] = true;
		return grid;
	}

	private static boolean[][] createPulsar(int rows, int cols) {
		boolean[][] grid = new boolean[rows][cols];
		int cr = rows / 2;
		int cc = cols / 2;
		int[][] quadrant = {
				{1, 2}, {1, 3}, {1, 4},
				{6, 2}, {6, 3}, {6, 4},
				{2, 1}, {3, 1}, {4, 1},
				{2, 6}, {3, 6}, {4, 6}
		};
		int[] signs = {-1, 1};
		for (int[] p : quadrant) {
			for (int sr : signs) {
				for (int sc : signs) {
					grid[cr + sr * p[0]][cc + sc * p[1]] = true;
				}
			}
		}
		return grid;
	}

	private static boolean[][] createGlider(int rows, int cols) {
		boolean[][] grid = new boolean[rows][cols];
		grid[1][2] = true;
		grid[2][3] = true;
		grid[3][1] = true;
		grid[3][2] = true;
		grid[3][3] = true;
		return grid;
	}
}