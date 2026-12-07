package io.casehub.desiredstate.persistence.jpa;

import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.Resolution;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@ApplicationScoped
public class JpaGoalResolutionStore implements GoalResolutionStore {

    @Inject
    EntityManager em;

    @Override
    @Transactional
    public void store(String goalName, Resolution resolution) {
        GoalResolutionEntity entity = em.find(GoalResolutionEntity.class, goalName);
        if (entity == null) {
            entity = new GoalResolutionEntity();
            entity.goalName = goalName;
            entity.selectedGoalName = resolution.selectedGoalName();
            entity.resolvedAt = resolution.resolvedAt();
            entity.confirmedBy = resolution.confirmedBy();
            em.persist(entity);
        } else {
            entity.selectedGoalName = resolution.selectedGoalName();
            entity.resolvedAt = resolution.resolvedAt();
            entity.confirmedBy = resolution.confirmedBy();
        }
        em.flush();
    }

    @Override
    public Optional<Resolution> resolve(String goalName) {
        GoalResolutionEntity entity = em.find(GoalResolutionEntity.class, goalName);
        return entity == null ? Optional.empty() : Optional.of(toResolution(entity));
    }

    @Override
    @Transactional
    public void clear(String goalName) {
        GoalResolutionEntity entity = em.find(GoalResolutionEntity.class, goalName);
        if (entity != null) {
            em.remove(entity);
            em.flush();
        }
    }

    @Override
    public Map<String, Resolution> all() {
        List<GoalResolutionEntity> entities =
                em.createQuery("SELECT e FROM GoalResolutionEntity e", GoalResolutionEntity.class)
                  .getResultList();
        return entities.stream()
                       .collect(Collectors.toMap(e -> e.goalName, JpaGoalResolutionStore::toResolution));
    }

    private static Resolution toResolution(GoalResolutionEntity entity) {
        return new Resolution(entity.selectedGoalName, Map.of(), entity.resolvedAt, entity.confirmedBy);
    }
}
