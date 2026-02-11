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

    public List<TripDto> findTripsByRoute(String routeId, LocalDate date) {
        final String sql = """
        WITH selected_trips AS (
            SELECT t.*
            FROM trips t
            WHERE t.route_id = ?
              AND EXISTS (
                  SELECT 1
                  FROM calendar_dates cd
                  WHERE cd.service_id = t.service_id
                    AND cd.date = ?
                    AND cd.exception_type::text = 'added'
              )
              AND NOT EXISTS (
                  SELECT 1
                  FROM calendar_dates cd
                  WHERE cd.service_id = t.service_id
                    AND cd.date = ?
                    AND cd.exception_type::text = 'removed'
              )
        ),
        start_st AS (
            SELECT DISTINCT ON (st.trip_id)
                st.trip_id,
                st.arrival_time AS start_arrival
            FROM stop_times st
            JOIN selected_trips t ON t.trip_id = st.trip_id
            ORDER BY st.trip_id, st.stop_sequence ASC
        ),
        end_st AS (
            SELECT DISTINCT ON (st.trip_id)
                st.trip_id,
                st.arrival_time AS end_arrival
            FROM stop_times st
            JOIN selected_trips t ON t.trip_id = st.trip_id
            ORDER BY st.trip_id, st.stop_sequence DESC
        )
        SELECT
            t.trip_id,
            t.service_id,
            t.trip_headsign,
            t.direction_id,
            t.shape_id,
            t.trip_short_name,
            t.block_id,
            ss.start_arrival,
            es.end_arrival
        FROM selected_trips t
        LEFT JOIN start_st ss ON ss.trip_id = t.trip_id
        LEFT JOIN end_st   es ON es.trip_id = t.trip_id
        ORDER BY COALESCE(t.direction_id, 0), COALESCE(t.trip_headsign, ''), t.trip_id
        """;

        return jdbc.query(sql, (rs, i) -> mapTripWithTimes(rs, date), routeId, date, date);
    }

    private static TripDto mapTripWithTimes(ResultSet rs, LocalDate baseDate) throws SQLException {
        String startArrival = rs.getString("start_arrival");
        String endArrival   = rs.getString("end_arrival");

        DateTimeParts start = (startArrival != null) ? parseGtfsTimeWithDayShift(baseDate, startArrival) : null;
        DateTimeParts end   = (endArrival != null)   ? parseGtfsTimeWithDayShift(baseDate, endArrival)   : null;

        return new TripDto(
                rs.getString("trip_id"),
                rs.getString("service_id"),
                rs.getString("trip_headsign"),
                rs.getObject("direction_id", Integer.class),
                rs.getString("shape_id"),
                rs.getString("trip_short_name"),
                rs.getString("block_id"),

                start != null ? start.date() : null,
                start != null ? start.time() : null,

                end != null ? end.date() : null,
                end != null ? end.time() : null
        );
    }

    private record DateTimeParts(LocalDate date, LocalTime time) {}

    private static DateTimeParts parseGtfsTimeWithDayShift(LocalDate baseDate, String hhmmss) {
        String[] p = hhmmss.split(":");
        if (p.length < 2) throw new IllegalArgumentException("Bad GTFS time: " + hhmmss);

        int hh = Integer.parseInt(p[0]);
        int mm = Integer.parseInt(p[1]);
        int ss = (p.length >= 3) ? Integer.parseInt(p[2]) : 0;

        int daysToAdd = Math.floorDiv(hh, 24);
        int normHh = Math.floorMod(hh, 24);

        return new DateTimeParts(
                baseDate.plusDays(daysToAdd),
                LocalTime.of(normHh, mm, ss)
        );
    }
}
