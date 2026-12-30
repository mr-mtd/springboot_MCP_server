package io.github.mrmtd.transport.repo;

/** Table and index names, as defined in db/dynamodb/tables.yaml. */
public final class Tables {

    public static final String CARRIER = "transport.carrier";
    public static final String CARRIER_BY_MC_NUMBER = "carrier_mc_number_idx";

    public static final String LOAD = "transport.load";
    public static final String LOAD_BY_NUMBER = "load_load_number_idx";
    public static final String LOAD_BY_CARRIER = "load_carrier_id_idx";
    public static final String LOAD_BY_STATUS = "load_status_delivery_idx";

    public static final String LOAD_EVENT = "transport.load_event";
    public static final String LOAD_EVENT_BY_LOAD = "load_event_load_time_idx";

    private Tables() {
    }
}
