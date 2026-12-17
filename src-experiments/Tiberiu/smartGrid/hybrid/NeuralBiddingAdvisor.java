package Tiberiu.smartGrid.hybrid;

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.google.gson.Gson;

/**
 * Pure-Java inference engine for the domain-trained Ausgrid neural prosumer policy
 * exported by {@code train_Ausgrid.py} ({@code ausgrid_neural_policy.json}, MLP_10_128_128_3_SiLU).
 */
public class NeuralBiddingAdvisor {

    public enum NeuralPolicyMode {
        NASH_BALANCED(0.0),
        STRATEGIC_ARBITRAGE(1.0);

        public final double code;

        NeuralPolicyMode(double code) {
            this.code = code;
        }
    }

    public static class NeuralDecision {
        public final double	batteryDeltaKwh;
        public final String	orderType;		// "BID", "ASK", or "HOLD"
        public final double	quantityKwh;
        public final double	limitPrice;

        public NeuralDecision(double batteryDeltaKwh, String orderType, double quantityKwh, double limitPrice) {
            this.batteryDeltaKwh = batteryDeltaKwh;
            this.orderType = orderType;
            this.quantityKwh = quantityKwh;
            this.limitPrice = limitPrice;
        }
    }

    private final double[]		featureMean;
    private final double[]		featureStd;
    private final double[][][]	weights;
    private final double[][]	biases;
    private final boolean		useSilu;
    private final AtomicLong	totalForwardPasses	= new AtomicLong(0);

    @SuppressWarnings("unchecked")
    public NeuralBiddingAdvisor(String jsonModelPath) throws IOException {
        File f = new File(jsonModelPath);
        if (!f.exists()) {
            f = new File("data/" + jsonModelPath);
        }
        if (!f.exists()) {
            throw new IOException("Trained neural policy not found at: " + jsonModelPath
                    + " (copy ausgrid_neural_policy.json into the project root or data/ folder)");
        }

        Map<String, Object> root;
        try (FileReader reader = new FileReader(f)) {
            root = new Gson().fromJson(reader, Map.class);
        }

        String actName = root.containsKey("activation") ? String.valueOf(root.get("activation")) : "ReLU";
        this.useSilu = "SiLU".equalsIgnoreCase(actName) || "Swish".equalsIgnoreCase(actName);

        List<Double> meanList = (List<Double>) root.get("feature_mean");
        List<Double> stdList = (List<Double>) root.get("feature_std");
        this.featureMean = toDoubleArray(meanList);
        this.featureStd = toDoubleArray(stdList);

        List layerList = (List) root.get("layers");
        int numLayers = layerList.size();
        this.weights = new double[numLayers][][];
        this.biases = new double[numLayers][];

        for (int l = 0; l < numLayers; l++) {
            Map layer = (Map) layerList.get(l);
            List wRows = (List) layer.get("weights");
            List bVec = (List) layer.get("bias");

            int outDim = wRows.size();
            List firstRow = (List) wRows.get(0);
            int inDim = firstRow.size();
            this.weights[l] = new double[outDim][inDim];
            for (int r = 0; r < outDim; r++) {
                List row = (List) wRows.get(r);
                for (int c = 0; c < inDim; c++) {
                    this.weights[l][r][c] = ((Number) row.get(c)).doubleValue();
                }
            }
            this.biases[l] = new double[bVec.size()];
            for (int i = 0; i < bVec.size(); i++) {
                this.biases[l][i] = ((Number) bVec.get(i)).doubleValue();
            }
        }
    }

    public NeuralDecision predict(long slot, double netNow, double net1h, double net3h,
                                  double socRatio, double maxSocKwh, double lastClearingPrice,
                                  NeuralPolicyMode mode) {
        double angle = 2.0 * Math.PI * ((slot % 48) / 48.0);
        double isPeak = (slot % 48 >= 34 && slot % 48 <= 43) ? 1.0 : 0.0;

        double[] x = new double[] {
                Math.sin(angle),
                Math.cos(angle),
                netNow,
                net1h,
                net3h,
                socRatio,
                maxSocKwh / 15.0,
                lastClearingPrice,
                isPeak,
                mode.code
        };

        // Z-score normalize input features using training set statistics
        for (int i = 0; i < x.length; i++) {
            x[i] = (x[i] - featureMean[i]) / featureStd[i];
        }

        // Forward pass through MLP (SiLU or ReLU on hidden layers, linear output layer)
        double[] act = x;
        for (int l = 0; l < weights.length; l++) {
            double[][] W = weights[l];
            double[] b = biases[l];
            double[] next = new double[W.length];
            boolean applyAct = (l < weights.length - 1);

            for (int r = 0; r < W.length; r++) {
                double sum = b[r];
                double[] wRow = W[r];
                for (int c = 0; c < wRow.length; c++) {
                    sum += wRow[c] * act[c];
                }
                if (applyAct) {
                    next[r] = useSilu ? (sum / (1.0 + Math.exp(-sum))) : Math.max(0.0, sum);
                } else {
                    next[r] = sum;
                }
            }
            act = next;
        }

        totalForwardPasses.incrementAndGet();

        double batDelta = act[0];
        double qty = Math.max(0.0, act[1]);
        double price = Math.max(0.14, Math.min(0.60, act[2]));

        double residual = netNow + batDelta;
        if (qty < 0.05 || Math.abs(residual) < 0.05) {
            return new NeuralDecision(batDelta, "HOLD", 0.0, price);
        }
        String orderType = residual > 0 ? "ASK" : "BID";
        return new NeuralDecision(batDelta, orderType, qty, price);
    }

    public long getTotalForwardPasses() {
        return totalForwardPasses.get();
    }

    private static double[] toDoubleArray(List<Double> list) {
        double[] arr = new double[list.size()];
        for (int i = 0; i < list.size(); i++) {
            arr[i] = list.get(i);
        }
        return arr;
    }
}
