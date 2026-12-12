package com.courier.modules.company.domain;

/**
 * The five boxes an admin ticks per menu. Print follows {@link #READ}; dispatch, receive,
 * deliver, approve, assign and the like follow {@link #UPDATE}; import follows
 * {@link #CREATE}; export and file downloads follow {@link #DOWNLOAD}.
 */
public enum TickAction {
    CREATE,
    READ,
    UPDATE,
    DELETE,
    DOWNLOAD
}
