package io.github.mrmtd.transport.seed;

import io.github.mrmtd.transport.repo.Attributes;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Synthetic freight data: 50 carriers, 2,000 loads and about 13,000 events, as DynamoDB items.
 *
 * <p>The random seed is fixed, so every run makes the same carriers, lanes and lateness. Dates are
 * relative to {@code now}, so "in transit" and "late" stay realistic whenever this runs.
 */
public final class SyntheticData {

    public static final int CARRIERS = 50;
    public static final int LOADS = 2_000;

    private static final long RANDOM_SEED = 42;

    private record City(String name, String state, double lat, double lon) {
    }

    private record Lane(City origin, City destination, int miles) {
    }

    private static final Map<String, City> CITIES = cities(
            new City("Dallas", "TX", 32.7767, -96.7970), new City("Atlanta", "GA", 33.7490, -84.3880),
            new City("Chicago", "IL", 41.8781, -87.6298), new City("Los Angeles", "CA", 34.0522, -118.2437),
            new City("Houston", "TX", 29.7604, -95.3698), new City("Memphis", "TN", 35.1495, -90.0490),
            new City("Denver", "CO", 39.7392, -104.9903), new City("Phoenix", "AZ", 33.4484, -112.0740),
            new City("Kansas City", "MO", 39.0997, -94.5786), new City("Columbus", "OH", 39.9612, -82.9988),
            new City("Nashville", "TN", 36.1627, -86.7816), new City("Charlotte", "NC", 35.2271, -80.8431),
            new City("Seattle", "WA", 47.6062, -122.3321), new City("Salt Lake City", "UT", 40.7608, -111.8910),
            new City("Laredo", "TX", 27.5306, -99.4803), new City("Indianapolis", "IN", 39.7684, -86.1581),
            new City("Jacksonville", "FL", 30.3322, -81.6557), new City("Newark", "NJ", 40.7357, -74.1724));

    private static final List<Lane> LANES = List.of(
            lane("Dallas", "Atlanta"), lane("Atlanta", "Dallas"), lane("Chicago", "Dallas"),
            lane("Los Angeles", "Phoenix"), lane("Phoenix", "Los Angeles"), lane("Houston", "Memphis"),
            lane("Memphis", "Chicago"), lane("Laredo", "Dallas"), lane("Laredo", "Chicago"),
            lane("Denver", "Salt Lake City"), lane("Salt Lake City", "Seattle"), lane("Seattle", "Los Angeles"),
            lane("Kansas City", "Denver"), lane("Columbus", "Newark"), lane("Newark", "Charlotte"),
            lane("Charlotte", "Atlanta"), lane("Nashville", "Columbus"), lane("Indianapolis", "Nashville"),
            lane("Jacksonville", "Atlanta"), lane("Atlanta", "Jacksonville"), lane("Chicago", "Indianapolis"),
            lane("Houston", "Laredo"), lane("Dallas", "Houston"), lane("Los Angeles", "Dallas"),
            lane("Chicago", "Columbus"), lane("Memphis", "Atlanta"), lane("Kansas City", "Chicago"),
            lane("Phoenix", "Denver"), lane("Newark", "Chicago"), lane("Dallas", "Kansas City"));

    private static final String[] NAMES = {"Red River", "Blue Ridge", "Lone Star", "Great Plains", "Iron Horse",
            "Prairie", "Summit", "Coastal", "Northern", "Heartland"};
    private static final String[] SUFFIXES = {"Freight", "Logistics", "Transport", "Carriers", "Trucking"};
    private static final String[] HOME_STATES = {"TX", "GA", "IL", "CA", "TN", "CO", "AZ", "MO", "OH", "NC", "WA",
            "UT", "IN", "FL", "NJ"};
    private static final String[] DELAY_REASONS = {"WEATHER", "MECHANICAL", "TRAFFIC", "SHIPPER_DELAY",
            "HOURS_OF_SERVICE"};

    private final Instant now;
    private final Random random = new Random(RANDOM_SEED);
    private final List<Map<String, AttributeValue>> carriers = new ArrayList<>();
    private final List<Map<String, AttributeValue>> loads = new ArrayList<>();
    private final List<Map<String, AttributeValue>> events = new ArrayList<>();

    private SyntheticData(Instant now) {
        this.now = now.truncatedTo(ChronoUnit.MICROS);
    }

    public static SyntheticData generate(Instant now) {
        SyntheticData data = new SyntheticData(now);
        for (int i = 1; i <= CARRIERS; i++) {
            data.addCarrier(i);
        }
        for (int i = 1; i <= LOADS; i++) {
            data.addLoad(i);
        }
        return data;
    }

    public List<Map<String, AttributeValue>> carriers() {
        return carriers;
    }

    public List<Map<String, AttributeValue>> loads() {
        return loads;
    }

    public List<Map<String, AttributeValue>> events() {
        return events;
    }

    /** Every 7th carrier is a "bad actor" that runs late far more often. Ids 17 and 34 are inactive. */
    private void addCarrier(int i) {
        String name = NAMES[(i - 1) % 10] + " " + SUFFIXES[(i - 1) / 10];
        carriers.add(Attributes.item(
                "id", i,
                "name", name,
                "mc_number", "MC" + (100_000 + i * 7_919),
                "dot_number", String.valueOf(2_000_000 + i * 104_729),
                "scac", "T" + (char) ('A' + i / 26) + (char) ('A' + i % 26) + "X",
                "contact_email", "dispatch@" + name.toLowerCase().replace(" ", "") + ".example",
                "phone", "(%d) 555-%04d".formatted(200 + i * 7, 1_000 + i * 37),
                "home_state", HOME_STATES[i % 15],
                "safety_rating", i == 42 ? "UNSATISFACTORY"
                        : i % 10 == 3 ? "CONDITIONAL"
                        : i % 13 == 0 ? "UNRATED" : "SATISFACTORY",
                "active", !isInactive(i),
                "created_at", now.minus(Duration.ofDays(400 + i * 11L))));
    }

    private static boolean isInactive(int carrierId) {
        return carrierId == 17 || carrierId == 34;
    }

    private void addLoad(int i) {
        Lane lane = LANES.get(random.nextInt(LANES.size()));
        int carrierPick = 1 + random.nextInt(CARRIERS);
        double when = random.nextDouble();
        double equipment = random.nextDouble();
        double weight = random.nextDouble();
        double rate = random.nextDouble();
        double late = random.nextDouble();
        double lateBy = random.nextDouble();
        double cancel = random.nextDouble();
        double tender = random.nextDouble();
        double misc = random.nextDouble();

        // Pickups from 90 days ago to 14 days ahead, on the hour. Every 12th load is picked up in the
        // last 60 hours, so there is always freight on the road.
        Instant pickup = (i % 12 == 0 ? now.minus(hours(when * 60)) : now.minus(Duration.ofDays(90)).plus(hours(when * 104 * 24)))
                .truncatedTo(ChronoUnit.HOURS);
        Instant due = pickup.plus(Duration.ofHours(Math.round(lane.miles() / 45.0 + 4)));
        // Bad actors run late 45% of the time (2 to 36 hours), everyone else 10%. The rest are up to 3 hours early.
        double lateHours = late < (carrierPick % 7 == 0 ? 0.45 : 0.10) ? 2 + lateBy * 34 : -lateBy * 3;
        Instant pickedUp = pickup.plus(Duration.ofMinutes(Math.round(misc * 90)));
        Instant delivered = due.plus(Duration.ofMinutes(Math.round(lateHours * 60)));

        String status;
        if (cancel < 0.03) {
            status = "CANCELLED";
        } else if (pickedUp.isAfter(now)) {
            status = tender < 0.35 && pickup.isAfter(now.plus(Duration.ofDays(2))) ? "TENDERED" : "ASSIGNED";
        } else {
            status = delivered.isAfter(now) ? "IN_TRANSIT" : "DELIVERED";
        }
        boolean moved = status.equals("IN_TRANSIT") || status.equals("DELIVERED");
        // Inactive carriers only keep loads from more than 30 days ago.
        int carrierId = isInactive(carrierPick) && pickup.isAfter(now.minus(Duration.ofDays(30)))
                ? carrierPick + 1 : carrierPick;
        // Created 1 to 5 days before pickup, and never in the future.
        Instant created = min(pickup.minus(Duration.ofHours(24 + Math.round(misc * 96))),
                now.minus(Duration.ofHours(2 + Math.round(misc * 46))));

        loads.add(Attributes.item(
                "id", i,
                "load_number", "LD-%06d".formatted(i),
                "carrier_id", status.equals("TENDERED") ? null : carrierId,
                "status", status,
                "equipment_type", equipment < 0.60 ? "DRY_VAN" : equipment < 0.85 ? "REEFER" : "FLATBED",
                "origin_city", lane.origin().name(),
                "origin_state", lane.origin().state(),
                "destination_city", lane.destination().name(),
                "destination_state", lane.destination().state(),
                "miles", lane.miles(),
                "weight_lbs", Math.round(8_000 + weight * 37_000),
                "rate_usd", decimal(lane.miles() * (2.00 + rate * 1.50), 2),
                "pickup_scheduled_at", pickup,
                "delivery_scheduled_at", due,
                "picked_up_at", moved ? pickedUp : null,
                "delivered_at", status.equals("DELIVERED") ? delivered : null,
                "created_at", created));
        addEvents(i, lane, status, created, pickup, moved ? pickedUp : null, due,
                status.equals("DELIVERED") ? delivered : null, misc);
    }

    /** The load's tracking history, built from its own timestamps. */
    private void addEvents(int loadId, Lane lane, String status, Instant created, Instant pickup,
                           Instant pickedUp, Instant due, Instant delivered, double misc) {
        addCityEvent(loadId, "TENDERED", created, lane.origin());

        if (!status.equals("TENDERED")) {
            Instant assigned = min(created.plus(Duration.ofHours(1 + Math.round(misc * 20))),
                    created.plus(Duration.between(created, now).dividedBy(2)));
            if (pickedUp != null) {
                assigned = min(assigned, pickedUp.minus(Duration.ofMinutes(30)));
            }
            addEvent(loadId, "ASSIGNED", assigned, "notes", "Carrier accepted tender");
        }
        if (status.equals("CANCELLED")) {
            addEvent(loadId, "CANCELLED", max(created.plus(Duration.ofMinutes(30)),
                    min(pickup.minus(Duration.ofHours(6)), now.minus(Duration.ofHours(1)))),
                    "notes", "Shipper cancelled");
        }
        if (pickedUp == null) {
            return;
        }
        addCityEvent(loadId, "PICKED_UP", pickedUp, lane.origin());

        // A check call every 6 hours on the road, with the position interpolated along the lane.
        Instant end = delivered == null ? now : delivered;
        double roadHours = Duration.between(pickup, due).toMinutes() / 60.0;
        for (int n = 1; n <= 8; n++) {
            Instant at = pickedUp.plus(Duration.ofHours(6L * n));
            if (!at.isBefore(end.minus(Duration.ofHours(1)))) {
                break;
            }
            double progress = Math.min(1.0, 6.0 * n / roadHours);
            City from = lane.origin();
            City to = lane.destination();
            addEvent(loadId, "CHECK_CALL", at,
                    "latitude", decimal(from.lat() + (to.lat() - from.lat()) * progress, 6),
                    "longitude", decimal(from.lon() + (to.lon() - from.lon()) * progress, 6),
                    "notes", "Driver check call");
        }

        // 80% of late loads get a reported reason.
        if (end.isAfter(due.plus(Duration.ofHours(2))) && misc < 0.80) {
            addEvent(loadId, "DELAY_REPORTED", max(pickedUp.plus(Duration.ofHours(1)),
                            min(due.minus(Duration.ofHours(3)), now.minus(Duration.ofMinutes(10)))),
                    "delay_reason", DELAY_REASONS[loadId % 5],
                    "notes", "Driver reported delay");
        }
        if (delivered == null) {
            return;
        }
        // A handful of delivered loads arrive damaged.
        if (misc > 0.985) {
            addEvent(loadId, "EXCEPTION", delivered.minus(Duration.ofMinutes(20)),
                    "city", lane.destination().name(),
                    "state", lane.destination().state(),
                    "delay_reason", "DAMAGE",
                    "notes", "Consignee noted damaged pallets on delivery");
        }
        addCityEvent(loadId, "ARRIVED_AT_DELIVERY", delivered.minus(Duration.ofMinutes(30 + Math.round(misc * 120))),
                lane.destination());
        addCityEvent(loadId, "DELIVERED", delivered, lane.destination());
    }

    private void addCityEvent(int loadId, String type, Instant at, City city) {
        addEvent(loadId, type, at, "city", city.name(), "state", city.state(),
                "latitude", decimal(city.lat(), 6), "longitude", decimal(city.lon(), 6));
    }

    private void addEvent(int loadId, String type, Instant at, Object... rest) {
        var event = Attributes.item("id", events.size() + 1, "load_id", loadId, "event_type", type, "occurred_at", at);
        event.putAll(Attributes.item(rest));
        events.add(event);
    }

    private static Map<String, City> cities(City... cities) {
        return java.util.Arrays.stream(cities).collect(java.util.stream.Collectors.toMap(City::name, c -> c));
    }

    /** Road miles are the straight-line distance x 1.2. */
    private static Lane lane(String from, String to) {
        City o = CITIES.get(from);
        City d = CITIES.get(to);
        double a = Math.pow(Math.sin(Math.toRadians(d.lat() - o.lat()) / 2), 2)
                + Math.cos(Math.toRadians(o.lat())) * Math.cos(Math.toRadians(d.lat()))
                * Math.pow(Math.sin(Math.toRadians(d.lon() - o.lon()) / 2), 2);
        return new Lane(o, d, (int) Math.round(1.2 * 3959 * 2 * Math.asin(Math.sqrt(a))));
    }

    private static Duration hours(double hours) {
        return Duration.ofMillis((long) (hours * 3_600_000));
    }

    private static BigDecimal decimal(double value, int scale) {
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP);
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static Instant max(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }
}
