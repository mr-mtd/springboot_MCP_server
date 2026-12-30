package io.github.mrmtd.transport;

import io.github.mrmtd.transport.model.CarrierDetails;
import io.github.mrmtd.transport.model.DelayedShipment;
import io.github.mrmtd.transport.model.DelayedShipments;
import io.github.mrmtd.transport.model.LoadStatus;
import io.github.mrmtd.transport.repo.Attributes;
import io.github.mrmtd.transport.repo.Tables;
import io.github.mrmtd.transport.seed.Seeder;
import io.github.mrmtd.transport.service.TransportService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Calls the service methods directly against the seeded database. */
@SpringBootTest
class TransportServiceTest extends DynamoTestBase {

    @Autowired
    TransportService tools;

    @Test
    void seedLoadedExpectedVolumes() {
        assertThat(scan(Tables.CARRIER).size()).isEqualTo(50);
        assertThat(scan(Tables.LOAD).size()).isEqualTo(2000);
        assertThat(scan(Tables.LOAD_EVENT).size()).isBetween(12_000, 14_500);
    }

    @Test
    void seedingAgainReplacesTheDataAndRemovesLeftovers() {
        int before = scan(Tables.LOAD_EVENT).size();
        DB.putItem(r -> r.tableName(Tables.LOAD_EVENT).item(Attributes.item(
                "id", 999_999, "load_id", 420, "event_type", "CHECK_CALL", "occurred_at", Instant.now())));

        new Seeder(DB).seed(Instant.now());

        assertThat(scan(Tables.LOAD_EVENT)).noneMatch(e -> Attributes.longValue(e, "id") == 999_999);
        assertThat(scan(Tables.LOAD_EVENT).size()).isCloseTo(before, org.assertj.core.data.Offset.offset(50));
    }

    @Test
    void coordinatesKeepSixDecimals() {
        LoadStatus status = tools.getLoadStatus(deliveredLoads().getFirst().number());

        assertThat(status.lastEvent().latitude().scale()).isEqualTo(6);
        assertThat(status.lastEvent().longitude().scale()).isEqualTo(6);
    }

    @Test
    void getLoadStatusAcceptsShortAndFullLoadNumbers() {
        LoadStatus full = tools.getLoadStatus("LD-000420");
        LoadStatus shortForm = tools.getLoadStatus("420");

        assertThat(shortForm).isEqualTo(full);
        assertThat(full.loadNumber()).isEqualTo("LD-000420");
        assertThat(full.status()).isIn("TENDERED", "ASSIGNED", "IN_TRANSIT", "DELIVERED", "CANCELLED");
        assertThat(full.lastEvent()).isNotNull();
        assertThat(full.originState()).hasSize(2);
    }

    @Test
    void getLoadStatusMarksLateDeliveredLoadsLate() {
        String lateLoad = deliveredLoads().stream()
                .filter(l -> l.late().compareTo(Duration.ofHours(5)) > 0).findFirst().orElseThrow().number();

        LoadStatus status = tools.getLoadStatus(lateLoad);

        assertThat(status.late()).isTrue();
        assertThat(status.hoursLate()).isGreaterThan(5.0);
        assertThat(status.lastEvent().eventType()).isEqualTo("DELIVERED");
    }

    @Test
    void getLoadStatusRejectsUnknownAndMalformedLoadNumbers() {
        assertThatThrownBy(() -> tools.getLoadStatus("LD-999999"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("No load found");
        assertThatThrownBy(() -> tools.getLoadStatus("truck 7"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("should look like");
        assertThatThrownBy(() -> tools.getLoadStatus(" "))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("required");
    }

    @Test
    void getCarrierDetailsByIdAndByMcNumberAgree() {
        CarrierDetails byId = tools.getCarrierDetails(7L, null);
        CarrierDetails byMc = tools.getCarrierDetails(null, byId.mcNumber().toLowerCase());

        assertThat(byMc).isEqualTo(byId);
        assertThat(byId.deliveredLast90Days()).isPositive();
    }

    @Test
    void badActorCarriersHaveWorseOnTimeRates() {
        double badActor = tools.getCarrierDetails(14L, null).onTimePctLast90Days();
        double regular = tools.getCarrierDetails(15L, null).onTimePctLast90Days();

        assertThat(badActor).isLessThan(regular);
    }

    @Test
    void getCarrierDetailsNeedsExactlyOneKey() {
        assertThatThrownBy(() -> tools.getCarrierDetails(null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exactly one");
        assertThatThrownBy(() -> tools.getCarrierDetails(1L, "MC1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exactly one");
        assertThatThrownBy(() -> tools.getCarrierDetails(999L, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("No carrier found");
    }

    @Test
    void findDelayedShipmentsDefaultsToLoadsStillOnTheRoad() {
        DelayedShipments result = tools.findDelayedShipments(null, null, null, null, null, null);

        assertThat(result.minHoursLate()).isEqualTo(2.0);
        assertThat(result.includeDelivered()).isFalse();
        assertThat(result.shipments()).isNotEmpty()
                .allSatisfy(s -> {
                    assertThat(s.status()).isEqualTo("IN_TRANSIT");
                    assertThat(s.hoursLate()).isGreaterThanOrEqualTo(2.0);
                    assertThat(s.deliveredAt()).isNull();
                })
                .isSortedAccordingTo(Comparator.comparingDouble(DelayedShipment::hoursLate).reversed());
    }

    @Test
    void findDelayedShipmentsAppliesFilters() {
        DelayedShipments all = tools.findDelayedShipments(2.0, null, null, null, true, 100);
        assertThat(all.count()).isEqualTo(100);

        DelayedShipments txOnly = tools.findDelayedShipments(2.0, null, "tx", null, true, 100);
        assertThat(txOnly.shipments()).isNotEmpty().allSatisfy(s -> assertThat(s.originState()).isEqualTo("TX"));

        DelayedShipments oneCarrier = tools.findDelayedShipments(2.0, 7L, null, null, true, 100);
        assertThat(oneCarrier.shipments()).isNotEmpty().allSatisfy(s -> assertThat(s.carrierId()).isEqualTo(7L));

        List<DelayedShipment> veryLate = tools.findDelayedShipments(30.0, null, null, null, true, 100).shipments();
        assertThat(veryLate).allSatisfy(s -> assertThat(s.hoursLate()).isGreaterThanOrEqualTo(30.0));
    }

    @Test
    void findDelayedShipmentsReportsDelayReasons() {
        DelayedShipments result = tools.findDelayedShipments(2.0, null, null, null, true, 100);

        assertThat(result.shipments()).anySatisfy(s -> assertThat(s.latestDelayReason())
                .isIn("WEATHER", "MECHANICAL", "TRAFFIC", "SHIPPER_DELAY", "HOURS_OF_SERVICE"));
    }

    @Test
    void findDelayedShipmentsValidatesInput() {
        assertThatThrownBy(() -> tools.findDelayedShipments(-1.0, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.findDelayedShipments(null, null, null, null, null, 500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.findDelayedShipments(null, null, "Texas", null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("two-letter");
    }

    @Test
    void lateMeansTheSameThingInEveryTool() {
        // Every delivered load of a bad-actor carrier, late in the last 90 days, per findDelayedShipments...
        long carrierId = 14L;
        List<DelayedShipment> delayed = tools.findDelayedShipments(null, carrierId, null, null, true, 100).shipments();
        var cutoff = java.time.OffsetDateTime.now().minusDays(90);
        long deliveredLateLast90 = delayed.stream()
                .filter(s -> s.deliveredAt() != null && !s.deliveredAt().isBefore(cutoff))
                .count();

        // ...matches getCarrierDetails' late count over the same window...
        assertThat(tools.getCarrierDetails(carrierId, null).lateDeliveriesLast90Days()).isEqualTo((int) deliveredLateLast90);

        // ...and getLoadStatus agrees that each of them is late, with the same rounded hours.
        assertThat(delayed).isNotEmpty().allSatisfy(s -> {
            LoadStatus status = tools.getLoadStatus(s.loadNumber());
            assertThat(status.late()).isTrue();
            assertThat(status.hoursLate()).isEqualTo(s.hoursLate());
        });
    }

    @Test
    void loadsAtOrUnderTheThresholdAreNotLateAnywhere() {
        // The delivered load closest to (but not over) the 2-hour threshold: on time for every tool.
        String onTime = deliveredLoads().stream()
                .filter(l -> l.late().compareTo(Duration.ofHours(2)) <= 0)
                .max(Comparator.comparing(Delivered::late)).orElseThrow().number();

        assertThat(tools.getLoadStatus(onTime).late()).isFalse();
        assertThat(tools.findDelayedShipments(0.0, null, null, null, true, 100).shipments())
                .extracting(DelayedShipment::loadNumber).doesNotContain(onTime);
    }

    @Test
    void hoursLateIsRoundedOnlyForDisplay() {
        assertThat(tools.findDelayedShipments(2.0, null, null, null, true, 100).shipments())
                .allSatisfy(s -> assertThat(s.hoursLate() * 10).isEqualTo(Math.rint(s.hoursLate() * 10)));
    }

    private record Delivered(String number, Duration late) {
    }

    private static List<Delivered> deliveredLoads() {
        return scan(Tables.LOAD).stream().filter(l -> "DELIVERED".equals(Attributes.string(l, "status")))
                .map(l -> new Delivered(Attributes.string(l, "load_number"), Duration.between(
                        Attributes.instant(l, "delivery_scheduled_at"), Attributes.instant(l, "delivered_at"))))
                .toList();
    }

    private static List<Map<String, AttributeValue>> scan(String table) {
        return DB.scanPaginator(r -> r.tableName(table)).items().stream().toList();
    }
}
