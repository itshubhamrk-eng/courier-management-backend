package com.courier.modules.company.api;

import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Resolves "First Last" of each branch's own user (its BRANCH_MANAGER account) in one
 *  query, so a branch list does not cost a lookup per row. */
@Component
@RequiredArgsConstructor
public class BranchUserNames {

    private final CompanyUserRepository users;

    @Transactional(readOnly = true)
    public Map<UUID, String> forBranches(Collection<UUID> branchIds) {
        Map<UUID, String> names = new HashMap<>();
        if (branchIds == null || branchIds.isEmpty()) {
            return names;
        }
        List<User> managers = users.findBranchManagersByBranchIds(branchIds);
        for (User u : managers) {
            String name = fullName(u);
            if (name != null) {
                names.putIfAbsent(u.getBranchId(), name);
            }
        }
        return names;
    }

    public String forBranch(UUID branchId) {
        return branchId == null ? null : forBranches(List.of(branchId)).get(branchId);
    }

    private static String fullName(User u) {
        String first = u.getFirstName() == null ? "" : u.getFirstName().trim();
        String last = u.getLastName() == null ? "" : u.getLastName().trim();
        String combined = (first + " " + last).trim();
        return combined.isEmpty() ? null : combined;
    }
}
