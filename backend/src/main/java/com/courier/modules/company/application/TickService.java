package com.courier.modules.company.application;

import com.courier.shared.security.TickLookupPort;

/** Effective permission ticks per user: the user's own box if set, else their roles' ticks. */
public interface TickService extends TickLookupPort {
}
