package com.courier.shared.gst;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class ValidGstinValidator implements ConstraintValidator<ValidGstin, String> {

    private boolean allowUnregistered;

    @Override
    public void initialize(ValidGstin annotation) {
        this.allowUnregistered = annotation.allowUnregistered();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        String gstin = Gstin.normalize(value);
        if (gstin == null) {
            return true;
        }
        if (allowUnregistered && Gstin.isUnregistered(gstin)) {
            return true;
        }
        return Gstin.isValid(gstin);
    }
}
