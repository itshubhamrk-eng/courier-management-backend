package com.courier.modules.company.application.command;

import java.util.UUID;

/** One menu a role holds, with the actions ticked for it. */
public record RoleMenuItem(UUID menuItemId, boolean canCreate, boolean canRead,
                           boolean canUpdate, boolean canDelete, boolean canDownload) {

    /** Without the Download tick. */
    public RoleMenuItem(UUID menuItemId, boolean canCreate, boolean canRead,
                        boolean canUpdate, boolean canDelete) {
        this(menuItemId, canCreate, canRead, canUpdate, canDelete, false);
    }

    public boolean anyTicked() {
        return canCreate || canRead || canUpdate || canDelete || canDownload;
    }
}
