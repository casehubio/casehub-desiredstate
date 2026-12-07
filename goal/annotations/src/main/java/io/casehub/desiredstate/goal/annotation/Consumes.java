package io.casehub.desiredstate.goal.annotation;

import io.casehub.desiredstate.goal.ImpactKind;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Repeatable(Consumes.List.class)
public @interface Consumes {
    String requirement();
    String output();
    ImpactKind impact() default ImpactKind.DESTRUCTIVE;

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface List {
        Consumes[] value();
    }
}
