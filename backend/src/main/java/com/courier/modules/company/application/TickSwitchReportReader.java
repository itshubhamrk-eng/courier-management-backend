package com.courier.modules.company.application;

import java.util.List;
import java.util.UUID;

/**
 * Reads {@code tick_switch_report}: permission boxes that had no real effect before their
 * module moved to permission ticks. The switch kept what the system really allowed, so these
 * rows tell the owner which boxes to look at again.
 */
public interface TickSwitchReportReader {

    /**
     * One box. Exactly one of {@code userName} / {@code roleName} is set, by whose box it was.
     * {@code wasTicked} is what the box said; the system did the opposite and still does.
     */
    record Row(String userName, String roleName, String branchName, String menuTitle,
               String action, String module, boolean wasTicked) { }

    List<Row> rowsOf(UUID companyId);
}
