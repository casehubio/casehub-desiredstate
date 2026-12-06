package io.casehub.desiredstate.persistence.jpa;

import io.casehub.desiredstate.goal.Resolution;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@QuarkusTest
class JpaGoalResolutionStoreTest {

    @Inject
    JpaGoalResolutionStore store;
    @Inject
    EntityManager          em;


    @BeforeEach
    @jakarta.transaction.Transactional
    void cleanTable() {
        em.createQuery("DELETE FROM GoalResolutionEntity").executeUpdate();
        em.clear();
    }

    @Test
    void storeAndResolve() {
        store.store("numbrrs-sms", Resolution.of("numbrrs-sms", "user-1"));

        assertThat(store.resolve("numbrrs-sms")).isPresent()
                .hasValueSatisfying(r -> {
                    assertThat(r.selectedGoalName()).isEqualTo("numbrrs-sms");
                    assertThat(r.confirmedBy()).isEqualTo("user-1");
                    assertThat(r.resolvedAt()).isNotNull();
                });
    }

    @Test
    void resolveUnknownReturnsEmpty() {
        assertThat(store.resolve("nonexistent")).isEmpty();
    }

    @Test
    void storeOverwritesPrevious() {
        store.store("goal-a", Resolution.of("goal-a", "user-1"));
        store.store("goal-a", Resolution.of("goal-a", "user-2"));

        assertThat(store.resolve("goal-a")).isPresent()
                .hasValueSatisfying(r -> assertThat(r.confirmedBy()).isEqualTo("user-2"));
    }

    @Test
    void clearRemovesResolution() {
        store.store("goal-a", Resolution.of("goal-a"));
        store.clear("goal-a");

        assertThat(store.resolve("goal-a")).isEmpty();
    }

    @Test
    void clearNonexistentIsNoOp() {
        store.clear("nonexistent");
        assertThat(store.all()).isEmpty();
    }

    @Test
    void allReturnsAllStored() {
        store.store("goal-a", Resolution.of("goal-a"));
        store.store("goal-b", Resolution.of("goal-b"));

        assertThat(store.all()).hasSize(2)
                .containsKeys("goal-a", "goal-b");
    }

    @Test
    void allReturnsEmptyWhenNoneStored() {
        assertThat(store.all()).isEmpty();
    }

    @Test
    void allReturnsDefensiveCopy() {
        store.store("goal-a", Resolution.of("goal-a"));
        var snapshot = store.all();

        store.store("goal-b", Resolution.of("goal-b"));

        assertThat(snapshot).hasSize(1);
        assertThat(store.all()).hasSize(2);
    }
}
