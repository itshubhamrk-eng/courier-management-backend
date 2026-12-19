package com.courier.shared.gst;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GstinTest {

    @Test
    @DisplayName("published example GSTINs pass the checksum")
    void validExamples() {
        assertThat(Gstin.isValid("27AAPFU0939F1ZV")).isTrue();
        assertThat(Gstin.isValid("29AAGCB7383J1Z4")).isTrue();
    }

    @Test
    @DisplayName("a wrong check character is well formed but not valid")
    void wrongCheckCharacter() {
        assertThat(Gstin.isWellFormed("27AAPFU0939F1ZA")).isTrue();
        assertThat(Gstin.isValid("27AAPFU0939F1ZA")).isFalse();
    }

    @Test
    @DisplayName("bad shapes are refused")
    void badShapes() {
        assertThat(Gstin.isWellFormed(null)).isFalse();
        assertThat(Gstin.isWellFormed("27AAPFU0939F1Z")).isFalse();
        assertThat(Gstin.isWellFormed("27aapfu0939f1zv")).isFalse();
        assertThat(Gstin.isWellFormed("27AAPFU0939F1YV")).isFalse();
    }

    @Test
    @DisplayName("normalize trims and upper-cases; blank becomes null")
    void normalize() {
        assertThat(Gstin.normalize(" 27aapfu0939f1zv ")).isEqualTo("27AAPFU0939F1ZV");
        assertThat(Gstin.normalize("  ")).isNull();
    }

    @Test
    @DisplayName("state code is the first two digits")
    void stateCode() {
        assertThat(Gstin.stateCode("27AAPFU0939F1ZV")).contains("27");
        assertThat(Gstin.stateCode("bad")).isEmpty();
    }

    @Test
    @DisplayName("URP is unregistered, not a GSTIN")
    void unregistered() {
        assertThat(Gstin.isUnregistered("urp")).isTrue();
        assertThat(Gstin.isValid(Gstin.URP)).isFalse();
    }

    @Test
    @DisplayName("annotation validator: blank passes, URP only when allowed, checksum enforced")
    void annotationValidator() {
        ValidGstinValidator strict = new ValidGstinValidator();
        assertThat(strict.isValid(null, null)).isTrue();
        assertThat(strict.isValid("", null)).isTrue();
        assertThat(strict.isValid("27aapfu0939f1zv", null)).isTrue();
        assertThat(strict.isValid("27AAPFU0939F1ZA", null)).isFalse();
        assertThat(strict.isValid("URP", null)).isFalse();
    }
}
