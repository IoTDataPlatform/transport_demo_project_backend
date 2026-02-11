package iot.data.platform.routes;

import java.time.LocalDate;
import java.time.LocalTime;

public record TripDto(
        String  tripId,
        String  serviceId,
        String  headsign,
        Integer directionId,
        String  shapeId,
        String  shortName,
        String  blockId,

        LocalDate startDate,
        LocalTime startTime,

        LocalDate endDate,
        LocalTime endTime
) {}