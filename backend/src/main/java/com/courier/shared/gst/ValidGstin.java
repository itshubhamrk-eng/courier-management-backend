package com.courier.shared.gst;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A request field that, when present, must be a GSTIN with a correct check character
 * ({@link Gstin#isValid}). Null and blank pass, as with {@code @Pattern}; mark the field
 * {@code @NotBlank} as well where it is required. {@code allowUnregistered} also lets
 * {@link Gstin#URP} through.
 */
@Documented
@Constraint(validatedBy = ValidGstinValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidGstin {

    String message() default "must be a valid 15-character GSTIN";

    boolean allowUnregistered() default false;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
