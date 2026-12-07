package io.casehub.desiredstate.api;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryRollbackCheckpointStoreTest {

    private final InMemoryRollbackCheckpointStore store = new InMemoryRollbackCheckpointStore();

    @Test
    void saveAndLoad() {
        var checkpoint = new RollbackCheckpoint("rb-1", 2, 1, "admin", Instant.now());
        store.save("t1", checkpoint);

        assertThat(store.load("t1")).contains(checkpoint);
    }

    @Test
    void loadReturnsEmptyForUnknownTenant() {
        assertThat(store.load("unknown")).isEmpty();
    }

    @Test
    void clearRemovesCheckpoint() {
        var checkpoint = new RollbackCheckpoint("rb-1", 2, 1, "admin", Instant.now());
        store.save("t1", checkpoint);
        store.clear("t1");

        assertThat(store.load("t1")).isEmpty();
    }

    @Test
    void clearIsIdempotent() {
        store.clear("nonexistent");
        assertThat(store.load("nonexistent")).isEmpty();
    }

    @Test
    void saveOverwritesPrevious() {
        var cp1 = new RollbackCheckpoint("rb-1", 2, 1, "admin", Instant.now());
        var cp2 = new RollbackCheckpoint("rb-2", 3, 2, "operator", Instant.now());
        store.save("t1", cp1);
        store.save("t1", cp2);

        assertThat(store.load("t1")).contains(cp2);
    }

    @Test
    void tenantsAreIsolated() {
        var cp1 = new RollbackCheckpoint("rb-1", 2, 1, "admin", Instant.now());
        var cp2 = new RollbackCheckpoint("rb-2", 3, 2, "operator", Instant.now());
        store.save("t1", cp1);
        store.save("t2", cp2);

        assertThat(store.load("t1")).contains(cp1);
        assertThat(store.load("t2")).contains(cp2);

        store.clear("t1");
        assertThat(store.load("t1")).isEmpty();
        assertThat(store.load("t2")).contains(cp2);
    }
}
