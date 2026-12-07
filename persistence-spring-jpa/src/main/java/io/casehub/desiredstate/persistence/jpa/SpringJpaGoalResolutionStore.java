package io.casehub.desiredstate.persistence.jpa;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.desiredstate.goal.GoalResolutionStore;
import io.casehub.desiredstate.goal.Resolution;
import jakarta.persistence.EntityManager;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

public class SpringJpaGoalResolutionStore implements GoalResolutionStore {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final EntityManager em;

    public SpringJpaGoalResolutionStore(EntityManager em) {
        this.em = em;
    }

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
            entity.outputValues = serializeOutputValues(resolution.outputValues());
            em.persist(entity);
        } else {
            entity.selectedGoalName = resolution.selectedGoalName();
            entity.resolvedAt = resolution.resolvedAt();
            entity.confirmedBy = resolution.confirmedBy();
            entity.outputValues = serializeOutputValues(resolution.outputValues());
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
                       .collect(Collectors.toMap(e -> e.goalName, SpringJpaGoalResolutionStore::toResolution));
    }

    private static Resolution toResolution(GoalResolutionEntity entity) {
        return new Resolution(entity.selectedGoalName, deserializeOutputValues(entity.outputValues),
                              entity.resolvedAt, entity.confirmedBy);
    }

    private static String serializeOutputValues(Map<String, Object> outputValues) {
        if (outputValues == null || outputValues.isEmpty()) return null;
        try {
            return MAPPER.writeValueAsString(outputValues);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize output values", e);
        }
    }

    private static Map<String, Object> deserializeOutputValues(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return MAPPER.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize output values", e);
        }
    }
}
