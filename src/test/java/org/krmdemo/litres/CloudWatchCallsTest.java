package org.krmdemo.litres;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.Datapoint;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricStatisticsRequest;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricStatisticsResponse;

class CloudWatchCallsTest {

    Instant now = Instant.parse("2026-12-24T03:00:00Z"); // still the 23rd in New York
    List<GetMetricStatisticsRequest> asked = new ArrayList<>();
    CloudWatchCalls calls = new CloudWatchCalls(new CloudWatchClient() {
        @Override
        public GetMetricStatisticsResponse getMetricStatistics(GetMetricStatisticsRequest r) {
            asked.add(r);
            Instant midnight = Instant.parse("2026-12-23T05:00:00Z");
            return GetMetricStatisticsResponse.builder().datapoints(
                Datapoint.builder().timestamp(midnight).sum(7.0).build(),
                // CloudWatch may also cut the days at midnight UTC.
                Datapoint.builder().timestamp(Instant.parse("2026-12-22T00:00:00Z")).sum(3.0).build(),
                Datapoint.builder().timestamp(midnight.minus(Duration.ofDays(91))).sum(1.0).build()).build();
        }

        @Override
        public String serviceName() {
            return "test";
        }

        @Override
        public void close() {
        }
    }, "ai-litres-api", () -> now);

    @Test
    void daysAreThoseOfTheOwnerAndTheAnswerIsKept() {
        assertEquals(Map.of(LocalDate.of(2026, 12, 23), 7L, LocalDate.of(2026, 12, 22), 3L, LocalDate.of(2026, 9, 23), 1L),
            calls.byDay());
        calls.byDay();
        assertEquals(1, asked.size());
        assertEquals("ai-litres-api", asked.getFirst().dimensions().getFirst().value());
        now = now.plus(CloudWatchCalls.CACHE);
        calls.byDay();
        assertEquals(2, asked.size());
    }
}
