package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.GoalResolutionStore;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.Ordered;

class ResolutionChangeStoreBeanPostProcessor implements BeanPostProcessor, Ordered {

    private final ApplicationEventPublisher publisher;

    ResolutionChangeStoreBeanPostProcessor(ApplicationEventPublisher publisher) {
        this.publisher = publisher;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (bean instanceof SpringResolutionChangeDecorator) {
            return bean;
        }
        if (bean instanceof GoalResolutionStore store) {
            return new SpringResolutionChangeDecorator(store, publisher::publishEvent);
        }
        return bean;
    }
}
