# The DynamoDB database

Three tables hold synthetic freight data: `carrier 1 ──< load 1 ──< load_event`. This page covers how
they're defined, how the server reads them, and how to create, change and refresh them.

| What | Where |
| --- | --- |
| Tables, indexes, capacity, the server's read access | [`db/dynamodb/tables.yaml`](../db/dynamodb/tables.yaml) (CloudFormation) |
| Synthetic data rules | [`SyntheticData.java`](../src/main/java/io/github/mrmtd/transport/seed/SyntheticData.java) |
| Loading the data | [`Seeder.java`](../src/main/java/io/github/mrmtd/transport/seed/Seeder.java), run with the `seed` profile |
| Table and index names in code | [`Tables.java`](../src/main/java/io/github/mrmtd/transport/repo/Tables.java) |

## Tables

`*` = always present. A missing value is a missing attribute, never an empty string or null.

**`transport.carrier`**, key `id`: `id`\* N, `name`\* S, `mc_number`\* S (upper case), `dot_number`\* S,
`scac` S, `contact_email` S, `phone` S, `home_state` S, `safety_rating`\* S, `active`\* BOOL, `created_at`\* S

**`transport.load`**, key `id`: `id`\* N, `load_number`\* S (`LD-000420`), `carrier_id` N (missing until
assigned), `status`\* S, `equipment_type`\* S, `origin_city`\* S, `origin_state`\* S, `destination_city`\* S,
`destination_state`\* S, `miles` N, `weight_lbs` N, `rate_usd` N, `pickup_scheduled_at`\* S,
`delivery_scheduled_at`\* S, `picked_up_at` S, `delivered_at` S (always set when delivered), `created_at`\* S

**`transport.load_event`**, key `id`: `id`\* N, `load_id`\* N, `event_type`\* S, `occurred_at`\* S, `city` S,
`state` S, `latitude` N, `longitude` N, `delay_reason` S, `notes` S

| Field | Allowed values |
| --- | --- |
| `safety_rating` | `SATISFACTORY`, `CONDITIONAL`, `UNSATISFACTORY`, `UNRATED` |
| `status` | `TENDERED`, `ASSIGNED`, `IN_TRANSIT`, `DELIVERED`, `CANCELLED` |
| `equipment_type` | `DRY_VAN`, `REEFER`, `FLATBED` |
| `event_type` | `TENDERED`, `ASSIGNED`, `PICKED_UP`, `CHECK_CALL`, `DELAY_REPORTED`, `ARRIVED_AT_DELIVERY`, `DELIVERED`, `CANCELLED`, `EXCEPTION` |
| `delay_reason` | `WEATHER`, `MECHANICAL`, `TRAFFIC`, `SHIPPER_DELAY`, `HOURS_OF_SERVICE`, `DAMAGE` |

DynamoDB has no foreign keys, unique constraints, checks or defaults. The seeder is the only writer,
so its code is what keeps the data valid.

**Timestamps** are UTC strings with exactly six decimals: `2026-12-30T07:22:06.000000Z`. DynamoDB
compares them as text, so a different width would sort wrongly. Always write them with `Attributes.of`.

## How each tool reads the data

There are no joins, so the server makes several small reads and combines them in Java.

| Tool | Reads |
| --- | --- |
| `getLoadStatus` | load by `load_load_number_idx` → carrier by `id` → that load's events by `load_event_load_time_idx`; the newest wins |
| `getCarrierDetails` | carrier by `id` or `carrier_mc_number_idx` → its loads by `load_carrier_id_idx`, counted in Java |
| `findDelayedShipments` | loads by `load_status_delivery_idx` (status, due before the cutoff), or by `load_carrier_id_idx` when a carrier is given → filtered and sorted in Java → carrier names in one batch → events of each returned load for the delay reason |

Never use `Scan` in the server: it reads, and uses capacity for, the whole table. Its role doesn't allow it.

## Cost

DynamoDB's always-free tier is 25 read units, 25 write units and 25 GB per month per region, with **provisioned**
capacity only. Every index counts. The template uses 25 and 24, and `TableTemplateTest` fails if it
goes over. To give one index more, take it from another. Unused capacity is saved for up to 5 minutes,
which covers short bursts; beyond that, calls are throttled and the SDK retries for up to 5 s.

## Create or change the tables

From AWS CloudShell or any terminal signed in to the Moonshot Mode account:

```bash
aws cloudformation deploy --region us-east-2 --stack-name transport-dynamodb \
  --template-file db/dynamodb/tables.yaml --capabilities CAPABILITY_IAM
```

Change tables only through the template. Adding a non-key field needs no table change: write it in
`SyntheticData` and read it in the repository class. CloudFormation adds or removes one index per
table per update. Changing a table's own key replaces the table, so load the data again afterwards.

## Load or refresh the data

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=seed
```

This needs credentials that can write to the tables. It makes 50 carriers, 2,000 loads and about 13,000
events, with dates relative to now, so run it again when "in transit" loads look stale. Rows are
replaced in place and leftovers deleted. On AWS it takes about half an hour, because writes are
limited to the free tier.

To finish in a couple of minutes for a few cents, raise the write capacity of `transport.load_event` and
its index (100 works well) with `aws dynamodb update-table` while it loads. **Set it back to the
template's values straight after**: AWS charges for reserved capacity every hour, used or not.

## Run it locally without AWS

```bash
docker run -d -p 8000:8000 amazon/dynamodb-local:3.3.0
export DYNAMODB_ENDPOINT=http://localhost:8000 AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test
```

DynamoDB Local starts empty. The tests create the tables in it from the template (`TableTemplate`).
