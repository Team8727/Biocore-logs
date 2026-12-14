package org.biocore.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PowerLogParserTest {
    @TempDir Path tempDir;

    @Test
    void parsesSyntheticLog() throws Exception {
        Path log = tempDir.resolve("synthetic.wpilog");
        Files.write(log, SyntheticLog.build());

        PowerLogParser parser = new PowerLogParser(new MetricsConfig());
        java.util.List<PowerLogParser.ParseResult> results = parser.parse(log, null);
        assertEquals(1, results.size());
        PowerLogParser.ParseResult result = results.get(0);

        assertTrue(result.complete);
        Map<String, Object> metrics = asMap(result.summary.get("metrics"));
        Map<String, Object> quality = asMap(result.summary.get("data_quality"));
        Map<String, Object> metadata = asMap(result.summary.get("metadata"));

        assertEquals(8.0, number(metrics, "enabled_seconds"), 0.05);
        assertEquals(2.6667, number(metrics, "total_energy_wh"), 0.05);
        assertEquals(8.5, number(metrics, "lowest_voltage_v"), 0.05);
        assertEquals(1.0, number(metrics, "sag_count"), 0.01);
        assertEquals(0.5, number(metrics, "sag_total_seconds"), 0.05);
        assertEquals(200.0, number(metrics, "peak_current_a"), 2.0);
        assertEquals(2500.0, number(metrics, "peak_power_w"), 60.0);
        assertEquals("pdh", quality.get("total_current_source"));
        assertEquals("Test Event", metadata.get("event_name"));
        assertEquals(42.0, number(metadata, "match_number"), 0.01);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> subsystems = (List<Map<String, Object>>) result.summary.get("subsystems");
        assertNotNull(subsystems);
        assertEquals(3, subsystems.size());
        assertEquals("Drivetrain", subsystems.get(0).get("name"));
        assertEquals(1.7333, number(subsystems.get(0), "energy_wh"), 0.05);
        assertEquals(
                2.1333,
                subsystems.stream().mapToDouble(item -> number(item, "energy_wh")).sum(),
                0.05);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> motors = (List<Map<String, Object>>) result.summary.get("motors");
        assertNotNull(motors);
        assertEquals(7, motors.size());
        assertEquals(0.4333, number(motors.get(0), "energy_wh"), 0.03);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sags = (List<Map<String, Object>>) result.summary.get("sags");
        assertEquals(1, sags.size());
        assertEquals(0.5, number(sags.get(0), "duration_s"), 0.05);
        assertEquals(8.5, number(sags.get(0), "min_v"), 0.01);
    }

    @Test
    void splitsTwoSessionsFromOneLog() throws Exception {
        Path log = tempDir.resolve("two.wpilog");
        Files.write(log, SyntheticLog.buildTwoSessions());

        List<PowerLogParser.ParseResult> results =
                new PowerLogParser(new MetricsConfig()).parse(log, null);

        assertEquals(2, results.size());
        assertEquals(2.0, number(asMap(results.get(0).summary.get("metadata")), "session_count"), 0.01);
        assertEquals(0.0, number(asMap(results.get(0).summary.get("metadata")), "session_index"), 0.01);
        assertEquals(1.0, number(asMap(results.get(0).summary.get("metadata")), "match_number"), 0.01);
        assertEquals(2.0, number(asMap(results.get(1).summary.get("metadata")), "match_number"), 0.01);
        assertEquals(8.0, number(asMap(results.get(0).summary.get("metrics")), "enabled_seconds"), 0.1);
        assertEquals(8.0, number(asMap(results.get(1).summary.get("metrics")), "enabled_seconds"), 0.1);
        assertEquals(2.6667, number(asMap(results.get(0).summary.get("metrics")), "total_energy_wh"), 0.05);
        assertEquals(2.6667, number(asMap(results.get(1).summary.get("metrics")), "total_energy_wh"), 0.05);
    }

    @SuppressWarnings("unchecked")
    @Test
    void parsesHealthFaultsFromSyntheticLog() throws Exception {
        Path log = tempDir.resolve("faults.wpilog");
        Files.write(log, SyntheticLog.buildWithFaults());

        PowerLogParser.ParseResult result =
                new PowerLogParser(new MetricsConfig()).parse(log, null).get(0);

        Map<String, Object> faults = asMap(result.summary.get("faults"));
        assertEquals(true, faults.get("health_data_available"));
        assertEquals(1.0, number(faults, "disconnect_count"), 0.01);
        assertEquals(0.5, number(faults, "total_absent_seconds"), 0.05);
        assertEquals(62.5, number(faults, "worst_bus_utilization_percent"), 0.01);

        List<Map<String, Object>> devices = (List<Map<String, Object>>) faults.get("devices");
        assertEquals(2, devices.size(), "FLDrive and FRDrive both have health series");
        Map<String, Object> flDrive = devices.get(0);
        assertEquals("FLDrive", flDrive.get("name"), "worst device sorts first");
        assertEquals(1.0, number(flDrive, "disconnect_count"), 0.01);
        assertEquals(0.5, number(flDrive, "absent_seconds"), 0.05);
        assertEquals(257.0, number(flDrive, "sticky_fault_bits_max"), 0.01);
        List<Map<String, Object>> windows = (List<Map<String, Object>>) flDrive.get("disconnects");
        assertEquals(1, windows.size());
        // Session-relative: the synthetic session starts at first enable (local 1.0 s).
        assertEquals(2.0, number(windows.get(0), "start_s"), 0.05);
        assertEquals(0.5, number(windows.get(0), "duration_s"), 0.05);

        Map<String, Object> frDrive = devices.get(1);
        assertEquals("FRDrive", frDrive.get("name"));
        assertEquals(0.0, number(frDrive, "disconnect_count"), 0.01);

        List<Map<String, Object>> buses = (List<Map<String, Object>>) faults.get("can_buses");
        assertEquals(1, buses.size());
        assertEquals("ChassisBotCANivore", buses.get(0).get("name"));
        assertEquals(62.5, number(buses.get(0), "peak_utilization_percent"), 0.01);
        assertEquals(3.0, number(buses.get(0), "tx_full_delta"), 0.01);
        assertEquals(41.0, number(buses.get(0), "receive_error_delta"), 0.01);
    }

    @SuppressWarnings("unchecked")
    @Test
    void legacyLogReportsNoHealthData() throws Exception {
        Path log = tempDir.resolve("synthetic.wpilog");
        Files.write(log, SyntheticLog.build());

        PowerLogParser.ParseResult result =
                new PowerLogParser(new MetricsConfig()).parse(log, null).get(0);

        Map<String, Object> faults = asMap(result.summary.get("faults"));
        assertEquals(false, faults.get("health_data_available"),
                "pre-v2 logs have no health keys and must not fail parsing");
        assertEquals(0.0, number(faults, "disconnect_count"), 0.01);
        assertTrue(((List<?>) faults.get("devices")).isEmpty());
        assertTrue(((List<?>) faults.get("can_buses")).isEmpty());
    }

    @Test
    void disconnectThresholdFiltersShortWindows() throws Exception {
        Path log = tempDir.resolve("faults.wpilog");
        Files.write(log, SyntheticLog.buildWithFaults());
        MetricsConfig config = new MetricsConfig();
        config.disconnectMinSeconds = 1.0;

        PowerLogParser.ParseResult result = new PowerLogParser(config).parse(log, null).get(0);

        Map<String, Object> faults = asMap(result.summary.get("faults"));
        assertEquals(true, faults.get("health_data_available"));
        assertEquals(0.0, number(faults, "disconnect_count"), 0.01,
                "a 0.5 s window is below a 1.0 s minimum and must be filtered");
    }

    @Test
    void writesValidJson() throws Exception {        Path log = tempDir.resolve("synthetic.wpilog");
        Files.write(log, SyntheticLog.build());
        PowerLogParser.ParseResult result =
                new PowerLogParser(new MetricsConfig()).parse(log, null).get(0);

        String summaryJson = SimpleJson.write(result.summary);
        Map<String, Object> parsed = SimpleJson.parseObject(summaryJson);
        assertEquals(result.summary.get("session_id"), parsed.get("session_id"));
        assertNotNull(parsed.get("metrics"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    private static double number(Map<String, Object> map, String key) {
        return ((Number) map.get(key)).doubleValue();
    }
}
