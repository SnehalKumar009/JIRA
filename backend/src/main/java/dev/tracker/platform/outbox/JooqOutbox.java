package dev.tracker.platform.outbox;

import static dev.tracker.jooq.Tables.OUTBOX_EVENT;

import dev.tracker.platform.Outbox;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class JooqOutbox implements Outbox {

    private final DSLContext dsl;
    private final JsonMapper json;

    JooqOutbox(DSLContext dsl, JsonMapper json) {
        this.dsl = dsl;
        this.json = json;
    }

    @Override
    public void publish(String eventType, String aggregateType, UUID aggregateId, Map<String, ?> payload) {
        dsl.insertInto(OUTBOX_EVENT)
                .set(OUTBOX_EVENT.EVENT_TYPE, eventType)
                .set(OUTBOX_EVENT.AGGREGATE_TYPE, aggregateType)
                .set(OUTBOX_EVENT.AGGREGATE_ID, aggregateId)
                .set(OUTBOX_EVENT.PAYLOAD, JSONB.valueOf(json.writeValueAsString(payload)))
                .execute();
    }
}
