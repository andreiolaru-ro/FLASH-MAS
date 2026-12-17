package net.xqhs.flash.hybrid;

/**
 * Pluggable strategy determining whether a LIVE agent's outbound message payload
 * is behaviorally equivalent to the recorded baseline payload.
 */
@FunctionalInterface
public interface BehavioralEquivalenceStrategy {

    boolean areEquivalent(String recordedPayload, String actualPayload);

    /**
     * Built-in general-purpose comparator supporting:
     * 1. Exact string match
     * 2. Pipe-delimited structured messages (e.g. "BID|2.50|0.28") with numeric deadband
     * 3. JSON payloads (e.g. {"action":"BID","kwh":2.50,"price":0.28}) with numeric deadband
     *    and ignored free-text "reason"/"rationale" commentary fields
     */
    static BehavioralEquivalenceStrategy structuredAndJsonDefault(double numericTolerance) {
        return (recorded, actual) -> {
            if (recorded == null && actual == null)
                return true;
            if (recorded == null || actual == null)
                return false;
            if (recorded.equals(actual))
                return true;

            String recTrim = recorded.trim();
            String actTrim = actual.trim();

            // JSON object comparison: compare key-value pairs with numeric tolerance
            if (recTrim.startsWith("{") && actTrim.startsWith("{")) {
                return compareJsonPayloads(recTrim, actTrim, numericTolerance);
            }

            // Pipe-delimited comparison
            return comparePipePayloads(recTrim, actTrim, numericTolerance);
        };
    }

    static boolean comparePipePayloads(String recorded, String actual, double tolerance) {
        int recStart = 0;
        int actStart = 0;
        int recLen = recorded.length();
        int actLen = actual.length();

        while (recStart <= recLen && actStart <= actLen) {
            int recEnd = recorded.indexOf('|', recStart);
            if (recEnd < 0)
                recEnd = recLen;
            int actEnd = actual.indexOf('|', actStart);
            if (actEnd < 0)
                actEnd = actLen;

            int tokLen1 = recEnd - recStart;
            int tokLen2 = actEnd - actStart;

            if (tokLen1 != tokLen2 || !recorded.regionMatches(recStart, actual, actStart, tokLen1)) {
                try {
                    double v1 = Double.parseDouble(recorded.substring(recStart, recEnd));
                    double v2 = Double.parseDouble(actual.substring(actStart, actEnd));
                    if (Math.abs(v1 - v2) > tolerance) {
                        return false;
                    }
                } catch (NumberFormatException e) {
                    return false;
                }
            }

            if (recEnd == recLen && actEnd == actLen)
                return true;
            if (recEnd == recLen || actEnd == actLen)
                return false;
            recStart = recEnd + 1;
            actStart = actEnd + 1;
        }
        return true;
    }

    static boolean compareJsonPayloads(String recJson, String actJson, double tolerance) {
        // Strip outer braces and compare top-level fields, ignoring free-text explanation fields
        String rBody = recJson.substring(1, recJson.length() - 1).trim();
        String aBody = actJson.substring(1, actJson.length() - 1).trim();
        String[] rPairs = rBody.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)");
        String[] aPairs = aBody.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)");

        java.util.Map<String, String> rMap = new java.util.HashMap<>();
        for (String p : rPairs) {
            int colon = p.indexOf(':');
            if (colon > 0) {
                String k = p.substring(0, colon).trim().replace("\"", "");
                String v = p.substring(colon + 1).trim().replace("\"", "");
                if (!k.equalsIgnoreCase("reason") && !k.equalsIgnoreCase("rationale")) {
                    rMap.put(k, v);
                }
            }
        }

        java.util.Map<String, String> aMap = new java.util.HashMap<>();
        for (String p : aPairs) {
            int colon = p.indexOf(':');
            if (colon > 0) {
                String k = p.substring(0, colon).trim().replace("\"", "");
                String v = p.substring(colon + 1).trim().replace("\"", "");
                if (!k.equalsIgnoreCase("reason") && !k.equalsIgnoreCase("rationale")) {
                    aMap.put(k, v);
                }
            }
        }

        if (!rMap.keySet().equals(aMap.keySet()))
            return false;

        for (String key : rMap.keySet()) {
            String v1Str = rMap.get(key);
            String v2Str = aMap.get(key);
            if (v1Str.equals(v2Str))
                continue;
            try {
                double v1 = Double.parseDouble(v1Str);
                double v2 = Double.parseDouble(v2Str);
                if (Math.abs(v1 - v2) > tolerance) {
                    return false;
                }
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }
}