package iot.data.platform.routes;

import java.time.LocalDateTime;

public record TripDto(
        String  tripId,
        String  serviceId,
        String  headsign,
        Integer directionId,
        String  shapeId,
        String  shortName,
        String  blockId,
        LocalDateTime startTime,
        LocalDateTime endTime
) {}