package iot.data.platform.routes;

import iot.data.platform.stops.StopDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

import java.time.*;

@Repository
public class RoutesDao {

    private final JdbcTemplate jdbc;

    public RoutesDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<StopDto> findStopsByRoute(String routeId) {
        final String sql = """
            SELECT DISTINCT
                s.stop_id   AS id,
                s.stop_name AS name,
                ST_Y((s.stop_loc::geometry))::double precision AS lat,
                ST_X((s.stop_loc::geometry))::double precision AS lon
            FROM stops s
            JOIN stop_times st ON st.stop_id = s.stop_id
            JOIN trips t       ON t.trip_id  = st.trip_id
            WHERE t.route_id = ?
            ORDER BY s.stop_name
            """;
        return jdbc.query(sql, (rs, i) -> mapStop(rs), routeId);
    }

    private static StopDto mapStop(ResultSet rs) throws SQLException {
        return new StopDto(
                rs.getString("id"),
                rs.getString("name"),
                rs.getDouble("lat"),
                rs.getDouble("lon")
        );
    }

    public Map<String, List<LatLon>> findShapesByRoute(String routeId) {
        final String sqlShapes = """
            SELECT DISTINCT t.shape_id
            FROM trips t
            WHERE t.route_id = ?
              AND t.shape_id IS NOT NULL
            """;
        List<String> shapeIds = jdbc.query(sqlShapes, (rs, i) -> rs.getString(1), routeId);
        if (shapeIds.isEmpty()) return Collections.emptyMap();

        final String sqlPts = """
            SELECT
                ST_Y((shape_pt_loc::geometry))::double precision AS lat,
                ST_X((shape_pt_loc::geometry))::double precision AS lon
            FROM shapes
            WHERE shape_id = ?
            ORDER BY shape_pt_sequence
            """;

        Map<String, List<LatLon>> out = new LinkedHashMap<>();
        for (String sid : shapeIds) {
            List<LatLon> pts = jdbc.query(sqlPts, (rs, i) -> new LatLon(
                    rs.getDouble("lat"),
                    rs.getDouble("lon")
            ), sid);
            if (!pts.isEmpty()) out.put(sid, pts);
        }
        return out;
    }

    public List<TripDto> findTripsByRoute(String routeId) {
        final String sql = """
        WITH first_last AS (
            SELECT
                st.trip_id,
                (ARRAY_AGG(st.arrival_time ORDER BY st.stop_sequence ASC))[1]  AS start_arrival,
                (ARRAY_AGG(st.arrival_time ORDER BY st.stop_sequence DESC))[1] AS end_arrival
            FROM stop_times st
            GROUP BY st.trip_id
        )
        SELECT
            t.trip_id,
            t.service_id,
            t.trip_headsign,
            t.direction_id,
            t.shape_id,
            t.trip_short_name,
            t.block_id,
            c.start_date AS service_start_date,
            fl.start_arrival,
            fl.end_arrival
        FROM trips t
        LEFT JOIN calendar c ON c.service_id = t.service_id
        LEFT JOIN first_last fl ON fl.trip_id = t.trip_id
        WHERE t.route_id = ?
        ORDER BY COALESCE(t.direction_id, 0), COALESCE(t.trip_headsign, ''), t.trip_id
        """;

        return jdbc.query(sql, (rs, i) -> mapTripWithTimes(rs), routeId);
    }

    private static TripDto mapTripWithTimes(ResultSet rs) throws SQLException {
        LocalDate baseDate = rs.getObject("service_start_date", LocalDate.class);

        String startArrival = rs.getString("start_arrival");
        String endArrival   = rs.getString("end_arrival");

        LocalDateTime startDt = (baseDate != null && startArrival != null)
                ? toLocalDateTimeGtfs(baseDate, startArrival)
                : null;

        LocalDateTime endDt = (baseDate != null && endArrival != null)
                ? toLocalDateTimeGtfs(baseDate, endArrival)
                : null;

        return new TripDto(
                rs.getString("trip_id"),
                rs.getString("service_id"),
                rs.getString("trip_headsign"),
                rs.getObject("direction_id", Integer.class),
                rs.getString("shape_id"),
                rs.getString("trip_short_name"),
                rs.getString("block_id"),
                startDt,
                endDt
        );
    }


    private static LocalDateTime toLocalDateTimeGtfs(LocalDate baseDate, String hhmmss) {
        String[] parts = hhmmss.split(":");
        if (parts.length < 2) throw new IllegalArgumentException("Bad GTFS time: " + hhmmss);

        int hh = Integer.parseInt(parts[0]);
        int mm = Integer.parseInt(parts[1]);
        int ss = (parts.length >= 3) ? Integer.parseInt(parts[2]) : 0;

        int daysToAdd = hh / 24;
        int normHh = hh % 24;

        LocalDate date = baseDate.plusDays(daysToAdd);
        LocalTime time = LocalTime.of(normHh, mm, ss);
        return LocalDateTime.of(date, time);
    }
}
