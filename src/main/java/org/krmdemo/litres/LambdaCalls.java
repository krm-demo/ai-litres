package org.krmdemo.litres;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.SortedMap;

/** How often the Lambda was called: pages, their data and the API together, robots included. */
public interface LambdaCalls {

    /** The day of the owner, the same as in the visit counter of krm-demo.org. */
    ZoneId ZONE = ZoneId.of("America/New_York");
    /** As many days as the visit counter tells. */
    int DAYS = 92;

    /** Calls of the last {@link #DAYS} days, today included; a day without calls may be left out. */
    SortedMap<LocalDate, Long> byDay();
}
