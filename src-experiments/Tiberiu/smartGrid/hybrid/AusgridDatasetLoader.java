package Tiberiu.smartGrid.hybrid;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * Loads and indexes real household solar generation (GG), general consumption (GC),
 * and controlled load (CL) time series from the Ausgrid Solar Home Electricity dataset
 * (48 half-hour intervals per day).
 */
public class AusgridDatasetLoader {

    /** Sequential 1-based index -> net energy array (GG - (GC + CL) in kWh) per tick. */
    private final Map<Integer, double[]>	netEnergyProfiles	= new HashMap<>();
    /** Sequential 1-based index -> raw solar generation array (GG in kWh) per tick. */
    private final Map<Integer, double[]>	solarProfiles		= new HashMap<>();
    /** Sequential 1-based index -> Ausgrid postcode metadata. */
    private final Map<Integer, String>		customerPostcodes	= new HashMap<>();
    /** Sequential 1-based index -> installed PV generator capacity (kWp). */
    private final Map<Integer, Double>		generatorCapacities	= new HashMap<>();

    private boolean							loadedFromRealCsv	= false;

    /**
     * Parses "Solar home 2012-2013.csv" across {@code numDays} consecutive days starting at {@code startDateStr}.
     * Expected columns: Customer, Generator Capacity, Postcode, Consumption Category, date, 0:30..0:00[, Row Quality]
     */
    public void loadFromCsv(String csvPath, String startDateStr, int numDays) throws IOException {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("d/MM/yyyy");
        LocalDate startDate = (startDateStr != null && !startDateStr.isEmpty())
                ? LocalDate.parse(startDateStr.trim(), fmt)
                : null;

        if (startDate == null) {
            try (BufferedReader br = new BufferedReader(new FileReader(csvPath))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String[] cols = line.split(",");
                    if (cols.length < 53)
                        continue;
                    String firstCol = cols[0].trim();
                    if (firstCol.isEmpty() || !Character.isDigit(firstCol.charAt(0)))
                        continue;
                    String dateToken = cols[4].trim();
                    if (dateToken.contains("/")) {
                        startDate = LocalDate.parse(dateToken, fmt);
                        break;
                    }
                }
            }
        }
        if (startDate == null) {
            throw new IOException("Could not determine valid start date from Ausgrid CSV: " + csvPath);
        }

        Map<LocalDate, Integer> dayIndexMap = new LinkedHashMap<>();
        for (int d = 0; d < numDays; d++) {
            dayIndexMap.put(startDate.plusDays(d), d);
        }

        int totalTicks = numDays * 48;
        Map<Integer, double[]> generationMap = new HashMap<>();
        Map<Integer, double[]> consumptionMap = new HashMap<>();
        Map<Integer, String> rawPostcodes = new HashMap<>();
        Map<Integer, Double> rawCapacities = new HashMap<>();
        Set<Integer> allCustomerIds = new TreeSet<>();

        try (BufferedReader br = new BufferedReader(new FileReader(csvPath))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] cols = line.split(",");
                if (cols.length < 53)
                    continue;

                String firstCol = cols[0].trim();
                if (firstCol.isEmpty() || !Character.isDigit(firstCol.charAt(0)))
                    continue;

                int rawCustomerId = Integer.parseInt(firstCol);
                String dateStr = cols[4].trim();

                LocalDate rowDate;
                try {
                    rowDate = LocalDate.parse(dateStr, fmt);
                } catch (Exception ex) {
                    continue;
                }

                Integer dayOffset = dayIndexMap.get(rowDate);
                if (dayOffset == null)
                    continue;

                allCustomerIds.add(rawCustomerId);
                rawPostcodes.putIfAbsent(rawCustomerId, cols[2].trim());
                try {
                    rawCapacities.putIfAbsent(rawCustomerId, Double.parseDouble(cols[1].trim()));
                } catch (NumberFormatException ignored) {
                    rawCapacities.putIfAbsent(rawCustomerId, 1.5);
                }

                String category = cols[3].trim();
                int baseTick = dayOffset * 48;

                if ("GG".equalsIgnoreCase(category)) {
                    double[] gg = generationMap.computeIfAbsent(rawCustomerId, k -> new double[totalTicks]);
                    for (int t = 0; t < 48; t++) {
                        gg[baseTick + t] += parseCell(cols[5 + t]);
                    }
                } else if ("GC".equalsIgnoreCase(category) || "CL".equalsIgnoreCase(category)) {
                    double[] load = consumptionMap.computeIfAbsent(rawCustomerId, k -> new double[totalTicks]);
                    for (int t = 0; t < 48; t++) {
                        load[baseTick + t] += parseCell(cols[5 + t]);
                    }
                }
            }
        }

        netEnergyProfiles.clear();
        solarProfiles.clear();
        customerPostcodes.clear();
        generatorCapacities.clear();

        int seqId = 1;
        for (Integer rawId : allCustomerIds) {
            double[] load = consumptionMap.get(rawId);
            if (load == null)
                continue;
            double[] gg = generationMap.getOrDefault(rawId, new double[totalTicks]);
            double[] net = new double[totalTicks];
            for (int t = 0; t < totalTicks; t++) {
                net[t] = gg[t] - load[t];
            }
            netEnergyProfiles.put(seqId, net);
            solarProfiles.put(seqId, gg);
            customerPostcodes.put(seqId, rawPostcodes.getOrDefault(rawId, "2000"));
            generatorCapacities.put(seqId, rawCapacities.getOrDefault(rawId, 1.5));
            seqId++;
        }

        if (netEnergyProfiles.isEmpty()) {
            throw new IOException("No Ausgrid records matched date window starting " + startDateStr);
        }
        this.loadedFromRealCsv = true;
    }

    private static double parseCell(String token) {
        if (token == null)
            return 0.0;
        String s = token.trim();
        if (s.isEmpty())
            return 0.0;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    /**
     * Fallback synthetic generator when the external CSV file is not present.
     */
    public void generateSyntheticAusgridProfiles(int numCustomers, int numTicks, long seed) {
        netEnergyProfiles.clear();
        solarProfiles.clear();
        customerPostcodes.clear();
        generatorCapacities.clear();
        this.loadedFromRealCsv = false;

        Random rng = new Random(seed);
        for (int c = 1; c <= numCustomers; c++) {
            double[] net = new double[numTicks];
            double[] gg = new double[numTicks];
            double pvScale = 1.5 + rng.nextDouble() * 3.5;
            double baseLoad = 0.2 + rng.nextDouble() * 0.4;

            for (int t = 0; t < numTicks; t++) {
                int slotOfDay = t % 48;
                double hour = slotOfDay * 0.5;

                double solar = (hour >= 6.5 && hour <= 18.5)
                        ? pvScale * 0.5 * Math.exp(-Math.pow(hour - 13.0, 2) / 8.0) * (0.85 + 0.3 * rng.nextDouble())
                        : 0.0;

                double morningPeak = 0.6 * Math.exp(-Math.pow(hour - 8.0, 2) / 2.0);
                double eveningPeak = 1.4 * Math.exp(-Math.pow(hour - 19.5, 2) / 3.5);
                double consumption = (baseLoad + morningPeak + eveningPeak) * (0.85 + 0.3 * rng.nextDouble());

                gg[t] = solar;
                net[t] = solar - consumption;
            }
            netEnergyProfiles.put(c, net);
            solarProfiles.put(c, gg);
            customerPostcodes.put(c, "SYNTH");
            generatorCapacities.put(c, pvScale);
        }
    }

    public double getNetEnergy(int customerId, long tick) {
        int count = netEnergyProfiles.size();
        if (count == 0)
            return 0.0;
        int mappedId = ((customerId - 1) % count) + 1;
        double[] profile = netEnergyProfiles.get(mappedId);
        return profile[(int) (tick % profile.length)];
    }

    public double getSolarGeneration(int customerId, long tick) {
        int count = solarProfiles.size();
        if (count == 0)
            return 0.0;
        int mappedId = ((customerId - 1) % count) + 1;
        double[] profile = solarProfiles.get(mappedId);
        return profile[(int) (tick % profile.length)];
    }

    public double getGeneratorCapacity(int customerId) {
        int count = generatorCapacities.size();
        if (count == 0)
            return 1.5;
        int mappedId = ((customerId - 1) % count) + 1;
        return generatorCapacities.getOrDefault(mappedId, 1.5);
    }

    public String getPostcode(int customerId) {
        int count = customerPostcodes.size();
        if (count == 0)
            return "2000";
        int mappedId = ((customerId - 1) % count) + 1;
        return customerPostcodes.getOrDefault(mappedId, "2000");
    }

    public boolean isLoadedFromRealCsv() {
        return loadedFromRealCsv;
    }

    public int getCustomerCount() {
        return netEnergyProfiles.size();
    }
}