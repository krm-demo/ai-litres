package org.krmdemo.litres;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Supplier;

import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.Datapoint;
import software.amazon.awssdk.services.cloudwatch.model.Dimension;
import software.amazon.awssdk.services.cloudwatch.model.Statistic;

/**
 * The calls as AWS itself counts them: every Lambda has the metric {@code Invocations} for free, so nothing is written
 * per request. One question to CloudWatch serves all pages for {@link #CACHE}.
 */
final class CloudWatchCalls implements LambdaCalls {

    static final Duration CACHE = Duration.ofMinutes(10);

    private record Answer(Instant until, SortedMap<LocalDate, Long> byDay) {
    }

    private final CloudWatchClient cloudWatch;
    private final String function;
    private final Supplier<Instant> clock;
    private volatile Answer answer;

    CloudWatchCalls(CloudWatchClient cloudWatch, String function, Supplier<Instant> clock) {
        this.cloudWatch = cloudWatch;
        this.function = function;
        this.clock = clock;
    }

    @Override
    public SortedMap<LocalDate, Long> byDay() {
        Answer a = answer;
        Instant now = clock.get();
        if (a == null || !now.isBefore(a.until())) {
            a = new Answer(now.plus(CACHE), ask(now));
            answer = a;
        }
        return a.byDay();
    }

    private SortedMap<LocalDate, Long> ask(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, ZONE);
        Instant midnight = today.atStartOfDay(ZONE).toInstant();
        // Steps of exactly 24 hours that end with today: after a clock change older days are an hour off, never today.
        SortedMap<LocalDate, Long> out = new TreeMap<>();
        for (Datapoint p : cloudWatch.getMetricStatistics(r -> r.namespace("AWS/Lambda").metricName("Invocations")
            .dimensions(Dimension.builder().name("FunctionName").value(function).build())
            .startTime(midnight.minus(Duration.ofDays(DAYS - 1))).endTime(midnight.plus(Duration.ofDays(1)))
            .period((int) Duration.ofDays(1).toSeconds()).statistics(Statistic.SUM)).datapoints()) {
            long daysAgo = Math.round(Duration.between(p.timestamp(), midnight).toHours() / 24.0);
            out.merge(today.minusDays(Math.max(0, daysAgo)), Math.round(p.sum()), Long::sum);
        }
        return out;
    }
}
