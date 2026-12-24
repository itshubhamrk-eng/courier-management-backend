package com.courier.modules.company.domain;

/** Whose rates a CP branch books at: only its own, or also its home district's as a fallback. */
public enum BranchRateLevel {
    SELF, DISTRICT
}
