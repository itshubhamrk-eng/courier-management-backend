package com.courier.shared.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a public method of a tick-governed class that deliberately carries no access check
 * (a system path, a public lookup). The reason is mandatory: {@code TickCoverageTest} fails for
 * any unchecked method without this marker, so an action cannot lose its check by accident.
 * It is a marker only and changes nothing at runtime.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface PublicEndpoint {

    /** Why no access check applies. */
    String value();
}
